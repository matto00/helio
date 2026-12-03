package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import scala.collection.mutable.ArrayBuffer

/** HEL-1012 design D4: the heap one LARGE source read holds, measured on the worst shapes the body ceiling and the row ceiling allow, so
 *  `SourceReadLimits.MaxResponseBytesCeiling` and `LargeReadPermits` are measured numbers and not guesses.
 *
 *  A REST read holds, at once: the strict body (`ByteString`), its decoded `String`, the parsed `JsValue` AST and the materialized row
 *  `Vector` (the rows are the AST's own array elements, so they add only the vector); only after `take(rowCap)` and the release of the
 *  other three does the read hold just what it returns. A sample at a boundary after GC cannot see inside `utf8String.parseJson` (the parser's
 *  own structures), so a background sampler also samples after GC while the parse runs. The reading is the maximum over those samples (explicit
 *  references held so the JIT cannot drop them) minus a double-GC reading taken before anything was built, in MB (1 MB = 1,048,576 bytes).
 *
 *  Shapes (design D4): S1 16 MiB single document of ~1.3 KB nested Sleeper-shaped objects; S2 16 MiB of 25,000 flat objects; S5 maximal node
 *  density (an array of tiny objects, and an array of single-digit numbers) at 16 MiB and, as TODAY's unpermitted baseline, at 8 MiB; S3 a
 *  paged read reaching 25,000 rows at 8 MiB a page; S7 the same at 16 MiB a page; S4 a SQL read of 25,000 rows x 10 columns of 20-character
 *  strings (SQL per-value width is unbounded today, so S4 is a declared representative shape and not a worst case).
 *
 *  `HELIO_HEAP_EVIDENCE_PATH` writes the report there. `HELIO_LARGE_READ_HEAP_REPEATS` repeats every shape (the peak swings between runs). */
class LargeReadHeapSpec extends AnyWordSpec with Matchers {

  private val memory = ManagementFactory.getMemoryMXBean
  private def usedAfterGc(): Long = { System.gc(); Thread.sleep(40); System.gc(); memory.getHeapMemoryUsage.getUsed }

  private val Mib          = 1024L * 1024L
  private val RowCeiling   = 25000
  private val repeats      = sys.env.get("HELIO_LARGE_READ_HEAP_REPEATS").map(_.toInt).getOrElse(1)
  private val evidencePath = sys.env.get("HELIO_HEAP_EVIDENCE_PATH")

  private final case class Measured(name: String, inPermitMb: Double, postReleaseMb: Double, detail: String)
  private val results = ArrayBuffer.empty[Measured]

  /** One row of ~`width` bytes shaped like a Sleeper player: nested objects and arrays, padded with free text. */
  private def sleeperRow(i: Int, width: Int): String = {
    val head =
      s"""{"player_id":"$i","first_name":"First$i","last_name":"Last$i","position":"WR","team":"T${i % 32}","status":"Active","number":${i % 99},""" +
        s""""fantasy_positions":["WR","RB"],"injury_status":null,"depth_chart_order":${i % 5},"metadata":{"channel_id":"c$i","rookie_year":"2019","college":"X"},""" +
        s""""search_full_name":"first$i last$i","hashtag":"#first$i-last$i","years_exp":${i % 12},"notes":""""
    val pad = math.max(0, width - head.length - 3)
    head + ("n" * pad) + "\"}"
  }

  private def flatRow(i: Int, width: Int): String = {
    val head = s"""{"id":$i,"a":"v$i","b":${i * 3},"c":"w$i","d":${i % 7},"e":"x$i","f":${i % 13},"g":"y$i",""" + "\"h\":"
    val pad  = math.max(0, width - head.length - 2)
    head + "\"" + ("p" * pad) + "\"}"
  }

  /** A JSON array of the rows `item` yields, grown until it is at least `target` bytes (or `maxRows` rows) long. */
  private def arrayOf(target: Long, maxRows: Int, item: Int => String): (String, Int) = {
    val sb = new java.lang.StringBuilder(math.min(target, 20L * Mib).toInt + 16).append('[')
    var n  = 0
    while (sb.length < target && n < maxRows) { if (n > 0) sb.append(','); sb.append(item(n)); n += 1 }
    (sb.append(']').toString, n)
  }

  private val Budget = SourceReadLimits.MaxJsonValues

  private def peakMb(before: Long, samples: Seq[Long]): Double = (samples.max - before) / 1048576.0

  private def body(target: Long, maxRows: Int, item: Int => String): (ByteString, Int) = {
    val (json, n) = arrayOf(target, maxRows, item)
    (ByteString.fromString(json, StandardCharsets.UTF_8), n)
  }

  private def sampled(samples: ArrayBuffer[Long])(parse: => Unit): Unit = {
    @volatile var parsing = true
    val sampler = new Thread(() => while (parsing) { samples.synchronized(samples += usedAfterGc()); Thread.sleep(100) }, "large-read-sampler")
    sampler.setDaemon(true); sampler.start()
    try parse finally { parsing = false; sampler.join() }
  }

  /** One page of an opt-in read exactly as production does it: the value scan on the held bytes, then (only when under budget) decode,
   *  parse, row extraction and `take`. Its own method, so no local of the read is live when the caller samples after release. Returns
   *  (rows taken, values counted, refused by the scan). The page's body, text, AST and the rows accumulated so far (`acc`) are all live at the sample. */
  private def readPage(page: ByteString, take: Int, acc: ArrayBuffer[JsValue], samples: ArrayBuffer[Long], scan: Boolean): (Int, Long, Boolean) = {
    val values = if (scan) JsonValueScan.count(page, Budget) else -1L
    if (scan && values > Budget) { samples += usedAfterGc(); (0, values, true) }
    else {
      var text: String = null; var ast: JsValue = null
      sampled(samples) { text = page.utf8String; ast = text.parseJson }
      val rows  = ast match { case JsArray(e) => e; case o => Vector(o) }
      val taken = rows.take(take)
      acc ++= taken
      samples += usedAfterGc()
      require(page.nonEmpty && text.nonEmpty && rows.nonEmpty)
      (taken.size, values, false)
    }
  }

  private def readOnce(name: String, target: Long, maxRows: Int, item: Int => String, scan: Boolean): (Vector[JsValue], Seq[Long], String) = {
    val samples = ArrayBuffer.empty[Long]
    val acc     = ArrayBuffer.empty[JsValue]
    val (page, n) = body(target, maxRows, item)
    val bytes     = page.length
    val (taken, values, refused) = readPage(page, RowCeiling, acc, samples, scan)
    (acc.toVector, samples.toSeq, s"body ${bytes / 1024} KiB, $n elements, values counted $values, " + (if (refused) "REFUSED by scan (never parsed)" else s"kept $taken"))
  }

  private def measureShape(name: String, target: Long, maxRows: Int, item: Int => String, scan: Boolean = true): Unit = (1 to repeats).foreach { _ =>
    val before = usedAfterGc()
    val (kept, samples, detail) = readOnce(name, target, maxRows, item, scan)
    val inPermit = peakMb(before, samples)
    val post     = (usedAfterGc() - before) / 1048576.0
    require(kept.size >= 0)
    results += Measured(name, inPermit, post, detail)
  }

  /** Paged read: pages of ~`pageBytes`, accumulated rows up to `RowCeiling`; every page's body+text+AST is live beside the accumulated rows. */
  private def readPaged(pageBytes: Long): (Vector[JsValue], Seq[Long], String) = {
    val samples = ArrayBuffer.empty[Long]
    val acc     = ArrayBuffer.empty[JsValue]
    var pages   = 0
    var values  = 0L
    while (acc.size < RowCeiling) {
      val start = acc.size
      val (page, _) = body(pageBytes, RowCeiling - start, i => sleeperRow(start + i, 1300))
      val (_, v, refused) = readPage(page, RowCeiling - start, acc, samples, scan = true)
      require(!refused, s"a Sleeper-shaped page was refused ($v values)")
      values = math.max(values, v); pages += 1
    }
    (acc.toVector, samples.toSeq, s"$pages pages of ~${pageBytes / Mib} MiB, max values/page $values, ${acc.size} rows")
  }

  private def measurePaged(name: String, pageBytes: Long): Unit = (1 to repeats).foreach { _ =>
    val before = usedAfterGc()
    val (kept, samples, detail) = readPaged(pageBytes)
    val inPermit = peakMb(before, samples)
    val post     = (usedAfterGc() - before) / 1048576.0
    results += Measured(name, inPermit, post, detail + s", kept ${kept.size}")
  }

  /** SQL: `rows` x 10 columns of 20-character strings as `Seq[Map[String, JsValue]]`, then converted by `SqlConnectorDriver.toRows`. */
  private def measureSql(name: String, rows: Int): Unit = (1 to repeats).foreach { _ =>
    val before = usedAfterGc()
    val raw: Seq[Map[String, JsValue]] =
      (0 until rows).map(r => (0 until 10).map(c => s"c$c" -> (JsString(f"r$r%07d-c$c%d".padTo(20, 'x')): JsValue)).toMap)
    val converted = SqlRows.toRows(raw)
    val inPermit  = (usedAfterGc() - before) / 1048576.0
    require(raw.nonEmpty && converted.nonEmpty)
    val kept = converted.take(RowCeiling)
    val post = { val used = usedAfterGc() - before; require(kept.nonEmpty); used / 1048576.0 }
    results += Measured(name, inPermit, post, s"$rows rows x 10 columns x 20 chars")
  }

  private object SqlRows {
    def toRows(rows: Seq[Map[String, JsValue]]): Vector[JsValue] = rows.map(r => JsObject(r)).toVector
  }

  private val Sixteen = 16L * Mib
  private val Eight   = 8L * Mib

  "A large REST/SQL read" should {
    "measure the heap each worst-case shape holds in the permit and after release" in {
      val tinyAtBudget    = ((Budget - 1) / 2).toInt // `[{"a":1},...]`: 2 values an element, +1 for the array
      val numbersAtBudget = (Budget - 1).toInt
      measureShape("S1 16MiB sleeper-shaped single document", Sixteen, Int.MaxValue, i => sleeperRow(i, 1300))
      measureShape("S2 16MiB of 25000 flat objects", Sixteen, RowCeiling, i => flatRow(i, 660))
      measureShape("S5a 16MiB tiny objects (over budget)", Sixteen, Int.MaxValue, i => s"""{"a":${i % 10}}""")
      measureShape("S5b 16MiB one-digit numbers (over budget)", Sixteen, Int.MaxValue, i => (i % 10).toString)
      measureShape("S5a-budget tiny objects at budget", Long.MaxValue, tinyAtBudget, i => s"""{"a":${i % 10}}""")
      measureShape("S5b-budget one-digit numbers at budget", Long.MaxValue, numbersAtBudget, i => (i % 10).toString)
      measureShape("S5d-budget 4-field objects at budget", Long.MaxValue, ((Budget - 1) / 5).toInt, i => s"""{"a":${i % 10},"b":1,"c":2,"d":3}""")
      measureShape("S5e-budget 10-field objects at budget", Long.MaxValue, ((Budget - 1) / 11).toInt, i => s"""{"a":${i % 10},"b":1,"c":2,"d":3,"e":4,"f":5,"g":6,"h":7,"i":8,"j":9}""")
      measureShape("S5f-budget short strings at budget", Long.MaxValue, (Budget - 1).toInt, i => "\"" + (i % 10) + "\"")
      measureShape("S5g-budget nested arrays at budget", Long.MaxValue, ((Budget - 1) / 2).toInt, i => s"[${i % 10}]")
      measureShape("S5a@8MiB tiny objects (today, no scan)", Eight, Int.MaxValue, i => s"""{"a":${i % 10}}""", scan = false)
      measureShape("S5b@8MiB one-digit numbers (today, no scan)", Eight, Int.MaxValue, i => (i % 10).toString, scan = false)
      measurePaged("S3 paged 25000 rows, 8MiB pages", Eight)
      measurePaged("S7 paged 25000 rows, 16MiB pages", Sixteen)
      measureSql("S4 sql 25000 rows x 10 cols", RowCeiling + 1)
      val report = results
        .map(m => f"${m.name}%-48s in-permit ${m.inPermitMb}%8.1f MB  post-release ${m.postReleaseMb}%8.1f MB  ${m.detail}")
        .mkString("\n")
      info("\n" + report)
      evidencePath.foreach { p =>
        Files.write(Paths.get(p), (report + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)
      }
      // D4 + D11 decision rule: every opt-in worst case (the ceiling-sized shapes, the budget-sized dense shapes, paged) within 192 MB in permit,
      // S3 and S4 (the row ceiling at the default body limit) too, the Sleeper-shaped S1 admitted, the over-budget dense bodies refused unparsed.
      val within = results.filterNot(_.name.contains("(today"))
      all(within.map(_.inPermitMb)) should be <= 192.0
      results.find(_.name.startsWith("S1")).get.detail should include("kept 12906")
      all(results.filter(_.name.contains("(over budget)")).map(_.detail)) should include("REFUSED by scan")
      results should not be empty
    }
  }
}
