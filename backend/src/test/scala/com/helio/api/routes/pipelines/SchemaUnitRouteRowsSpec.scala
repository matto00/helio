package com.helio.api.routes.pipelines

import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.engine.SchemaReadLimits
import com.helio.domain.model.UserId
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import spray.json._

import java.util.UUID
import scala.concurrent.duration._

/** HEL-2215 task 3.5 (design D3a table, rows 1-5 and 7-10): each route opens ITS OWN unit over the pool injected into `ApiRoutes` (`schemaUnits`), not a
 *  fallback unit over the shared production pool. The injected pool records its peak: a route that charged anything else leaves `peak` at 0, so every
 *  row asserts the peak reached at least the unit's up-front claim, and that the pool is whole again once the response is written. */
class SchemaUnitRouteRowsSpec extends PipelineApplyProposalSpecBase with Eventually {

  private val pool = new RecordingRowsPool()

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(30.seconds)

  private def authed(req: HttpRequest): HttpRequest = req.addHeader(sessionCookie).addHeader(csrfHeader)

  private def chargedOwnPool(row: String)(send: => Unit): Unit = {
    pool.resetPeak()
    send
    withClue(s"$row: the injected pool was never charged, so another unit (the production fallback) served the route: ") {
      pool.peak should be >= SchemaReadLimits.SchemaClaimBytes
    }
    eventually(pool.inUse shouldBe 0L)
  }

  private def createRestSource(name: String): String = {
    var id = ""
    val connectorId = await(
      connectorRepo.create(ownerId = UserId(userId), name = s"rows-conn-${UUID.randomUUID()}", kind = "rest_api", baseUrl = RestSuccessUrl,
        config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred")
    ).id.value
    Post("/api/sources", json(s"""{"name":"$name","type":"rest_api","config":{"connectorId":"$connectorId"}}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      id = responseAs[String].parseJson.asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
    }
    id
  }

  private val restRoot = s"""{"type":"rest_api","name":"Inline","restConfig":{"url":"$RestSuccessUrl"}}"""
  private val restProposal =
    s"""{"pipelineName":"Rows","roots":[{"type":"rest_api","name":"Inline Rows","config":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[{"kind":"table","name":"O"}]}"""

  "each route that infers a REST schema" should {

    "row 1, POST /api/sources/infer, charge its own unit" in chargedOwnPool("row 1") {
      Post("/api/sources/infer", json(s"""{"url":"$RestSuccessUrl","method":"GET"}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      }
    }

    "row 3, POST /api/sources, charge its own unit" in chargedOwnPool("row 3") {
      createRestSource("rows-create"); ()
    }

    "row 2, POST /api/sources/:id/refresh, charge its own unit" in {
      val id = createRestSource("rows-refresh")
      chargedOwnPool("row 2") {
        authed(Post(s"/api/sources/$id/refresh")) ~> routes ~> check { withClue(responseAs[String])(status shouldBe StatusCodes.OK) }
      }
    }

    "row 4, the config edit, charge its own unit" in {
      val id = createRestSource("rows-edit")
      chargedOwnPool("row 4") {
        authed(HttpRequest(HttpMethods.PATCH, s"/api/data-sources/$id", entity = json("""{"config":{"endpoint":"/ok2"}}"""))) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.OK)
        }
      }
    }

    "row 5, POST /api/pipelines/apply-proposal, charge its own unit" in chargedOwnPool("row 5") {
      apply(restProposal) ~> routes ~> check { withClue(responseAs[String])(status shouldBe StatusCodes.Created) }
    }

    "row 7, POST /api/pipelines/analyze-proposal, charge its own unit" in chargedOwnPool("row 7") {
      Post("/api/pipelines/analyze-proposal", json(restProposal)).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      }
    }

    "row 8, POST /api/pipelines with an inline REST root, charge its own unit" in chargedOwnPool("row 8") {
      Post("/api/pipelines", json(s"""{"name":"Rows 8","roots":[$restRoot]}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      }
    }

    "row 9, POST /api/pipelines/:id/roots with an inline REST root, charge its own unit" in {
      var pid = ""
      Post("/api/pipelines", json(s"""{"name":"Rows 9","roots":[{"sourceId":"$existingSourceId"}]}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        pid = responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
      }
      chargedOwnPool("row 9") {
        Post(s"/api/pipelines/$pid/roots", json(restRoot)).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      }
    }

    "row 12, patch-set preview and apply of a pipeline create with an inline REST root, charge their own unit" in {
      def edits(name: String) =
        s"""{"edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[$restRoot],"steps":[],"outputs":[]}}]}"""
      chargedOwnPool("row 12 preview") {
        Post("/api/patch-sets/preview", json(edits("Rows 12 preview"))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.OK)
        }
      }
      chargedOwnPool("row 12 apply") {
        Post("/api/patch-sets/apply", json(edits("Rows 12 apply"))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.OK)
        }
      }
    }

    "row 10, POST /api/pipelines/validate-proposal, charge its own unit" in chargedOwnPool("row 10") {
      Post("/api/pipelines/validate-proposal", json(restProposal)).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      }
    }
  }
}
