package com.helio.api.routes.sources

import com.helio.api.routes.googlesheets.GoogleSheetsGrantFixture
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.FeatureFlagTestSupport
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID

/** HEL-2252: the BigQuery routes through the real `ApiRoutes` tree and its own production wiring of the driver. The stored source names a
 *  credential that does not exist, so a read that gets past the flag ends at "the key is missing" (502) and can never call Google. */
class BigQueryFlagRoutesSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture {

  private lazy val offRoutes: Route = buildRoutes(flags = FeatureFlagTestSupport.bigQueryOff)
  private lazy val onRoutes: Route  = buildRoutes(flags = FeatureFlagTestSupport.bigQueryOn)

  private def authed(req: HttpRequest): HttpRequest = req.addHeader(sessionCookie(sessionA)).addHeader(csrfHeader)

  private def storedSource(name: String): String = {
    val id  = DataSourceId(UUID.randomUUID().toString)
    val now = Instant.now()
    val repo = new DataSourceRepository(ctx)(typedSystem.executionContext)
    await(repo.insert(
      BigQuerySource(id, name, UserId(userIdA), now, now,
        BigQuerySourceConfig("my-project", None, None, Some("SELECT 1"), None, None, ConnectorCredentialId(UUID.randomUUID().toString), "sa@my-project.iam.gserviceaccount.com")),
      AuthenticatedUser(UserId(userIdA))
    ))
    id.value
  }

  private def reads(id: String): Seq[(String, () => HttpRequest)] = Seq(
    "preview" -> (() => Get(s"/api/sources/$id/preview")),
    "refresh" -> (() => Post(s"/api/sources/$id/refresh")),
    // HEL-2288: a billed source's sample is read only on request.
    "sample"  -> (() => Get(s"/api/data-sources/$id/sample?load=true"))
  )

  private def answerOf(req: HttpRequest, routes: Route): (Int, String) =
    authed(req) ~> routes ~> check {
      (status.intValue, responseAs[String])
    }

  "a stored BigQuery source with the flag off for its owner" should {
    "answer 422 with the turned-off message to preview, refresh and sample" in {
      val id = storedSource("off-reads")
      for ((name, req) <- reads(id)) {
        val (code, body) = answerOf(req(), offRoutes)
        withClue(s"$name: $body: ") {
          code shouldBe StatusCodes.UnprocessableEntity.intValue
          body should include(FeatureFlags.BigQuerySourceOffMessage)
        }
      }
    }

    // The control of the case above: with the flag on the same requests get as far as the stored key.
    "get as far as the stored key while the flag is on (control)" in {
      val id = storedSource("on-reads")
      for ((name, req) <- reads(id)) {
        val (code, body) = answerOf(req(), onRoutes)
        withClue(s"$name: $body: ") {
          code shouldBe StatusCodes.BadGateway.intValue
          body should include("key is missing")
        }
      }
    }

    // A guard: nothing here ever asked the flag, so it passes on the ungated code too.
    "still be listed, renamed and deleted (guard)" in {
      val id = storedSource("kept-source")
      authed(Get("/api/data-sources")) ~> offRoutes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] should include("kept-source")
      }
      authed(Patch(s"/api/data-sources/$id", json("""{"name":"renamed-source"}"""))) ~> offRoutes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] should include("renamed-source")
      }
      authed(Delete(s"/api/data-sources/$id")) ~> offRoutes ~> check { status.isSuccess shouldBe true }
      count(sql"SELECT COUNT(*) FROM data_sources WHERE id = $id".as[Int].head) shouldBe 0
    }
  }

  "the BigQuery create, infer and test routes with the flag off" should {
    "answer 403 FEATURE_OFF, even with an unparseable key, and store nothing" in {
      val config = """{"projectId":"my-project","query":"SELECT 1","serviceAccountKey":"NOT-A-KEY"}"""
      val before = count(sql"SELECT COUNT(*) FROM data_sources".as[Int].head)
      val calls = Seq(
        Post("/api/sources", json(s"""{"name":"bq","type":"bigquery","config":$config}""")),
        Post("/api/sources/infer", json(s"""{"type":"bigquery","config":$config}""")),
        Post("/api/sources/test", json(s"""{"type":"bigquery","config":$config}"""))
      )
      for (req <- calls) authed(req) ~> offRoutes ~> check {
        val body = responseAs[String]
        withClue(s"${req.uri.path}: $body: ") {
          status shouldBe StatusCodes.Forbidden
          body.parseJson.asJsObject.fields("code") shouldBe JsString("FEATURE_OFF")
          body.parseJson.asJsObject.fields("message") shouldBe JsString("Google BigQuery is not available for your account")
        }
      }
      count(sql"SELECT COUNT(*) FROM data_sources".as[Int].head) shouldBe before
    }
  }
}
