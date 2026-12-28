package com.helio.domain.connectors

import com.helio.domain.engine.{JsonFlattener, PipelineRowJson, SourceReadLimits}
import com.helio.domain.model.UserId
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.formats.ParquetChildProcess
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsObject

import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2284: the time and heap of inferring and previewing one file, beside the parse alone and a run's read of the same file. It calls only the
 *  driver core, so it measures whatever window the code under it uses. Heap is measured as [[ObjectUnionHeapSpec]] does; time is taken in separate
 *  repeats with no sampler, whose forced collections would swamp it.
 *
 *  Runs only with `HELIO_OBJECT_WINDOW_EVIDENCE_PATH` set, where it writes its report. Production's shape is one CPU and a 1,536 MB heap. */
class ObjectFileWindowHeapSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val evidencePath = sys.env.get("HELIO_OBJECT_WINDOW_EVIDENCE_PATH")

  private implicit lazy val system: ActorSystem[Nothing] = ActorSystem[Nothing](Behaviors.empty[Nothing], "object-window-heap")
  private implicit lazy val ec: ExecutionContext         = system.executionContext

  override def afterAll(): Unit = { if (evidencePath.isDefined) system.terminate(); super.afterAll() }

  private val Mib    = 1024.0 * 1024.0
  private val memory = ManagementFactory.getMemoryMXBean
  private val report = ArrayBuffer.empty[String]

  private def usedAfterGc(): Long = { System.gc(); Thread.sleep(40); System.gc(); memory.getHeapMemoryUsage.getUsed }

  private lazy val core = new ObjectStorageDriverCore(
    _ => Future.successful(Some(true)), "off", "unavailable", "failed", "Measured", 600.seconds,
    new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, 10000L), new LargeReadGate(), Caps.Default, () => ParquetChildProcess.Settings.Default, getClass
  )

  private def client(content: () => Array[Byte]): ObjectStoreClient = new ObjectStoreClient {
    override def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]] = Future.successful(Left("not used"))
    override def open(loc: ObjectLocation): Future[Either[String, ObjectStoreSession]] = Future.successful(Right(new ObjectStoreSession {
      override def stat(): Future[Either[String, ObjectStat]] = Future.successful(Right(ObjectStat(1L, "v")))
      override def read(stat: ObjectStat, maxBytes: Long): Future[Either[String, Array[Byte]]] = Future(Right(content()))
    }))
  }

  private def rows(count: Int)(row: (java.lang.StringBuilder, Int) => Unit): Array[Byte] = {
    val sb = new java.lang.StringBuilder().append('[')
    (0 until count).foreach { r =>
      if (r > 0) sb.append(',')
      sb.append('{')
      row(sb, r)
      sb.append('}')
    }
    sb.append(']').toString.getBytes(StandardCharsets.UTF_8)
  }

  private def flat(count: Int, chars: Int, columns: Int): Array[Byte] = {
    val pad = "x" * math.max(1, chars / columns)
    rows(count) { (sb, r) =>
      (0 until columns).foreach { c =>
        if (c > 0) sb.append(',')
        sb.append("\"c").append(c).append("\":\"").append(r).append(pad).append('"')
      }
    }
  }

  /** Every cell the same literal: what inference pays per value depends on its type. */
  private def sameCells(value: String): Array[Byte] = rows(1000) { (sb, _) =>
    (0 until 300).foreach { c =>
      if (c > 0) sb.append(',')
      sb.append("\"c").append(c).append("\":").append(value)
    }
  }

  /** `s` is in every row, so `o` is a struct and every other name under it is a column of its own. */
  private def distinctNested(count: Int, perRow: Int): Array[Byte] = rows(count) { (sb, r) =>
    sb.append("\"o\":{\"s\":1")
    (0 until perRow).foreach(c => sb.append(",\"r").append(r).append('c').append(c).append("\":1"))
    sb.append('}')
  }

  /** One row holding `values` nested fields: the widest inference one row can already ask for. */
  private def oneWideRow(values: Int): Array[Byte] = distinctNested(1, values)

  private def await[A](f: Future[Either[String, A]]): Either[String, A] = Await.result(f, 900.seconds)

  private val principal = UserId("00000000-0000-0000-0000-000000002284")

  private def plan(content: () => Array[Byte], cap: Int): ObjectReadPlan =
    ObjectReadPlan(ObjectLocation("b", "k.json"), None, Right(()), _ => client(content), rowCap = Some(cap))

  private def parse(content: () => Array[Byte]): () => (AnyRef, String) = () => {
    val out = await(ObjectStorageRead.read(client(content), ObjectLocation("b", "k.json"), None, Caps.Default, new LargeReadGate(), 0L, () => false,
      "timeout", ParquetChildProcess.Settings.Default))
    (out, out.fold(e => "refused: " + e.take(90), r => s"${r.size} rows"))
  }

  private def infer(content: () => Array[Byte], cap: Int): () => (AnyRef, String) = () => {
    val out = await(core.inferSchema(plan(content, cap), principal))
    (out, out.fold(e => "refused: " + e.take(90), s => s"${s.fields.size} columns"))
  }

  private def preview(content: () => Array[Byte], cap: Int): () => (AnyRef, String) = () => {
    val out = await(core.preview(plan(content, cap), principal))
    (out, out.fold(e => "refused: " + e.take(90), o => s"${o.rows.size} rows shown"))
  }

  /** A run's read of the file: the fetch, then the flattening the engine does. */
  private def run(content: () => Array[Byte], cap: Int): () => (AnyRef, String) = () => {
    val out = await(core.fetchInUnit(plan(content, cap), cap, principal, null)).flatMap { fetched =>
      JsonFlattener.detectMapPaths(fetched.rows.collect { case o: JsObject => o })
        .map(maps => (fetched, fetched.rows.map(PipelineRowJson.jsRowToRow(_, maps))))
    }
    (out, out.fold(e => "refused: " + e.take(90), { case (_, r) => s"${r.size} rows" }))
  }

  private val Repeats = 5

  private def measure(name: String)(op: () => (AnyRef, String)): Unit = {
    op() // warm-up
    val times = (1 to Repeats).map { _ =>
      System.gc()
      val start = System.nanoTime()
      op()
      (System.nanoTime() - start) / 1e9
    }.sorted
    var peakMax = 0.0
    var detail  = ""
    (1 to 3).foreach { _ =>
      val before = usedAfterGc()
      var peak   = before
      @volatile var running = true
      val sampler = new Thread(() => while (running) peak = math.max(peak, usedAfterGc()))
      sampler.setDaemon(true)
      sampler.start()
      val (held, line) = try op() finally { running = false; sampler.join() }
      peak = math.max(peak, usedAfterGc())
      require(held != null)
      peakMax = math.max(peakMax, (peak - before) / Mib)
      detail = line
    }
    report += f"$name%-44s median ${times(Repeats / 2)}%7.3f s  max ${times.last}%7.3f s  peak $peakMax%7.1f MiB  $detail"
  }

  private def shape(name: String, cap: Int, content: () => Array[Byte]): Unit = {
    report += s"$name: ${content().length / 1024} KiB, row cap $cap"
    measure("  parse only")(parse(content))
    measure("  inference")(infer(content, cap))
    measure("  preview")(preview(content, cap))
    measure("  run read")(run(content, cap))
    flush()
  }

  private def flush(): Unit = {
    val head = s"max heap ${memory.getHeapMemoryUsage.getMax / (1024 * 1024)} MiB, ${Runtime.getRuntime.availableProcessors} CPU; MiB = 1,048,576 bytes"
    Files.write(Paths.get(evidencePath.get), (head +: report).mkString("", "\n", "\n").getBytes(StandardCharsets.UTF_8),
      StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)
    ()
  }

  "one-file inference and preview" should {
    "be measured beside the parse and a run's read" in {
      assume(evidencePath.isDefined, "set HELIO_OBJECT_WINDOW_EVIDENCE_PATH to measure")
      val small  = () => flat(200, 120, 12)
      val cap12  = () => flat(1000, 120, 12)
      val cap300 = () => flat(1000, 1500, 300)
      val size   = () => flat(25000, 430, 12)
      val nested = () => distinctNested(25000, 26)
      val wide   = () => oneWideRow(749000)
      shape("S1 200 rows x 12 columns", SourceReadLimits.DefaultRowCap, small)
      shape("S2 1,000 rows x 12 columns", SourceReadLimits.DefaultRowCap, cap12)
      shape("S3 1,000 rows x 300 columns", SourceReadLimits.DefaultRowCap, cap300)
      shape("L1 ~15 MiB, 25,000 rows, 300,000 cells", SourceReadLimits.DefaultRowCap, size)
      shape("L1 ~15 MiB, 25,000 rows, 300,000 cells", SourceReadLimits.RowCapCeiling, size)
      shape("L2 25,000 rows, ~650,000 distinct nested", SourceReadLimits.DefaultRowCap, nested)
      shape("L2 25,000 rows, ~650,000 distinct nested", SourceReadLimits.RowCapCeiling, nested)
      shape("B1 one row, ~749,000 nested values", SourceReadLimits.DefaultRowCap, wide)
      shape("S3-dates 1,000 x 300, every cell a date", SourceReadLimits.DefaultRowCap, () => sameCells("\"2026-01-01\""))
      shape("S3-numbers 1,000 x 300, every cell a number", SourceReadLimits.DefaultRowCap, () => sameCells("12345"))
      report.size should be > 8
    }
  }
}
