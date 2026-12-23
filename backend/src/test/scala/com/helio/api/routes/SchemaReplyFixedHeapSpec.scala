package com.helio.api.routes

import com.helio.api.protocols.sources.{InferredFieldResponse, InferredSchemaResponse}
import com.helio.domain.connectors.{PrincipalSlots, RestApiConnectorDriver, SchemaUnits, WeightedReadPool}
import com.helio.domain.engine.{SchemaHeapReplies, SourceReadLimits}
import com.helio.domain.model.{DataFieldType, EphemeralRestConfig, UserId}
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse}
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2215 task 4.3: the stage-1 harness's ticket cases (`SchemaReplyConcurrentHeapSpec`) against the FIXED code, through the fixed inference path
 *  of an infer route: the REST driver's unit-charged inference, the response objects the service builds, and the response body written as chunks
 *  by [[SchemaJsonStream]] (consumed and dropped, as a client reading steadily would), the unit held until the last chunk. Each worker is a different
 *  user on the production-sized rows pool. Every worker must complete, be refused busy or too wide, or wait; none may run the JVM out of memory.
 *  Gated by `HELIO_SCHEMA_HEAP_EVIDENCE_PATH` and `HELIO_SCHEMA_HEAP_SCENARIO`; run under `HELIO_TEST_JVM_XMX=1536m`, one measurement JVM at a time. */
class SchemaReplyFixedHeapSpec extends AnyWordSpec with Matchers {

  private val evidencePath = sys.env.get("HELIO_SCHEMA_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_SCHEMA_HEAP_SCENARIO")
  private val label        = sys.env.getOrElse("HELIO_SCHEMA_HEAP_LABEL", "AFTER")
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  "wide replies at the ticket's concurrency, through the fixed infer path" should {
    "complete, be refused, or wait, and never run the JVM out of memory" in {
      if (!enabled) cancel("set HELIO_SCHEMA_HEAP_EVIDENCE_PATH and HELIO_SCHEMA_HEAP_SCENARIO")
      val disjoint = SchemaHeapReplies.disjointCases.get(scenario.get)
      val nestedWide = SchemaHeapReplies.nestedWideCases.get(scenario.get) // HEL-2215 D9 round 3: wide at every level
      val (workers, prefixLen, fieldCount) =
        nestedWide.map { case (w, rows, fan, _) => (w, rows, fan) }.orElse(disjoint).getOrElse(SchemaHeapReplies.cases.getOrElse(scenario.get, fail(s"unknown scenario ${scenario.get}")))
      val rt = Runtime.getRuntime
      append(s"== $label ${scenario.get}: workers=$workers ${if (disjoint.isDefined || nestedWide.isDefined) s"rows=$prefixLen keysPerRow" else s"prefixLen=$prefixLen fields"}=$fieldCount maxHeap=${rt.maxMemory / 1048576} MiB cpus=${rt.availableProcessors} java=${System.getProperty("java.version")}")
      // ONE pool and one slot table for every worker: `SchemaUnits` takes both strictly (HEL-2215: by-name once made a new 352 MiB pool per `open`)
      // (16 workers = 16 pools, no cross-worker gating). The first version of this harness had that defect (ruling b1c80b measurement, red-evidence/b1c80b-*).
      val rowsPool  = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis)
      val userSlots = new PrincipalSlots(SourceReadLimits.PerPrincipalSlots)
      val units     = new SchemaUnits(rowsPool, userSlots)
      implicit val system: ActorSystem[Any] = ActorSystem[Any](Behaviors.empty[Any], "schema-fixed-heap")
      // the REAL fetch path: a local HTTP server serves the reply and the driver has no fetchOverride, so every read goes through
      // RestRequestIssuer.issuePage and takes the production slot, body and parse reservations (DefaultReadPools.shared) and the large-read gate
      val replyBytes = ByteString(
        nestedWide.map { case (_, rows, fan, levels) => SchemaHeapReplies.nestedWideText(rows, fan, levels) }
          .getOrElse(if (disjoint.isDefined) SchemaHeapReplies.disjointText(prefixLen, fieldCount) else SchemaHeapReplies.replyText(prefixLen, fieldCount))
      )
      val binding    = Await.result(Http(system.classicSystem).newServerAt("localhost", 0).bind(_ => Future.successful(HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, replyBytes)))), 30.seconds)
      val port       = binding.localAddress.getPort
      // the SSRF guard's injection seam (as ConnectorCustomHeadersDoneWhenSpec): localhost admitted, every other address class still refused
      val driver = new RestApiConnectorDriver(isBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr))
      val config = EphemeralRestConfig(url = s"http://localhost:$port/wide")
      val other  = Array.fill(256)(new Array[Byte](1 << 20))
      // the highest used heap seen (a sample every 20 ms, used after no forced GC), so a run that fits says by how much
      @volatile var sampling = true
      val peakUsed           = new AtomicLong(0L)
      val sampler            = new Thread(() => while (sampling) { peakUsed.accumulateAndGet(rt.totalMemory - rt.freeMemory, math.max(_, _)); Thread.sleep(20) }, "heap-sampler")
      sampler.setDaemon(true); sampler.start()
      val start  = new CountDownLatch(1)
      val done   = new CountDownLatch(workers)
      val oom, ok, refused = new AtomicInteger(0)
      (0 until workers).foreach { n =>
        val t = new Thread(() => {
          start.await()
          val unit = units.open(s"worker-$n")
          try {
            Await.result(driver.inferSchemaEphemeral(config, unit, Some(UserId(s"worker-$n"))), 5.minutes) match {
              case Left(message) => refused.incrementAndGet(); append(s"worker $n: refused ($message)")
              case Right(schema) =>
                val fields   = schema.fields.map(f => InferredFieldResponse(f.name, f.displayName, DataFieldType.asString(f.dataType), f.nullable)).toVector
                val response = InferredSchemaResponse(fields, None)
                val stream   = new SchemaJsonStream(SchemaShells.inferred(response))
                var bytes    = 0L
                stream.chunks.foreach(c => bytes += c.length) // a steady reader: each chunk is dropped once counted
                ok.incrementAndGet(); append(s"worker $n: completed fields=${fields.size} responseBytes=$bytes contentLength=${stream.contentLength}")
            }
          } catch {
            case _: OutOfMemoryError => oom.incrementAndGet(); append(s"worker $n: OutOfMemoryError")
          } finally { unit.close(); done.countDown() }
        }, s"schema-fixed-heap-$n")
        t.setDaemon(true); t.start()
      }
      start.countDown()
      done.await(9, TimeUnit.MINUTES) shouldBe true
      sampling = false
      append(s"RESULT $label ${scenario.get}: completed=${ok.get} refused=${refused.get} outOfMemory=${oom.get} of $workers (other live data ${other.length} MiB; peak used heap seen ${peakUsed.get / 1048576} MiB of ${rt.maxMemory / 1048576})")
      Await.result(binding.unbind(), 30.seconds)
      system.terminate()
      oom.get shouldBe 0
    }
  }
}
