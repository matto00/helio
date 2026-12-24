package com.helio.api.routes.pipelines

import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, UserId}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, SchemaScope, StoredSchemaRead}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}
import scala.concurrent.{Await, Future}
import scala.concurrent.duration._

/** HEL-2238 tasks 1.3 and 3.2: the heap a whole proposal apply takes over a Sleeper-sized stored root (656,710 columns of 16 characters), against the claim the
 *  fixed code takes for it. A measurement, never part of the default run: gated by `HELIO_STORED_HEAP_EVIDENCE_PATH` and `HELIO_STORED_HEAP_SCENARIO`
 *  (`existing`: an existing root with a rename step and an Output on the step, so a derived node schema copied from the root list is measured too; `inline`:
 *  an inline REST root whose reply has the Sleeper column count, as `SchemaUnitSleeperApplyRouteSpec`). Run under `HELIO_TEST_JVM_XMX=1536m` (HEL-2215's
 *  test heap), the production rows pool, and 256 MiB of other live data, one measurement JVM at a time.
 *
 *  Method (`SchemaParseCountMeasure`'s): the reading is the highest LIVE heap a back-to-back `System.gc()` sampler saw while the request ran, minus the live
 *  heap before it (the seeded root, the reply and the other data are part of the baseline). The reading is compared with the claim: for `existing`, the
 *  estimate [[SchemaReadLimits.heldBytes]] of the stored list; for `inline`, the unit's own pool peak. */
class StoredRootHeapSpec extends PipelineApplyProposalSpecBase {

  private implicit val heapSystem: ActorSystem[Nothing] = system.toTyped

  private val evidencePath = sys.env.get("HELIO_STORED_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_STORED_HEAP_SCENARIO")
  private val label        = sys.env.getOrElse("HELIO_STORED_HEAP_LABEL", "AFTER")
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  override protected val userId = "00000000-0000-0000-0000-00000000238c"

  private val Columns   = 656710
  private val NameChars = 16L * Columns

  private lazy val sleeperReply: JsValue = JsObject((0 until Columns).map(i => f"sleeper_f$i%07d" -> JsNumber(i)).toMap)

  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(if (enabled && scenario.contains("inline")) sleeperReply else JsArray()))))

  implicit val heapRouteTimeout: RouteTestTimeout = RouteTestTimeout(20.minutes)

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private def live(): Long = { System.gc(); val r = Runtime.getRuntime; r.totalMemory - r.freeMemory }
  private def stable(): Long = { var i = 0; while (i < 3) { System.gc(); Thread.sleep(100); i += 1 }; live() }
  private def mib(b: Long): String = f"${b / 1048576.0}%.1f"

  private def peak[T](f: () => T): (T, Long) = {
    val stop = new AtomicBoolean(false)
    @volatile var max = 0L
    val sampler = new Thread(() => while (!stop.get) { val t0 = System.nanoTime; val u = live(); if (u > max) max = u; Thread.sleep(math.max(20L, 2 * (System.nanoTime - t0) / 1000000L)) }, "stored-root-peak-sampler")
    sampler.setDaemon(true); sampler.start()
    val out = try f() finally { stop.set(true); sampler.join() }
    (out, math.max(max, live())) // one last sample with the result still held: a stage's end is often its highest live set, and a sampler can miss it
  }

  "a whole proposal apply over a Sleeper-sized root" should {
    "stay inside its claim at the HEL-2215 test heap" in {
      if (!enabled) cancel("set HELIO_STORED_HEAP_EVIDENCE_PATH and HELIO_STORED_HEAP_SCENARIO")
      val rt = Runtime.getRuntime
      append(s"== $label ${scenario.get}: columns=$Columns nameChars=$NameChars maxHeap=${rt.maxMemory / 1048576} MiB cpus=${rt.availableProcessors} java=${System.getProperty("java.version")}")
      if (scenario.get.startsWith("projected-")) measureProjectedRead(rt)
      else measureApply(rt)
    }
  }

  /** Task 1.4: the streamed projected read ALONE (`projected-<columns>-<nameLength>`), its live-heap peak above the baseline against `heldBytes` of the counts the
   *  precount returned, which is the claim the read is taken under. The vector the read returns is part of the peak. */
  private def measureProjectedRead(rt: Runtime): Unit = {
    val Array(_, cols, len) = scenario.get.split("-")
    val id   = seedStoredSchemaSource("heap-projected", cols.toInt, nameLength = len.toInt)
    val repo = new DataSourceRepository(systemDb)(system.dispatcher)
    val user = AuthenticatedUser(UserId(userId))
    val scope = SchemaScope.Owned(user)
    val size = Await.result(repo.storedSchemaSizes(Set(DataSourceId(id)), scope), 5.minutes).getOrElse(DataSourceId(id), fail("seed missing"))
    val claim = SchemaReadLimits.heldBytes(size.columns, size.nameChars)
    val other = Array.fill(256)(new Array[Byte](1 << 20))
    val before = stable()
    val (read, high) = peak { () => Await.result(repo.readStoredSchemas(scope, Map(DataSourceId(id) -> size)), 10.minutes) }
    val fields = read match {
      case StoredSchemaRead.Lists(lists) => lists.get(DataSourceId(id)).map(_.size)
      case StoredSchemaRead.Grew         => None
    }
    append(s"RESULT $label ${scenario.get}: columns=${size.columns} nameChars=${size.nameChars} read=${fields.getOrElse(-1)} fields; peak above baseline ${mib(high - before)} MiB; " +
      f"claim (heldBytes of the counts) ${mib(claim)} MiB; ratio ${(high - before).toDouble / claim}%.2f; fits at 1.10: ${(high - before) * 1.10 <= claim}; other live data ${other.length} MiB")
    fields shouldBe Some(size.columns)
  }

  private def measureApply(rt: Runtime): Unit = {
    locally {
      val (body, claim) = scenario.get match {
        case "existing" =>
          val id = seedStoredSchemaSource("heap-sleeper", Columns)
          (
            s"""{"pipelineName":"heap existing","roots":[{"sourceId":"$id"}],"steps":[{"clientId":"s1","type":"rename","config":{"renames":{"sleeper_f0000001":"renamed_one"}}}],"outputs":[{"kind":"table","name":"Out","nodeStepClientId":"s1"}]}""",
            SchemaReadLimits.heldBytes(Columns, NameChars)
          )
        case "inline" =>
          (
            s"""{"pipelineName":"heap inline","roots":[{"type":"rest_api","name":"Sleeper root","config":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[{"kind":"table","name":"Out"}]}""",
            SchemaReadLimits.heldBytes(Columns, NameChars)
          )
        case other => fail(s"unknown scenario $other")
      }
      if (scenario.contains("inline")) sleeperReply // built before the baseline: the reply is the connector's, not the apply's
      val other = Array.fill(256)(new Array[Byte](1 << 20))
      val used  = new AtomicLong(0L)
      @volatile var sampling = true
      val sampler = new Thread(() => while (sampling) { used.accumulateAndGet(rt.totalMemory - rt.freeMemory, math.max(_, _)); Thread.sleep(20) }, "used-heap-sampler")
      sampler.setDaemon(true); sampler.start()
      val before = stable()
      val (outcome, high) =
        try peak { () => apply(body) ~> routes ~> check { s"status ${status.intValue}: ${responseAs[String].take(160)}" } }
        catch { case _: OutOfMemoryError => ("OutOfMemoryError", Long.MaxValue) }
      sampling = false
      val busy = outcome.contains(SourceReadLimits.SourceRowsBusyMessage) || outcome.contains(SchemaReadLimits.TooWideMessage)
      append(s"RESULT $label ${scenario.get}: $outcome; refusedByPool=$busy; peak above baseline ${if (high == Long.MaxValue) "n/a" else mib(high - before)} MiB; " +
        s"claim (heldBytes of the list) ${mib(claim)} MiB; ratio ${if (high == Long.MaxValue) "n/a" else f"${(high - before).toDouble / claim}%.2f"}; " +
        s"highest used heap seen ${used.get / 1048576} MiB of ${rt.maxMemory / 1048576} (other live data ${other.length} MiB)")
      busy shouldBe false
    }
  }
}
