package com.helio.domain.engine

import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.testsupport.InferenceResults._
import spray.json._

import java.lang.management.ManagementFactory
import java.lang.{StringBuilder => JStringBuilder}

/** HEL-1987 task 1: the deterministic shapes and helpers of the kept-rows measurement (`SourceRowsKeptHeapSpec`,
 *  `SourceRowsConcurrentHeapSpec`). Measurement support only: nothing here is production code and no coefficient here is shipped. */
object SourceRowsShapes {

  private val memory = ManagementFactory.getMemoryMXBean
  def usedAfterGc(): Long = { System.gc(); Thread.sleep(40); System.gc(); memory.getHeapMemoryUsage.getUsed }
  val Mb = 1048576.0

  // ---- JSON row generators (the HEL-1961 / HEL-1012 shapes) ---------------------------------------------------------------------

  def sleeperRow(i: Int, width: Int): String = {
    val head =
      s"""{"player_id":"$i","first_name":"First$i","last_name":"Last$i","position":"WR","team":"T${i % 32}","status":"Active","number":${i % 99},""" +
        s""""fantasy_positions":["WR","RB"],"injury_status":null,"depth_chart_order":${i % 5},"metadata":{"channel_id":"c$i","rookie_year":"2019","college":"X"},""" +
        s""""search_full_name":"first$i last$i","hashtag":"#first$i-last$i","years_exp":${i % 12},"notes":""""
    val pad = math.max(0, width - head.length - 3)
    head + ("n" * pad) + "\"}"
  }

  def flatRow(i: Int, width: Int): String = {
    val head = s"""{"id":$i,"a":"v$i","b":${i * 3},"c":"w$i","d":${i % 7},"e":"x$i","f":${i % 13},"g":"y$i",""" + "\"h\":"
    val pad  = math.max(0, width - head.length - 2)
    head + "\"" + ("p" * pad) + "\"}"
  }

  def order(i: Int): String =
    s"""{"id":$i,"status":"shipped","customer":{"name":"Customer $i","email":"c$i@example.com","tier":"gold"},""" +
      s""""address":{"street":"$i Main St","city":"Springfield","zip":"${10000 + i % 90000}","country":"US"},""" +
      s""""items":[${(0 until 4).map(j => s"""{"sku":"SKU-$i-$j","qty":${j + 1},"price":${(i % 100) + j}.99,"taxable":true}""").mkString(",")}],""" +
      s""""total":${i % 1000}.5,"note":null}"""

  def wideRow(i: Int): String =
    (0 until 40).map { f =>
      f % 4 match {
        case 0 => s""""f$f":${i + f}"""
        case 1 => s""""f$f":"s${i}_$f""""
        case 2 => s""""f$f":${(i + f) % 2 == 0}"""
        case _ => s""""f$f":null"""
      }
    }.mkString("{", ",", "}")

  def longText(i: Int): String = s"""{"id":$i,"title":"Doc $i","body":"${"lorem ipsum dolor sit amet " * 150}"}"""
  def pair(i: Int): String     = s"[${1700000000000L + i * 60000L},${12345 + i % 1000}.67]"
  def fourField(i: Int): String = s"""{"a":${i % 10},"b":1,"c":2,"d":3}"""

  final case class RestShape(name: String, rows: Int, pageRows: Int, item: Int => String)

  /** A REST read of `rows` rows in pages of `pageRows` (a single page when `pageRows >= rows`), exactly as `RestPagedFetch` accumulates (`acc ++ page`). */
  def restRead(shape: RestShape): Vector[JsValue] = {
    var acc = Vector.empty[JsValue]
    var from = 0
    while (from < shape.rows) {
      val n  = math.min(shape.pageRows, shape.rows - from)
      val sb = new JStringBuilder(n * 64).append('[')
      var i  = 0
      while (i < n) { if (i > 0) sb.append(','); sb.append(shape.item(from + i)); i += 1 }
      val text = sb.append(']').toString
      val page = text.parseJson match { case JsArray(e) => e; case o => Vector(o) }
      acc = acc ++ page
      from += n
    }
    acc
  }

  /** The engine's conversion of an outcome's rows (`EngineSourceLoadOps`): classify once over the batch, then convert every row. */
  def toEngineRows(rows: Vector[JsValue]): Seq[Row] = {
    val mapPaths = JsonFlattener.detectMapPaths(rows.collect { case o: JsObject => o })
    rows.map(PipelineRowJson.jsRowToRow(_, mapPaths))
  }

  // ---- features of a JSON row (what a kept-rows estimate can be priced from) --------------------------------------------------

  /** `values` counts every node (containers included), `keys` object keys, `chars` string-value characters, `keyChars` key characters. */
  final case class Feat(values: Long, keys: Long, chars: Long, keyChars: Long) {
    def +(o: Feat): Feat = Feat(values + o.values, keys + o.keys, chars + o.chars, keyChars + o.keyChars)
  }
  val NoFeat: Feat = Feat(0, 0, 0, 0)

  def feat(v: JsValue): Feat = v match {
    case JsString(s)  => Feat(1, 0, s.length.toLong, 0)
    case JsObject(f)  => f.foldLeft(Feat(1, 0, 0, 0)) { case (a, (k, x)) => a + Feat(0, 1, 0, k.length.toLong) + feat(x) }
    case JsArray(e)   => e.foldLeft(Feat(1, 0, 0, 0))((a, x) => a + feat(x))
    case _            => Feat(1, 0, 0, 0)
  }

  def featOf(rows: Seq[JsValue]): Feat = rows.foldLeft(NoFeat)((a, r) => a + feat(r))

  // ---- CSV generators ------------------------------------------------------------------------------------------------------------

  /** `rows` x `cols` CSV: a header then deterministic cells of `cellChars` characters (min 3), as bytes. */
  def csvBytes(rows: Int, cols: Int, cellChars: Int): Array[Byte] = {
    val sb = new JStringBuilder(rows * cols * (cellChars + 1) + 1024)
    (0 until cols).foreach { c => if (c > 0) sb.append(','); sb.append("col").append(c) }
    sb.append('\n')
    var r = 0
    while (r < rows) {
      var c = 0
      while (c < cols) {
        if (c > 0) sb.append(',')
        val base = (r * 31 + c).toString
        sb.append(base)
        var k = base.length
        while (k < cellChars) { sb.append(('a' + ((r + c + k) % 26)).toChar); k += 1 }
        c += 1
      }
      sb.append('\n')
      r += 1
    }
    sb.toString.getBytes("UTF-8")
  }

  // ---- dataset rows object (what `readDatasetRows` returns: columns + positional rows) --------------------------------------------

  def datasetObject(rows: Int, cols: Int, textChars: Int): JsObject = {
    val columns = (0 until cols).map(c => JsObject("name" -> JsString(s"c$c"), "type" -> JsString(if (c % 3 == 0) "number" else "string"))).toVector
    val data = (0 until rows).map { r =>
      (0 until cols).map { c =>
        if (c % 3 == 0) JsNumber(r * 7 + c): JsValue
        else if (c % 7 == 1) JsNull
        else JsString((s"r${r}c$c" + "x" * textChars).take(math.max(4, textChars))): JsValue
      }.toVector
    }.map(cells => JsArray(cells): JsValue).toVector
    JsObject("columns" -> JsArray(columns), "rows" -> JsArray(data))
  }
}
