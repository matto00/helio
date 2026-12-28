package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.lang.management.ManagementFactory
import java.lang.{StringBuilder => JStringBuilder}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** HEL-1961 design D5: the heap ONE default-limit (8 MiB) REST read holds, measured per shape, so the parse-heap estimate
 *  `E = cV x values + cK x keys + cB x bytes` is fitted to numbers and not guessed. Same method as `LargeReadHeapSpec` (HEL-1012): the
 *  strict body, its decoded `String`, the parsed AST and the extracted rows are all live at once; a background sampler samples after GC
 *  while the parse runs; the reading is the maximum over the samples minus a double-GC reading taken before the body was built, in MB.
 *  A paged shape reports the PER-PAGE INCREMENT (page peak minus the post-GC reading at the start of that page, which holds the rows kept
 *  from earlier pages), since earlier pages' kept rows are the read's result and not parse heap.
 *
 *  Every shape reports body bytes, JSON values, object keys, the scan time (median of 7 after warm-up) and the reading.
 *  Forced GCs, the sampler, the readings and the scan timing run only with `HELIO_MEASURE=1`; without it they are reported as 0 and the
 *  deterministic checks (counts, estimate against the budget, pool admission) run on the same bodies.
 *  `HELIO_HEAP_EVIDENCE_PATH` writes the report there. */
class DefaultReadHeapSpec extends AnyWordSpec with Matchers {

  private val measuring = sys.env.get("HELIO_MEASURE").contains("1")

  private val memory = ManagementFactory.getMemoryMXBean
  private def usedAfterGc(): Long =
    if (!measuring) 0L else { System.gc(); Thread.sleep(40); System.gc(); memory.getHeapMemoryUsage.getUsed }

  private val Mib          = 1024L * 1024L
  private val Eight        = 8L * Mib
  private val RowCeiling   = 25000
  private val evidencePath = sys.env.get("HELIO_HEAP_EVIDENCE_PATH")

  private final case class Measured(name: String, bytes: Long, values: Long, keys: Long, scanMs: Double, readingMb: Double, postMb: Double, detail: String, widest: Long = 0L,
      readingCounts: Option[(Long, Long)] = None) {
    /** The production estimate (`SourceReadLimits.estimateParseBytes`) of this body, in MB. */
    def estimateMb: Double = SourceReadLimits.estimateParseBytes(values, keys, bytes, widest) / 1048576.0

    /** The estimate of the body the reading was taken on: in a paged shape that page need not be the one with the largest estimate. */
    def estimateAtReadingMb: Double = readingCounts.fold(estimateMb) { case (v, k) => SourceReadLimits.estimateParseBytes(v, k, bytes, widest) / 1048576.0 }
  }
  private val results = ArrayBuffer.empty[Measured]

  /** Values and keys of `body` by a plain scan (the measurement's own counter; production's is `JsonValueScan`). */
  private def valuesAndKeys(body: ByteString): (Long, Long) = {
    val s = body.utf8String
    var values = 0L; var keys = 0L; var i = 0; val n = s.length
    var pendingStr = false; var inToken = false
    while (i < n) {
      val c = s.charAt(i)
      if (c == '"') {
        var j = i + 1
        while (s.charAt(j) != '"') { if (s.charAt(j) == '\\') j += 1; j += 1 }
        var k = j + 1
        while (k < n && (s.charAt(k) == ' ' || s.charAt(k) == '\n')) k += 1
        if (k < n && s.charAt(k) == ':') keys += 1 else values += 1
        i = j + 1; inToken = false; pendingStr = false
      } else {
        c match {
          case '{' | '['                           => values += 1; inToken = false
          case '}' | ']' | ',' | ':' | ' ' | '\n' => inToken = false
          case _                                   => if (!inToken) { values += 1; inToken = true }
        }
        i += 1
      }
    }
    require(!pendingStr)
    (values, keys)
  }

  private def scanMillis(body: ByteString): Double = if (!measuring) 0.0 else {
    (1 to 3).foreach(_ => JsonValueScan.count(body, Long.MaxValue / 4)) // warm-up
    val times = (1 to 7).map { _ => val t = System.nanoTime(); JsonValueScan.count(body, Long.MaxValue / 4); (System.nanoTime() - t) / 1e6 }.sorted
    times(3)
  }

  private def sampled(samples: ArrayBuffer[Long])(parse: => Unit): Unit = {
    if (!measuring) parse
    else {
      @volatile var parsing = true
      val sampler = new Thread(() => while (parsing) { samples.synchronized(samples += usedAfterGc()); Thread.sleep(100) }, "default-read-sampler")
      sampler.setDaemon(true); sampler.start()
      try parse finally { parsing = false; sampler.join() }
    }
  }

  /** `prefix` + items joined by commas until the body reaches `target` bytes (or `maxItems`) + `suffix`. */
  private def bodyOf(target: Long, maxItems: Int, prefix: String, suffix: String, item: Int => String): (ByteString, Int) = {
    val sb = new JStringBuilder(math.min(target, 12L * Mib).toInt + 64).append(prefix)
    var n  = 0
    while (sb.length < target && n < maxItems) { if (n > 0) sb.append(','); sb.append(item(n)); n += 1 }
    (ByteString.fromString(sb.append(suffix).toString, StandardCharsets.UTF_8), n)
  }

  /** One page exactly as the production read does it: decode, parse, extract the rows (`rowsOf`), take `take`. Own method so no local is live
   *  when the caller samples after release. Returns the rows taken. */
  private def readPage(page: ByteString, rowsOf: JsValue => Vector[JsValue], take: Int, acc: ArrayBuffer[JsValue], samples: ArrayBuffer[Long]): Int = {
    var text: String = null; var ast: JsValue = null
    sampled(samples) { text = page.utf8String; ast = text.parseJson }
    val rows  = rowsOf(ast)
    val taken = rows.take(take)
    acc ++= taken
    samples += usedAfterGc()
    require(page.nonEmpty && text.nonEmpty && rows.nonEmpty)
    taken.size
  }

  private val arrayRows: JsValue => Vector[JsValue] = { case JsArray(e) => e; case o => Vector(o) }
  private def fieldRows(f: String): JsValue => Vector[JsValue] = {
    case o: JsObject => o.fields.get(f) match { case Some(JsArray(e)) => e; case _ => Vector(o) }
    case o           => Vector(o)
  }

  private def measure(name: String, target: Long, maxItems: Int, prefix: String, suffix: String, item: Int => String, rowsOf: JsValue => Vector[JsValue] = arrayRows): Unit = {
    val before = usedAfterGc()
    val samples = ArrayBuffer.empty[Long]
    val acc     = ArrayBuffer.empty[JsValue]
    val (page, n) = bodyOf(target, maxItems, prefix, suffix, item)
    val bytes = page.length.toLong
    val (values, keys) = valuesAndKeys(page)
    // The recorded E must be the production E: the production scanner agrees with this spec's own counter on every shape (deterministic, ungated).
    withClue(name)(JsonValueScan.scan(page, Long.MaxValue / 4) shouldBe JsonValueScan.Counts(values, keys))
    val scan   = scanMillis(page)
    val before2 = usedAfterGc() // includes the body held; the reading is against the pre-body baseline
    require(before2 >= before)
    val kept   = readPage(page, rowsOf, RowCeiling, acc, samples)
    val reading = (samples.max - before) / 1048576.0
    val post    = (usedAfterGc() - before) / 1048576.0
    require(acc.size == kept)
    results += Measured(name, bytes, values, keys, scan, reading, post, s"$n items, kept $kept", JsonValueScan.scanWide(page, Long.MaxValue / 4).width)
  }

  /** A paged shape: pages of ~`pageBytes` of Sleeper-shaped rows to `RowCeiling` rows; each page's INCREMENT. */
  private def measurePaged(name: String, pageBytes: Long): Unit = {
    val acc = ArrayBuffer.empty[JsValue]
    // The page reported (and checked against the budget) is the one with the largest ESTIMATE, known without any reading; the largest
    // reading, and the counts of the page it came from, are kept beside it for the opt-in margin check.
    var worstEstimate = 0L; var worstValues = 0L; var worstKeys = 0L; var worstScan = 0.0; var pages = 0
    var worst = 0.0; var atWorst = (0L, 0L)
    val base = usedAfterGc()
    while (acc.size < RowCeiling) {
      val start = acc.size
      val atStart = usedAfterGc()
      val samples = ArrayBuffer.empty[Long]
      val (page, _) = bodyOf(pageBytes, RowCeiling - start, "[", "]", i => sleeperRow(start + i, 1300))
      val (v, k) = valuesAndKeys(page)
      withClue(name)(JsonValueScan.scan(page, Long.MaxValue / 4) shouldBe JsonValueScan.Counts(v, k))
      val scan   = scanMillis(page)
      readPage(page, arrayRows, RowCeiling - start, acc, samples)
      val inc = (samples.max - atStart) / 1048576.0
      val estimate = SourceReadLimits.estimateParseBytes(v, k, pageBytes, 0L)
      if (estimate > worstEstimate) { worstEstimate = estimate; worstValues = v; worstKeys = k; worstScan = scan }
      if (inc > worst) { worst = inc; atWorst = (v, k) }
      pages += 1
    }
    results += Measured(name, pageBytes, worstValues, worstKeys, worstScan, worst, (usedAfterGc() - base) / 1048576.0, s"$pages pages, worst per-page increment, kept ${acc.size}",
      readingCounts = Some(atWorst).filter(_ => measuring))
  }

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

  private def order(i: Int): String =
    s"""{"id":$i,"status":"shipped","customer":{"name":"Customer $i","email":"c$i@example.com","tier":"gold"},""" +
      s""""address":{"street":"$i Main St","city":"Springfield","zip":"${10000 + i % 90000}","country":"US"},""" +
      s""""items":[${(0 until 4).map(j => s"""{"sku":"SKU-$i-$j","qty":${j + 1},"price":${(i % 100) + j}.99,"taxable":true}""").mkString(",")}],""" +
      s""""total":${i % 1000}.5,"note":null}"""

  private def wideRow(i: Int): String =
    (0 until 40).map { f =>
      f % 4 match {
        case 0 => s""""f$f":${i + f}"""
        case 1 => s""""f$f":"s${i}_$f""""
        case 2 => s""""f$f":${(i + f) % 2 == 0}"""
        case _ => s""""f$f":null"""
      }
    }.mkString("{", ",", "}")

  private def longText(i: Int): String = s"""{"id":$i,"title":"Doc $i","body":"${"lorem ipsum dolor sit amet " * 150}"}"""

  "A default-limit (8 MiB) REST read" should {
    "measure the heap each shape holds" in {
      // HEL-1012 shapes at 8 MiB
      measure("S5a tiny objects", Eight, Int.MaxValue, "[", "]", i => s"""{"a":${i % 10}}""")
      measure("S5b one-digit numbers", Eight, Int.MaxValue, "[", "]", i => (i % 10).toString)
      measure("S5d 4-field objects", Eight, Int.MaxValue, "[", "]", i => s"""{"a":${i % 10},"b":1,"c":2,"d":3}""")
      measure("S5e 10-field objects", Eight, Int.MaxValue, "[", "]", i => s"""{"a":${i % 10},"b":1,"c":2,"d":3,"e":4,"f":5,"g":6,"h":7,"i":8,"j":9}""")
      measure("S5f short strings", Eight, Int.MaxValue, "[", "]", i => "\"" + (i % 10) + "\"")
      measure("S5g nested arrays", Eight, Int.MaxValue, "[", "]", i => s"[${i % 10}]")
      measure("S1 sleeper-shaped single doc", Eight, Int.MaxValue, "[", "]", i => sleeperRow(i, 1300))
      measure("S2 flat objects (25000 max)", Eight, RowCeiling, "[", "]", i => flatRow(i, 330))
      // realistic
      measure("R1 paged list envelope (~1KB records)", Eight, Int.MaxValue, """{"data":[""", """],"next":"https://api.example.com/v1/items?page=2","total":99999}""",
        i => sleeperRow(i, 1000), fieldRows("data"))
      measure("R2 nested orders", Eight, Int.MaxValue, "[", "]", order)
      measure("R3 40-field wide rows", Eight, Int.MaxValue, "[", "]", wideRow)
      measure("R4 time-series pairs", Eight, Int.MaxValue, """{"prices":[""", "]}", i => s"[${1700000000000L + i * 60000L},${12345 + i % 1000}.67]", fieldRows("prices"))
      measure("R5 long-text records (~4KB)", Eight, Int.MaxValue, "[", "]", longText)
      // analytic extremes of an 8 MiB body
      measure("X1 one object, many short distinct keys", Eight, Int.MaxValue, "{", "}", i => "\"k" + i + "\":1", o => Vector(o))
      measure("X2 one 8 MiB string", 1L, 1, "[\"" + ("x" * (Eight.toInt - 4)) + "\"", "]", _ => "", arrayRows)
      measurePaged("S3 paged 25000 rows, 8MiB pages", Eight)
      val report = results
        .map(m => f"${m.name}%-44s bytes ${m.bytes}%9d values ${m.values}%9d keys ${m.keys}%9d scan ${m.scanMs}%7.1f ms reading ${m.readingMb}%7.1f MB E ${m.estimateMb}%7.1f MB post ${m.postMb}%7.1f MB  ${m.detail}")
        .mkString("\n")
      info("\n" + report)
      evidencePath.foreach { p =>
        Files.write(Paths.get(p), (report + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)
      }
      results should not be empty
      // HEL-1961 D2/D3 decision rules. Deterministic, computed from the counts alone: E fits the budget and an empty parse pool admits it.
      val pool = new WeightedReadPool(SourceReadLimits.DefaultReadPoolBytes)
      results.foreach { m =>
        withClue(m.name)(m.estimateMb should be <= SourceReadLimits.DefaultReadBudgetMb.toDouble)
        val e = SourceReadLimits.estimateParseBytes(m.values, m.keys, m.bytes, m.widest)
        withClue(m.name)(Await.result(pool.acquire(e, 1.second).future, 2.seconds) shouldBe true)
        pool.release(e)
      }
      // Timing- and heap-dependent assertions run only as an opt-in measurement (HELIO_MEASURE=1), so a slow CI runner cannot block a merge:
      // E is an upper bound of the measured reading with a 10% margin on every shape, no reading is over budget, no scan is over 50 ms.
      if (measuring)
        results.foreach { m =>
          withClue(m.name)(m.estimateAtReadingMb should be >= m.readingMb * 1.10)
          withClue(m.name)(m.readingMb should be <= SourceReadLimits.DefaultReadBudgetMb.toDouble)
          withClue(m.name)(m.scanMs should be <= 50.0)
        }
    }
  }
}
