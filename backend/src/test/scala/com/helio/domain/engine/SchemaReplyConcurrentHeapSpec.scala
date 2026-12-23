package com.helio.domain.engine

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.{InferredFieldResponse, InferredSchemaResponse}
import com.helio.domain.model.DataFieldType
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

/** HEL-2215 task 1.1: the ticket's three wide-reply cases at the ticket's concurrency, through the inference path a REST infer takes
 *  (the reply's parse, `SchemaInferenceEngine.inferSchemaFromRows`, the response objects, its JSON and UTF-8 bytes), each worker
 *  keeping its reply until its response bytes exist. Gated by `HELIO_SCHEMA_HEAP_EVIDENCE_PATH` and `HELIO_SCHEMA_HEAP_SCENARIO`
 *  (`flat3`, `flat4`, `nested100k16`, `nested197k4`); run under `HELIO_TEST_JVM_XMX=1536m`. The 256 MB of other live data the
 *  reviewer held is held here as 256 one-MiB arrays. One measurement JVM at a time. */
class SchemaReplyConcurrentHeapSpec extends AnyWordSpec with Matchers with JsonProtocols {

  private val evidencePath = sys.env.get("HELIO_SCHEMA_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_SCHEMA_HEAP_SCENARIO")
  private val label        = sys.env.getOrElse("HELIO_SCHEMA_HEAP_LABEL", "BEFORE")
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private def oneInference(prefixLen: Int, fields: Int): (Int, Int) = {
    val text   = SchemaHeapReplies.replyText(prefixLen, fields)
    val json   = text.parseJson
    val schema = SchemaInferenceEngine.inferSchemaFromRows(Vector(json)).fold(e => throw new IllegalStateException(e), identity)
    val resp   = InferredSchemaResponse(schema.fields.map(f => InferredFieldResponse(f.name, f.displayName, DataFieldType.asString(f.dataType), f.nullable)).toVector, None)
    val bytes  = resp.toJson.compactPrint.getBytes(StandardCharsets.UTF_8)
    (schema.fields.size, bytes.length)
  }

  "wide replies at the ticket's concurrency" should {
    "complete, be refused, or wait, and never run the JVM out of memory" in {
      if (!enabled) cancel("set HELIO_SCHEMA_HEAP_EVIDENCE_PATH and HELIO_SCHEMA_HEAP_SCENARIO")
      val (workers, prefixLen, fieldCount) = SchemaHeapReplies.cases.getOrElse(scenario.get, fail(s"unknown scenario ${scenario.get}"))
      val rt = Runtime.getRuntime
      append(s"== $label ${scenario.get}: workers=$workers prefixLen=$prefixLen fields=$fieldCount maxHeap=${rt.maxMemory / 1048576} MiB cpus=${rt.availableProcessors} java=${System.getProperty("java.version")}")
      val other   = Array.fill(256)(new Array[Byte](1 << 20))
      val start   = new CountDownLatch(1)
      val done    = new CountDownLatch(workers)
      val oom     = new AtomicInteger(0)
      val ok      = new AtomicInteger(0)
      val refused = new AtomicInteger(0)
      (0 until workers).foreach { n =>
        val t = new Thread(() => {
          start.await()
          try {
            val (columns, size) = oneInference(prefixLen, fieldCount)
            ok.incrementAndGet(); append(s"worker $n: completed fields=$columns responseBytes=$size")
          } catch {
            case _: OutOfMemoryError => oom.incrementAndGet(); append(s"worker $n: OutOfMemoryError")
            case e: IllegalStateException => refused.incrementAndGet(); append(s"worker $n: refused (${e.getMessage})")
          } finally done.countDown()
        }, s"schema-heap-$n")
        t.setDaemon(true); t.start()
      }
      start.countDown()
      done.await(9, TimeUnit.MINUTES) shouldBe true
      append(s"RESULT $label ${scenario.get}: completed=${ok.get} refused=${refused.get} outOfMemory=${oom.get} of $workers (other live data ${other.length} MiB)")
      oom.get shouldBe 0
    }
  }
}
