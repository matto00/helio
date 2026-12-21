package com.helio.testsupport

import com.helio.domain.engine.{JsonFlattener, PipelineRowJson, SchemaInferenceEngine, SourceReadLimits}
import spray.json._

import java.nio.file.{Files, Paths}
import java.util.concurrent.{Callable, CyclicBarrier, Executors}

/** HEL-2205 task 3.4: measures the bounded flattening on the worst shapes the limits admit, run by hand under a small heap (never by sbt):
 *  `java -Xmx1536m -cp <test classpath> com.helio.testsupport.NameBoundMeasure <mode> ...`. Every number it prints comes from the code under test.
 *
 *  Modes (see `main`): `conc` (reads at the limit at once), `wide` (one read of very many short names, or of the fewest longest ones), `shared` (rows sharing
 *  the same names), `file` (a JSON file as one reply), `timing` (added time on 25,000 rows x 60 fields). */
object NameBoundMeasure {

  private def b36(i: Int): String = ("0000" + Integer.toString(i, 36)).takeRight(4)

  /** A key of counted length at most `counted` in the named character class. */
  private def key(kind: String, counted: Int): String = kind match {
    case "letters" => "k" * counted
    case "cjk"     => "中" * counted
    case "caps"    => "中" + "K" * (counted - 1)
    case "ctl"     => "中" + "\u0001" * ((counted - 1) / 6)
    case other     => sys.error(s"unknown kind $other")
  }

  /** One reply: an array of `rows` rows, each `{parent: {f0000: 1, ...}}`, or flat when `parent` is empty. */
  private def body(parent: String, fields: Int, rows: Int): String = {
    val inner = new StringBuilder
    var i     = 0
    while (i < fields) { if (i > 0) inner.append(','); inner.append('"').append(b36(i)).append("\":1"); i += 1 }
    val row = if (parent.isEmpty) s"{$inner}" else s"{${JsString(parent).compactPrint}:{$inner}}"
    Vector.fill(rows)(row).mkString("[", ",", "]")
  }

  private def heapMb(): Long = { System.gc(); System.gc(); val r = Runtime.getRuntime; (r.totalMemory - r.freeMemory) / 1048576L }

  /** A reply to the three things a read ends in: the structure, its JSON text and the UTF-8 bytes of that text. */
  private def asSchema(text: String): AnyRef = {
    val rows = text.parseJson.asInstanceOf[JsArray].elements
    SchemaInferenceEngine.inferSchemaFromRows(rows) match {
      case Left(message) => message
      case Right(schema) =>
        val json = JsArray(schema.fields.map(f => JsObject("name" -> JsString(f.name), "displayName" -> JsString(f.displayName), "type" -> JsString("integer"), "nullable" -> JsBoolean(false))).toVector).compactPrint
        (schema, json, json.getBytes("UTF-8"))
    }
  }

  private def asRows(text: String): AnyRef = {
    val objects = text.parseJson.asInstanceOf[JsArray].elements.collect { case o: JsObject => o }
    JsonFlattener.detectMapPaths(objects) match {
      case Left(message) => message
      case Right(mapPaths) =>
        val rows = objects.map(PipelineRowJson.jsRowToRow(_, mapPaths))
        val json = JsArray(rows.map(r => JsObject(r.map { case (k, _) => k -> (JsNumber(1): JsValue) }): JsValue)).compactPrint
        (rows, json, json.getBytes("UTF-8"))
    }
  }

  /** Runs `threads` copies of `read` at once under `liveMb` of other live data; prints how many finished, were refused, or ran out of memory. */
  private def concurrently(label: String, text: String, threads: Int, liveMb: Int, read: String => AnyRef): Unit = {
    val live     = Array.fill(liveMb)(new Array[Byte](1048576 - 32))
    val before   = heapMb()
    val barrier  = new CyclicBarrier(threads)
    val pool     = Executors.newFixedThreadPool(threads)
    val started  = System.nanoTime()
    val outcomes = (1 to threads).map(_ => pool.submit(new Callable[String] {
      def call(): String =
        try { barrier.await(); read(text) match { case _: String => "refused"; case _ => "ok" } }
        catch { case _: OutOfMemoryError => "OOM" }
    })).map(_.get).groupBy(identity).map { case (k, v) => k -> v.size }
    pool.shutdown()
    println(s"$label body=${text.length} chars threads=$threads live=${live.length}MB heapBefore=${before}MB -> $outcomes in ${(System.nanoTime() - started) / 1000000L} ms")
  }

  def main(args: Array[String]): Unit = {
    val r = Runtime.getRuntime
    println(s"java ${System.getProperty("java.version")} cpus=${r.availableProcessors} maxHeap=${r.maxMemory / 1048576}MB")
    args(0) match {
      // conc <kind> <keyCounted> <threads> <liveMb> <schema|rows>: one batch at the repeated-text limit, read by `threads` at once.
      case "conc" =>
        val parent = key(args(1), args(2).toInt)
        val excess = BoundaryBatches.counted(parent) + 1 + 4 - SourceReadLimits.NestedNameFreeChars
        val fields = (SourceReadLimits.MaxNestedNameExcessChars / excess).toInt
        concurrently(s"${args(1)} parent=${args(2)} fields=$fields ${args(5)}", body(parent, fields, 1), args(3).toInt, args(4).toInt, if (args(5) == "schema") asSchema else asRows)
      // wide <kind|flat> <fields> <parentCounted> <schema|rows> [threads]: one read of very many four-character fields.
      case "wide" =>
        val parent = if (args(1) == "flat") "" else key(args(1), args(3).toInt)
        concurrently(s"${args(1)} fields=${args(2)} parent=${args(3)} ${args(4)}", body(parent, args(2).toInt, 1), if (args.length > 5) args(5).toInt else 1, 0, if (args(4) == "schema") asSchema else asRows)
      // shared <kind> <rows> <fields> <parentCounted> <schema|rows>: many rows sharing the same names.
      case "shared" =>
        concurrently(s"${args(1)} rows=${args(2)} fields=${args(3)} parent=${args(4)} ${args(5)}", body(key(args(1), args(4).toInt), args(3).toInt, args(2).toInt), 1, 0, if (args(5) == "schema") asSchema else asRows)
      // file <path>: one JSON file as the whole reply (an object is one row).
      case "file" =>
        val text = new String(Files.readAllBytes(Paths.get(args(1))), "UTF-8")
        val wrapped = if (text.trim.startsWith("[")) text else s"[$text]"
        val objects = wrapped.parseJson.asInstanceOf[JsArray].elements.collect { case o: JsObject => o }
        println(s"rows=${objects.size} detectMapPaths=${JsonFlattener.detectMapPaths(objects).map(m => s"accepted (${m.size} map paths)").merge}")
        concurrently("file schema", wrapped, 1, 0, asSchema)
      // timing: the time detectMapPaths adds over the classification it replaced, against flattening's own time, on 25,000 rows x 60 nested fields.
      case "timing" =>
        val objs = Vector.tabulate(25000)(row => JsObject("stats_of_the_season" -> JsObject((0 until 60).map(i => f"points_scored_x$i%05d" -> (JsNumber(row + i): JsValue)).toMap)))
        var sink = 0L
        (1 to 7).foreach { n =>
          val t0       = System.nanoTime
          val legacy   = LegacyFlattening.detectMapPaths(objs)
          val t1       = System.nanoTime
          val current  = JsonFlattener.detectMapPaths(objs).toOption.get
          val t2       = System.nanoTime
          objs.foreach(o => sink += JsonFlattener.leaves(o, current).size)
          val t3 = System.nanoTime
          require(legacy == current)
          if (n > 3) println(f"classify before ${(t1 - t0) / 1e6}%.0f ms; detectMapPaths now ${(t2 - t1) / 1e6}%.0f ms; leaves ${(t3 - t2) / 1e6}%.0f ms; added ${100.0 * ((t2 - t1) - (t1 - t0)) / ((t1 - t0) + (t3 - t2))}%.1f%% of flattening")
        }
        println(s"sink=$sink")
      case other => sys.error(s"unknown mode $other")
    }
  }
}
