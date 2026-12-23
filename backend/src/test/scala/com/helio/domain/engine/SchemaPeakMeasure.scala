package com.helio.domain.engine

import com.helio.services.sources.SchemaInferenceFacade
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}
import java.util.concurrent.atomic.AtomicBoolean

/** HEL-2215 task 1.2: the PEAK live set (C2) of the three charge kinds, per reply shape. A main object, never run by `testFull`
 *  (run: `sbt "Test/runMain com.helio.domain.engine.SchemaPeakMeasure <out file> <shape>..."`, one JVM).
 *
 *  Method: a sampler thread runs `System.gc()` back to back for the whole stage and records the highest live heap seen (a full
 *  collection leaves exactly the live set), so a transient inside `fieldsOver` (its sequences, sorts, display names) is caught when a
 *  sample lands on it; the sampler runs for tens to hundreds of collections per stage. Every figure is the sampled maximum minus the
 *  live heap before the stage (the parsed reply is held by the read's parse reservation, not by the schema charge).
 *  Stages: held = infer + the written vector (D2 `heldBytes` for a saver); save = the extra the column's AST, String and UTF-8 bytes
 *  take on top of held (D7); dry = infer + its SchemaField view, the phase sub-charge (D3b). */
object SchemaPeakMeasure {

  private def live(): Long = { System.gc(); val r = Runtime.getRuntime; r.totalMemory - r.freeMemory }
  private def stable(): Long = { var i = 0; while (i < 3) { System.gc(); Thread.sleep(100); i += 1 }; live() }
  private def mib(b: Long): String = f"${b / 1048576.0}%.1f"

  private def peak[T](f: () => T): (T, Long) = {
    val stop = new AtomicBoolean(false)
    @volatile var max = 0L
    // sleep twice as long as the collection took, so the stage keeps about two thirds of the CPU and still finishes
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
  private def cjk(i: Int, len: Int): String = { val sb = new StringBuilder(len); var k = 0; while (k < len) { sb.append((0x4e00 + ((i * 31 + k * 7) % 20000)).toChar); k += 1 }; sb.toString }

  private def children(n: Int): String = (0 until n).map(i => "\"" + name4(i) + "\":1").mkString(",")

  /** `(label, reply text)`. */
  def shape(name: String): String = name match {
    case "flat100k"    => "{" + children(100000) + "}"
    case "flat400k"    => "{" + children(400000) + "}"
    case "flat700k"    => "{" + children(700000) + "}"
    case "nested100k"  => "{\"" + "Ж" * 59 + "\":{" + children(100000) + "}}"
    case "nested197k"  => "{\"" + "Ж" * 80 + "\":{" + children(197000) + "}}"
    // HEL-2205's 4,000-character key over 4,250 fields is now refused by the nested-name limit (4 Mi repeated characters): 1,000 is the most that is read
    case "cjknested"   => "{\"" + cjk(0, 4000) + "\":{" + children(1000) + "}}"
    case "cjkflat600"  => "{" + (0 until 600).map(i => "\"" + cjk(i, 4000) + "\":1").mkString(",") + "}"
    case "cjkflat3k"   => "{" + (0 until 3000).map(i => "\"" + cjk(i, 800) + "\":1").mkString(",") + "}"
    case "sleeper"     => new String(Files.readAllBytes(Paths.get(sys.env("HELIO_SLEEPER_PATH"))), UTF_8)
    case other         => sys.error(s"unknown shape $other")
  }

  def main(args: Array[String]): Unit = {
    val out = args(0)
    def line(s: String): Unit = { println(s); Files.write(Paths.get(out), (s + "\n").getBytes(UTF_8), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND); () }
    val rt = Runtime.getRuntime
    line(s"== SchemaPeakMeasure maxHeap=${rt.maxMemory / 1048576} MiB cpus=${rt.availableProcessors} java=${System.getProperty("java.version")}")
    args.drop(1).foreach { name =>
      var json: JsValue = shape(name).parseJson
      val rows           = Vector(json)
      val counts         = JsonFlattener.detectColumns(rows.collect { case o: JsObject => o }).fold(e => sys.error(e), identity)
      val base           = stable()
      // held: infer + written vector, both kept
      val heldExtra = (1 to 2).map { _ => peak { () => val s = SchemaInferenceEngine.inferSchemaFromRows(rows).fold(e => sys.error(e), identity); SchemaInferenceFacade.toSchemaFields(s).size } }.map(_._2).max
      val ((schema, written), heldAbs0) = peak { () =>
        val s = SchemaInferenceEngine.inferSchemaFromRows(rows).fold(e => sys.error(e), identity)
        (s, SchemaInferenceFacade.toSchemaFields(s))
      }
      val heldAtRest = stable() - base
      val held       = math.max(heldAbs0, heldExtra) - base // base is the live heap before any of the three runs
      // schema-only (a non-saving caller: infer, refresh preview without a save)
      val schemaOnlyAtRest = { val x = stable(); val s2 = SchemaInferenceEngine.inferSchemaFromRows(rows).fold(e => sys.error(e), identity); val d = stable() - x; if (s2.fields.isEmpty) 0L else d }
      // dry-run phase: infer + view, discarded at the end (measured like held; its peak is the phase charge)
      val b2 = stable()
      val dryRuns = (1 to 3).map { _ => peak { () => val s = SchemaInferenceEngine.inferSchemaFromRows(rows).fold(e => sys.error(e), identity); (s.fields.size, SchemaInferenceFacade.toSchemaFields(s).size) } }
      val dryKeep = dryRuns.head._1
      val dry     = dryRuns.map(_._2).max - b2
      // save stage: the column AST + compactPrint String + UTF-8 bytes on top of held (schema + written kept)
      val vf = DefaultJsonProtocol.vectorFormat(PipelineAnalyzeService.schemaFieldJsonFormat)
      val b3 = stable()
      // the stage only allocates (AST, then String, then bytes, all alive at its end), so the live set at its end IS its peak; a sampler would miss it
      val ast   = written.toJson(vf)
      val str   = ast.compactPrint
      val bytes = str.getBytes(UTF_8)
      val save  = stable() - b3
      if (ast.hashCode == 0 && str.isEmpty) line("unreachable")
      line(s"RESULT shape=$name columns=${counts.columns} columnNameChars=${counts.columnNameChars} replyChars=${shape0(name, json)} " +
        s"heldPeakMiB=${mib(held)} heldAtRestMiB=${mib(heldAtRest)} schemaOnlyAtRestMiB=${mib(schemaOnlyAtRest)} dryPeakMiB=${mib(dry)} savePeakExtraMiB=${mib(save)} " +
        s"(bytes=${bytes.length} dryKeep=$dryKeep)")
      json = null
    }
  }

  private def shape0(name: String, json: JsValue): Int = json match { case o: JsObject => o.fields.size; case _ => 0 }
}
