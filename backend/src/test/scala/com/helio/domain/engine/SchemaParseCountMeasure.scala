package com.helio.domain.engine

import com.helio.domain.connectors.JsonValueScan
import org.apache.pekko.util.ByteString
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.concurrent.atomic.AtomicBoolean

/** HEL-2215 ruling b1c80b: what a default-limit reply really holds while its parse reservation is taken, against
 *  `SourceReadLimits.estimateParseBytes`. A main object, never run by `testFull`
 *  (run: `sbt "Test/runMain com.helio.domain.engine.SchemaParseCountMeasure <out file> <shape>..."`, one JVM).
 *
 *  Method (the one of `DefaultReadHeapSpec` and `SchemaPeakMeasure`): the reading is the highest live heap a back-to-back `System.gc()` sampler saw
 *  during the stage, minus the live heap before the body was built, so the body, its decoded `String` and the parsed tree all count. Two stages:
 *  `parse` = decode + `parseJson` (the text is still live at the stage's end, which is read exactly once, deterministically), and `count` = the
 *  tree plus the body kept, while `JsonFlattener.detectColumns` runs over the rows an infer reads (up to 25,000) -- the parse reservation covers both
 *  until the read ends. `live` is the larger of the two, the figure the estimate must cover at 1.10x. The estimate is production's. */
object SchemaParseCountMeasure {

  private def live(): Long = { System.gc(); val r = Runtime.getRuntime; r.totalMemory - r.freeMemory }
  private def stable(): Long = { var i = 0; while (i < 3) { System.gc(); Thread.sleep(100); i += 1 }; live() }
  private def mib(b: Long): String = f"${b / 1048576.0}%.1f"

  private def peak[T](f: () => T): (T, Long) = {
    val stop = new AtomicBoolean(false)
    @volatile var max = 0L
    val sampler = new Thread(() => while (!stop.get) { val t0 = System.nanoTime; val u = live(); if (u > max) max = u; Thread.sleep(math.max(20L, 2 * (System.nanoTime - t0) / 1000000L)) }, "peak-sampler")
    sampler.setDaemon(true); sampler.start()
    val out = try f() finally { stop.set(true); sampler.join() }
    (out, max)
  }

  private val Digits = "0123456789abcdefghijklmnopqrstuvwxyz"
  private def name4(i: Int): String = {
    val sb = new StringBuilder(4); var n = i; var k = 0
    while (k < 4) { sb.append(Digits.charAt(n % 36)); n /= 36; k += 1 }
    sb.toString
  }
  private def children(n: Int): String = (0 until n).map(i => "\"" + name4(i) + "\":1").mkString(",")

  private val Eight = 8L * 1024L * 1024L

  private def sleeperRow(i: Int, width: Int): String = {
    val head =
      s"""{"player_id":"$i","first_name":"First$i","last_name":"Last$i","position":"WR","team":"T${i % 32}","status":"Active","number":${i % 99},""" +
        s""""fantasy_positions":["WR","RB"],"injury_status":null,"depth_chart_order":${i % 5},"metadata":{"channel_id":"c$i","rookie_year":"2019","college":"X"},""" +
        s""""search_full_name":"first$i last$i","hashtag":"#first$i-last$i","years_exp":${i % 12},"notes":""""
    head + ("n" * math.max(0, width - head.length - 3)) + "\"}"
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
  private def flatRow(i: Int): String = s"""{"id":$i,"a":"v$i","b":${i * 3},"c":"w$i","d":${i % 7},"e":"x$i","f":${i % 13},"g":"y$i","h":"${"p" * 250}"}"""

  /** `prefix` + items joined by commas until the body reaches `target` bytes (or `maxItems`) + `suffix`. */
  private def bodyOf(target: Long, maxItems: Int, prefix: String, suffix: String, item: Int => String): String = {
    val sb = new java.lang.StringBuilder(math.min(target, 12L * 1024L * 1024L).toInt + 64).append(prefix)
    var n  = 0
    while (sb.length < target && n < maxItems) { if (n > 0) sb.append(','); sb.append(item(n)); n += 1 }
    sb.append(suffix).toString
  }

  private val arrayRows: JsValue => Vector[JsValue] = { case JsArray(e) => e; case o => Vector(o) }
  private def fieldRows(f: String): JsValue => Vector[JsValue] = {
    case o: JsObject => o.fields.get(f) match { case Some(JsArray(e)) => e; case _ => Vector(o) }
    case o           => Vector(o)
  }

  private val Disjoint   = """dj(\d+)x(\d+)""".r
  private val NestedWide = """nw(\d+)x(\d+)x(\d+)""".r // HEL-2215 D9 round 3: rows x fan x levels (SchemaHeapReplies.nestedWideText)

  /** HEL-2215 D9 round 2: an array of `rows` objects of `keys` keys each, every key of every row different (`rows x keys` distinct columns, widest object `keys`). */
  private def disjoint(rows: Int, keys: Int): String = {
    val sb = new java.lang.StringBuilder(rows * keys * 10 + 16).append('[')
    var r  = 0
    while (r < rows) {
      if (r > 0) sb.append(',')
      sb.append('{')
      var k = 0
      while (k < keys) { if (k > 0) sb.append(','); sb.append('"').append(java.lang.Integer.toString(r * keys + k, 36)).append("\":1"); k += 1 }
      sb.append('}'); r += 1
    }
    sb.append(']').toString
  }

  /** `(reply text, rows an infer reads from the parsed tree)`. */
  private def shape(name: String): (String, JsValue => Vector[JsValue]) = name match {
    case Disjoint(r, k) => (disjoint(r.toInt, k.toInt), arrayRows)
    case NestedWide(r, f, l) => (SchemaHeapReplies.nestedWideText(r.toInt, f.toInt, l.toInt), arrayRows)
    case "flat930k"    => ("{" + children(930000) + "}", arrayRows)
    case "flat700k"    => ("{" + children(700000) + "}", arrayRows)
    case "flat100k"    => ("{" + children(100000) + "}", arrayRows)
    case "nested100k"  => ("{\"" + "Ж" * 59 + "\":{" + children(100000) + "}}", arrayRows)
    case "nested197k"  => ("{\"" + "Ж" * 80 + "\":{" + children(197000) + "}}", arrayRows)
    case "sleeper"     => (new String(Files.readAllBytes(Paths.get(sys.env("HELIO_SLEEPER_PATH"))), UTF_8), arrayRows)
    case "S5a"         => (bodyOf(Eight, Int.MaxValue, "[", "]", i => s"""{"a":${i % 10}}"""), arrayRows)
    case "S5b"         => (bodyOf(Eight, Int.MaxValue, "[", "]", i => (i % 10).toString), arrayRows)
    case "S5d"         => (bodyOf(Eight, Int.MaxValue, "[", "]", i => s"""{"a":${i % 10},"b":1,"c":2,"d":3}"""), arrayRows)
    case "S5e"         => (bodyOf(Eight, Int.MaxValue, "[", "]", i => s"""{"a":${i % 10},"b":1,"c":2,"d":3,"e":4,"f":5,"g":6,"h":7,"i":8,"j":9}"""), arrayRows)
    case "S5g"         => (bodyOf(Eight, Int.MaxValue, "[", "]", i => s"[${i % 10}]"), arrayRows)
    case "S1"          => (bodyOf(Eight, Int.MaxValue, "[", "]", i => sleeperRow(i, 1300)), arrayRows)
    case "S2"          => (bodyOf(Eight, 25000, "[", "]", flatRow), arrayRows)
    case "R1"          => (bodyOf(Eight, Int.MaxValue, """{"data":[""", """],"next":"https://api.example.com/v1/items?page=2","total":99999}""", i => sleeperRow(i, 1000)), fieldRows("data"))
    case "R2"          => (bodyOf(Eight, Int.MaxValue, "[", "]", order), arrayRows)
    case "R3"          => (bodyOf(Eight, Int.MaxValue, "[", "]", wideRow), arrayRows)
    case "R4"          => (bodyOf(Eight, Int.MaxValue, """{"prices":[""", "]}", i => s"[${1700000000000L + i * 60000L},${12345 + i % 1000}.67]"), fieldRows("prices"))
    case "X1"          => (bodyOf(Eight, Int.MaxValue, "{", "}", i => "\"k" + i + "\":1"), arrayRows)
    case other         => sys.error(s"unknown shape $other")
  }

  private def bodyAndRows(name: String): (ByteString, JsValue => Vector[JsValue]) = {
    val (text, rowsOf) = shape(name)
    (ByteString.fromString(text, UTF_8), rowsOf)
  }

  /** One reply: the text is dropped before the count stage (the read keeps the body bytes and the tree). */
  private def measureOne(name: String, line: String => Unit): Unit = {
    val before = stable()
    val (body, rowsOf) = bodyAndRows(name) // the reply text is garbage once the bytes are made, as in the read
    val counts = JsonValueScan.scanWide(body, Long.MaxValue / 4)
    val estimate = SourceReadLimits.estimateParseBytes(counts.values, counts.keys, body.length.toLong, counts.width)
    val oldEstimate = 82L * counts.values + 82L * counts.keys + body.length.toLong * 17L / 4L
    var tree: JsValue = null
    // parse stage: sampled peak over three runs, and the deterministic reading at the end (body + text + tree all live)
    val parsePeaks = (1 to 2).map { _ => peak { () => body.utf8String.parseJson }._2 }
    var text: String = body.utf8String
    tree = text.parseJson
    val parseEnd = live()
    require(text.nonEmpty)
    text = null
    val treeAtRest = stable()
    // count stage: tree + body live, detectColumns over the rows an infer reads
    val rows = rowsOf(tree).take(if (name.startsWith("dj") || name.startsWith("nw")) Int.MaxValue else 25000).collect { case o: JsObject => o } // the real infer reads every row of the page
    val (res, countPeakAbs) = peak { () => JsonFlattener.detectColumns(rows) }
    val countPeak2 = (1 to 3).map(_ => peak { () => JsonFlattener.detectColumns(rows) }._2).max
    val columns = res.fold(e => s"refused($e)", c => s"${c.columns} columns")
    val parseLive = math.max(parsePeaks.max, parseEnd) - before
    val countLive = math.max(countPeakAbs, countPeak2) - before
    val liveSet   = math.max(parseLive, countLive)
    line(s"RESULT shape=$name bytes=${body.length} values=${counts.values} keys=${counts.keys} widest=${counts.widestObject} level=${counts.distinctKeys} rows=${rows.size} $columns " +
      s"parsePeakMiB=${mib(parseLive)} treeAtRestMiB=${mib(treeAtRest - before)} countPeakMiB=${mib(countLive)} liveMiB=${mib(liveSet)} " +
      s"oldEstimateMiB=${mib(oldEstimate)} estimateMiB=${mib(estimate)} ratioEstimateOverLive=${f"${estimate.toDouble / liveSet}%.2f"}")
    if (tree.hashCode == 1 && rows.isEmpty) line("unreachable")
  }

  /** `est:<shape>`: only the production estimate of the shape's reply (no live-set measurement): what the scan reports and what the estimate prices it at. */
  private def estimateOnly(name: String, line: String => Unit): Unit = {
    val (body, _) = bodyAndRows(name)
    val c         = JsonValueScan.scanWide(body, Long.MaxValue / 4)
    val estimate  = SourceReadLimits.estimateParseBytes(c.values, c.keys, body.length.toLong, c.width)
    line(s"ESTIMATE shape=$name bytes=${body.length} values=${c.values} keys=${c.keys} widest=${c.widestObject} level=${c.distinctKeys} width=${c.width} estimateMiB=${mib(estimate)}")
  }

  def main(args: Array[String]): Unit = {
    val out = args(0)
    def line(s: String): Unit = { println(s); Files.write(Paths.get(out), (s + "\n").getBytes(UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND); () }
    val rt = Runtime.getRuntime
    line(s"== SchemaParseCountMeasure maxHeap=${rt.maxMemory / 1048576} MiB cpus=${rt.availableProcessors} java=${System.getProperty("java.version")}")
    args.drop(1).foreach(a => if (a.startsWith("est:")) estimateOnly(a.drop(4), line) else measureOne(a, line))
  }
}
