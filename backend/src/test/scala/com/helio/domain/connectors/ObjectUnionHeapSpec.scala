package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.formats.ParquetChildProcess
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-583 task 7.10: the heap a prefix read holds at its worst, beside the worst single-object read, measured the way `LargeReadHeapSpec` does:
 *  a sampler takes the used heap after GC while the read runs; the peak is the largest sample minus a double-GC reading taken before the read, the
 *  retained figure the reading with only the result held. Object bytes are built on demand, one fresh array per content request, so what is held is
 *  what the read holds.
 *
 *  Runs only with `HELIO_OBJECT_HEAP_EVIDENCE_PATH` set, where it writes its report. */
class ObjectUnionHeapSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Mib          = 1024.0 * 1024.0
  private val evidencePath = sys.env.get("HELIO_OBJECT_HEAP_EVIDENCE_PATH")
  private val memory       = ManagementFactory.getMemoryMXBean
  private val report       = ArrayBuffer.empty[String]

  private def usedAfterGc(): Long = { System.gc(); Thread.sleep(40); System.gc(); memory.getHeapMemoryUsage.getUsed }

  private val Repeats = 5

  /** `read` returns what it holds (kept referenced for the retained reading) and a line about it. The peak is the largest over [[Repeats]] runs,
   *  since a short read is sampled only a few times each. */
  private def measure(name: String)(read: () => (AnyRef, String)): Unit = {
    var peakMax     = 0.0
    var retainedMax = 0.0
    var samples     = 0
    var detail      = ""
    (1 to Repeats).foreach { _ =>
      val before = usedAfterGc()
      var peak   = before
      @volatile var running = true
      val sampler = new Thread(() => while (running) { peak = math.max(peak, usedAfterGc()); samples += 1 })
      sampler.setDaemon(true)
      sampler.start()
      val (held, line) = try read() finally { running = false; sampler.join() }
      val retained = usedAfterGc()
      peak = math.max(peak, retained)
      require(held != null)
      peakMax = math.max(peakMax, (peak - before) / Mib)
      retainedMax = math.max(retainedMax, (retained - before) / Mib)
      detail = line
    }
    report += f"$name%-60s peak $peakMax%7.1f MiB  retained $retainedMax%7.1f MiB  ($samples%d samples) $detail"
  }

  /** `rows` rows, each holding one array of `values` one-digit numbers: the value-dense shape. */
  private def denseRows(rows: Int, values: Int): Array[Byte] = {
    val array = Seq.fill(values)("1").mkString("[", ",", "]")
    (0 until rows).map(_ => s"""{"a":$array}""").mkString("[", ",", "]").getBytes(StandardCharsets.UTF_8)
  }

  private val Columns = 12

  private def jsonRows(rows: Int, chars: Int, columns: Int, columnOffset: Int = 0): Array[Byte] = {
    val pad = "x" * math.max(1, chars / columns)
    val sb  = new java.lang.StringBuilder(rows * (chars + columns * 16)).append('[')
    (0 until rows).foreach { r =>
      if (r > 0) sb.append(',')
      sb.append('{')
      (0 until columns).foreach { c =>
        if (c > 0) sb.append(',')
        sb.append("\"c").append(c + columnOffset).append("\":\"").append(r).append(pad).append('"')
      }
      sb.append('}')
    }
    sb.append(']').toString.getBytes(StandardCharsets.UTF_8)
  }

  private def csvRows(rows: Int, chars: Int): Array[Byte] = {
    val pad = "x" * math.max(1, chars / Columns)
    val sb  = new java.lang.StringBuilder(rows * (chars + Columns * 8))
    sb.append((0 until Columns).map("c" + _).mkString(",")).append('\n')
    (0 until rows).foreach { r =>
      (0 until Columns).foreach { c =>
        if (c > 0) sb.append(',')
        sb.append(r).append(pad)
      }
      sb.append('\n')
    }
    sb.toString.getBytes(StandardCharsets.UTF_8)
  }

  private def single(name: String, format: String, content: () => Array[Byte]): Unit = {
    val client = new ObjectStoreClient {
      override def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]] = Future.successful(Left("not used"))
      override def open(loc: ObjectLocation): Future[Either[String, ObjectStoreSession]] = Future.successful(Right(new ObjectStoreSession {
        override def stat(): Future[Either[String, ObjectStat]] = Future.successful(Right(ObjectStat(1L, "v")))
        override def read(stat: ObjectStat, maxBytes: Long): Future[Either[String, Array[Byte]]] = Future(Right(content()))
      }))
    }
    val bytes = content().length
    measure(name) { () =>
      val out = Await.result(
        ObjectStorageRead.read(client, ObjectLocation("b", "k." + format), None, Caps.Default, new LargeReadGate(), 0L, () => false, "timeout",
          ParquetChildProcess.Settings.Default),
        120.seconds
      ).map(_.take(SourceReadLimits.RowCapCeiling))
      (out, s"object ${bytes / 1024} KiB, ${out.fold(e => "refused: " + e.take(90), r => s"${r.size} rows")}")
    }
  }

  private def union(name: String, format: String, objects: Int, content: Int => Array[Byte]): Unit = {
    val sizes  = (0 until objects).map(i => content(i).length.toLong).toVector
    val refs   = (0 until objects).map(i => ObjectRef(f"k$i%04d.$format", sizes(i), "v", sizes(i)))
    val bucket = new FakeBucket(FakeBucket.pages(refs), key => Future(Right(content(key.substring(1, 5).toInt))))
    val limits = UnionLimits(Caps.Default, SourceReadLimits.RowCapCeiling, SourceReadLimits.ObjectReadBudgetBytes, new LargeReadGate(), 0L,
      () => false, "timeout", ParquetChildProcess.Settings.Default)
    measure(name) { () =>
      val out = Await.result(
        ObjectUnionRead.read(bucket, "b", ObjectMatcher(ObjectMatch.Prefix, ""), ObjectRefreshMode.Same, None, _ => true, "refused", limits, null),
        120.seconds
      )
      val what = out.fold(e => "refused: " + e.take(90), u => s"${u.rows.size} rows, leftOut ${u.leftOut}")
      (out, s"$objects objects, ${sizes.sum / 1024} KiB listed, $what")
    }
  }

  "a prefix read's worst heap" should {
    "be measured beside the single-object worst case" in {
      assume(evidencePath.isDefined, "set HELIO_OBJECT_HEAP_EVIDENCE_PATH to measure")
      // Single objects at the size cap (15 MiB) and the cell limit (25,000 rows x 12 columns).
      single("S1 single JSON, ~15 MiB, 300,000 cells", "json", () => jsonRows(25000, 430, Columns))
      single("S2 single CSV, ~15 MiB, 300,000 cells", "csv", () => csvRows(25000, 560))
      single("S3 single JSON, value-dense, ~750,000 values", "json", () => denseRows(5000, 145))
      // Unions at the 64 MiB, 25,000-row and 300,000-cell limits, near the 192 MB kept-rows estimate.
      union("U1 200 JSON objects, ~64 MiB, 25,000 rows", "json", 200, _ => jsonRows(125, 2400, Columns))
      union("U2 40 JSON objects, ~64 MiB (groups of 8, ~13 MiB)", "json", 40, _ => jsonRows(625, 2400, Columns))
      union("U3 5 JSON objects, ~64 MiB (each ~13 MiB, read alone)", "json", 5, _ => jsonRows(5000, 2400, Columns))
      union("U4 200 CSV objects, ~64 MiB, 25,000 rows", "csv", 200, _ => csvRows(125, 2500))
      union("U5 12 JSON objects, disjoint columns (null fill)", "json", 12, i => jsonRows(2000, 300, 1, i))
      // Rows near the budget already kept, then a value-dense object parsed on top of them.
      union("U6 4 wide JSON objects, then 1 value-dense one", "json", 5,
        i => if (i < 4) jsonRows(5000, 2400, Columns) else denseRows(5000, 145))
      val text = (Seq(s"max heap ${memory.getHeapMemoryUsage.getMax / (1024 * 1024)} MiB; MiB = 1,048,576 bytes") ++ report).mkString("", "\n", "\n")
      Files.write(Paths.get(evidencePath.get), text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)
    }
  }
}
