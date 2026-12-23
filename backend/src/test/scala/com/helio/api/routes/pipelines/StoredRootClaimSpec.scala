package com.helio.api.routes.pipelines

import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import spray.json._

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.Future

/** HEL-2238 D4 (task 1.2): a create or apply that needs an existing root's stored column list claims it from the rows pool first. Red on main, where no
 *  claim is taken and the list is parsed whole: each "refused" example succeeds there, and each "granted" example finds a pool peak below the estimate.
 *
 *  Every request names a small inline REST root beside the wide existing root, which opens the request's schema unit (a unit that is open never waits for a
 *  claim, and claims from its own pool: the injected one); the pool is a 12 MiB [[RecordingRowsPool]] and a stored root of 25,000 columns of 16 characters
 *  is estimated at about 6.8 MiB, so one fits the pool, two do not, and one does not fit beside the unit's own up-front claim once the pool is limited. */
class StoredRootClaimSpec extends PipelineApplyProposalSpecBase with Eventually {

  private implicit val claimSystem: ActorSystem[Nothing] = system.toTyped

  override protected val userId = "00000000-0000-0000-0000-00000000238b"

  private val pool = new RecordingRowsPool(12L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()
  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(JsObject("claim_marker_a" -> JsString("x"), "claim_marker_b" -> JsNumber(1)))))))

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private val Columns   = 25000
  private val Estimate  = SchemaReadLimits.heldBytes(Columns, 16L * Columns)
  private val Roomy     = None
  private val Squeezed  = Some(SchemaReadLimits.SchemaClaimBytes + 2L * 1024L * 1024L) // the unit's own claim plus 2 MiB: less than one estimate

  private var wideA = ""
  private var wideB = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    wideA = seedStoredSchemaSource("claim-wide-a", Columns)
    wideB = seedStoredSchemaSource("claim-wide-b", Columns)
    SchemaParseCounters.fullParseHook = text => if (text.contains("sleeper_f")) { fullParses.incrementAndGet(); () }
    SchemaParseCounters.projectedReadHook = (_, owner) => if (owner == userId) { projectedReads.incrementAndGet(); () }
  }

  override def afterAll(): Unit = {
    SchemaParseCounters.fullParseHook = _ => ()
    SchemaParseCounters.projectedReadHook = (_, _) => ()
    super.afterAll()
  }

  // A refused request reads no stored list: neither a whole parse of one nor a projected read (the precount, which reads no entries, is not either).
  private val fullParses     = new AtomicLong(0L)
  private val projectedReads = new AtomicLong(0L)
  private def listReads: (Long, Long) = (fullParses.get, projectedReads.get)

  private def createRest(clientId: String) = s"""{"type":"rest_api","name":"Inline $clientId","clientId":"$clientId","restConfig":{"url":"$RestSuccessUrl"}}"""
  private def proposalRest(clientId: String) = s"""{"type":"rest_api","name":"Inline $clientId","clientId":"$clientId","config":{"url":"$RestSuccessUrl"}}"""
  private def existing(id: String, clientId: String) = s"""{"sourceId":"$id","clientId":"$clientId"}"""
  private val Out = """[{"kind":"table","name":"Out","rootClientId":"r0"}]"""

  private def post(path: String, body: String) = Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def createBody(name: String, existingRoots: Vector[String]) =
    s"""{"name":"$name","roots":[${(existingRoots.zipWithIndex.map { case (id, i) => existing(id, s"r$i") } :+ createRest("rin")).mkString(",")}],"outputs":$Out}"""
  private def proposalBody(name: String, existingRoots: Vector[String]) =
    s"""{"pipelineName":"$name","roots":[${(existingRoots.zipWithIndex.map { case (id, i) => existing(id, s"r$i") } :+ proposalRest("rin")).mkString(",")}],"steps":[],"outputs":$Out}"""
  private def patchBody(name: String, existingRoots: Vector[String]) =
    s"""{"edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[${(existingRoots.zipWithIndex.map { case (id, i) => existing(id, s"r$i") } :+ createRest("rin")).mkString(",")}],"steps":[],"outputs":$Out}}]}"""

  private def combinedBody(name: String, existingRoots: Vector[String]) =
    s"""{"pipeline":${proposalBody(name, existingRoots)},"dashboard":{"dashboardName":"$name board","panels":[]}}"""

  private final case class Case(label: String, request: (String, Vector[String]) => HttpRequest, granted: StatusCodes.Success)
  private val routesUnderTest = Seq(
    Case("POST /api/pipelines", (n, ids) => post("/api/pipelines", createBody(n, ids)), StatusCodes.Created),
    Case("POST /api/pipelines/apply-proposal", (n, ids) => apply(proposalBody(n, ids)), StatusCodes.Created),
    Case("POST /api/patch-sets/apply", (n, ids) => post("/api/patch-sets/apply", patchBody(n, ids)), StatusCodes.OK),
    // Task 2.5: the routes that read an existing root's list without writing. The assistant's propose tools call these same service entries
    // (`pipelineProposalService.validate`, `combinedProposalService.validate`, AssistantToolExecutor 315 and 339) with a unit of their own scope.
    Case("POST /api/pipelines/validate-proposal", (n, ids) => post("/api/pipelines/validate-proposal", proposalBody(n, ids)), StatusCodes.OK),
    Case("POST /api/patch-sets/preview", (n, ids) => post("/api/patch-sets/preview", patchBody(n, ids)), StatusCodes.OK),
    Case("POST /api/proposals/validate", (n, ids) => post("/api/proposals/validate", combinedBody(n, ids)), StatusCodes.OK),
    Case("POST /api/proposals/apply", (n, ids) => post("/api/proposals/apply", combinedBody(n, ids)), StatusCodes.Created)
  )

  routesUnderTest.foreach { r =>
    s"${r.label} over an existing wide root" should {
      "be refused busy on a pool without room for its estimate, leaving nothing behind and the pool restored" in {
        pool.limitTo(Squeezed)
        val pipelines = pipelineCount(); val sources = dataSourceCount(); val reads = listReads
        r.request(s"claim busy ${r.label}", Vector(wideA)) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.ServiceUnavailable)
          responseAs[String] should include(SourceReadLimits.SourceRowsBusyMessage)
        }
        eventually(pool.inUse shouldBe 0L)
        pipelineCount() shouldBe pipelines
        dataSourceCount() shouldBe sources
        listReads shouldBe reads
        pool.limitTo(Roomy)
      }

      "be granted on a pool with room: the claim reaches the pool and is given back" in {
        pool.limitTo(Roomy)
        pool.resetPeak()
        r.request(s"claim granted ${r.label}", Vector(wideA)) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe r.granted)
        }
        pool.peak should be >= Estimate
        pool.refusals shouldBe 0
        eventually(pool.inUse shouldBe 0L)
      }

      "be refused too wide when the roots' summed estimate exceeds the whole pool, before either list is read" in {
        pool.limitTo(Roomy)
        val pipelines = pipelineCount(); val sources = dataSourceCount(); val reads = listReads
        r.request(s"claim wide ${r.label}", Vector(wideA, wideB)) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.UnprocessableEntity)
          responseAs[String] should include(SchemaReadLimits.TooWideMessage)
        }
        eventually(pool.inUse shouldBe 0L)
        pipelineCount() shouldBe pipelines
        dataSourceCount() shouldBe sources
        listReads shouldBe reads
      }
    }
  }
}
