package com.helio.domain.engine

import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.connectors.ConnectorResolveContext
import com.helio.domain.model.RestApiConfig
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2215 task 1.3: the run/preview path (rows kept by the engine, charged through `restRowBytes` against the shared rows pool) at the ticket's
 *  concurrency on the ticket's heap. Each worker takes the REAL driver's `fetch` (the rows unit, claim and charge) with the wide reply parsed inside
 *  the fetch override, so the parse tree is live while the driver selects and charges rows. Gated by `HELIO_SCHEMA_HEAP_EVIDENCE_PATH` and
 *  `HELIO_SCHEMA_HEAP_SCENARIO` (see [[SchemaHeapReplies.cases]]); `HELIO_SCHEMA_HEAP_MAXROWS` (default 10, a preview) sets the rows asked for; run
 *  under `HELIO_TEST_JVM_XMX=1536m`. 256 MB of other live data is held as in [[SchemaReplyConcurrentHeapSpec]]. */
class SchemaRunPathHeapSpec extends AnyWordSpec with Matchers {

  private val evidencePath = sys.env.get("HELIO_SCHEMA_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_SCHEMA_HEAP_SCENARIO")
  private val maxRows      = sys.env.get("HELIO_SCHEMA_HEAP_MAXROWS").map(_.toInt).getOrElse(10)
  private val label        = sys.env.getOrElse("HELIO_SCHEMA_HEAP_LABEL", "RUN-PATH")
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  "the run and preview path at the ticket's concurrency" should {
    "complete, be refused busy, or wait, and never run the JVM out of memory" in {
      if (!enabled) cancel("set HELIO_SCHEMA_HEAP_EVIDENCE_PATH and HELIO_SCHEMA_HEAP_SCENARIO")
      val (workers, prefixLen, fieldCount) = SchemaHeapReplies.cases.getOrElse(scenario.get, fail(s"unknown scenario ${scenario.get}"))
      val rt = Runtime.getRuntime
      append(s"== $label ${scenario.get}: workers=$workers prefixLen=$prefixLen fields=$fieldCount maxRows=$maxRows maxHeap=${rt.maxMemory / 1048576} MiB cpus=${rt.availableProcessors} java=${System.getProperty("java.version")}")
      implicit val system: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "schema-run-path-heap")
      try {
        val ec: ExecutionContext = ExecutionContext.fromExecutorService(Executors.newFixedThreadPool(workers))
        val driver = new RestApiConnectorDriver(fetchOverride = Some { _ =>
          Future { Right(SchemaHeapReplies.replyText(prefixLen, fieldCount).parseJson) }(ec)
        })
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
              val out = Await.result(driver.fetch(RestApiConfig(connectorId = "c"), maxRows, ConnectorResolveContext.Internal)(ec), 5.minutes)
              out.fold(
                e => { refused.incrementAndGet(); append(s"worker $n: refused ($e)") },
                o => { ok.incrementAndGet(); append(s"worker $n: completed rows=${o.rows.size}") }
              )
            } catch {
              case _: OutOfMemoryError => oom.incrementAndGet(); append(s"worker $n: OutOfMemoryError")
              case e: Throwable        => refused.incrementAndGet(); append(s"worker $n: failed (${e.getClass.getSimpleName}: ${e.getMessage})")
            } finally done.countDown()
          }, s"schema-run-heap-$n")
          t.setDaemon(true); t.start()
        }
        start.countDown()
        done.await(9, TimeUnit.MINUTES) shouldBe true
        append(s"RESULT $label ${scenario.get}: completed=${ok.get} refused=${refused.get} outOfMemory=${oom.get} of $workers (other live data ${other.length} MiB)")
        oom.get shouldBe 0
      } finally system.terminate()
    }
  }
}
