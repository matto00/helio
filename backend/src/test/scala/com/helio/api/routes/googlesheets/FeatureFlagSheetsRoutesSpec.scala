package com.helio.api.routes.googlesheets

import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.model.UserId
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.services.auth.ApiTokenService
import com.helio.services.googlesheets.GoogleSheetsScopes
import com.helio.testsupport.FeatureFlagTestSupport
import org.apache.pekko.http.scaladsl.model.headers.Location
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-2216 D3/D4/D8/D10: the Sheets surface through the real `ApiRoutes`, with Sheets off, on for all and on for the owner tier only, each
 *  asked by a free user (A) and an owner-tier user (B). The grant is never connected here, so disconnect is the always-allowed route. */
class FeatureFlagSheetsRoutesSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture {

  private lazy val offRoutes: Route       = buildRoutes(flags = FeatureFlagTestSupport.sheetsOff)
  private lazy val allRoutes: Route       = buildRoutes(flags = FeatureFlagTestSupport.sheetsOn)
  private lazy val ownerOnlyRoutes: Route = buildRoutes(flags = FeatureFlagTestSupport.sheetsOwnerOnly)

  override def beforeAll(): Unit = {
    super.beforeAll()
    await(ctx.withSystemContext(sqlu"UPDATE users SET tier = 'owner' WHERE id = $userIdB::uuid"))
  }

  private val SheetsConnectorBody =
    """{"name":"Sheets","kind":"rest_api","baseUrl":"https://sheets.googleapis.com/v4","credential":"","config":{"authType":"oauth2","oauthProvider":"google_sheets","brand":"google_sheets"}}"""

  private def authed(req: HttpRequest, session: String): HttpRequest = req.addHeader(sessionCookie(session)).addHeader(csrfHeader)

  private def featuresOf(routes: Route, session: String): Map[String, Boolean] =
    authed(Get("/api/auth/me"), session) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("features").asJsObject.fields.map { case (k, v) => k -> v.convertTo[Boolean](DefaultJsonProtocol.BooleanJsonFormat) }
    }

  private def allFlags(on: Boolean): Map[String, Boolean] =
    Vector("googleSheets", "gcsSource", "bigquerySource", "s3Source", "webhookSource", "twitchSource", "snowflakeSource").map(_ -> on).toMap

  private def brandIds(routes: Route, session: String): Vector[String] =
    authed(Get("/api/connector-brands"), session) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asInstanceOf[JsArray].elements.map(_.asJsObject.fields("id").asInstanceOf[JsString].value)
    }

  private def expectFeatureOff(req: HttpRequest, routes: Route, session: String): Unit =
    authed(req, session) ~> routes ~> check {
      status shouldBe StatusCodes.Forbidden
      val body = responseAs[String].parseJson.asJsObject
      body.fields("code") shouldBe JsString("FEATURE_OFF")
      body.fields("message") shouldBe JsString("Google Sheets is not available for your account")
    }

  "GET /api/auth/me features" should {
    "carry googleSheets false for everyone when Sheets is off" in {
      featuresOf(offRoutes, sessionA) shouldBe allFlags(on = false)
      featuresOf(offRoutes, sessionB) shouldBe allFlags(on = false)
    }
    "carry googleSheets true for everyone when Sheets is on for all" in {
      featuresOf(allRoutes, sessionA) shouldBe allFlags(on = true)
      featuresOf(allRoutes, sessionB) shouldBe allFlags(on = true)
    }
    "carry googleSheets true for the owner tier only when Sheets is on for owner only" in {
      featuresOf(ownerOnlyRoutes, sessionA) shouldBe allFlags(on = false)
      featuresOf(ownerOnlyRoutes, sessionB) shouldBe allFlags(on = true)
    }
  }

  "GET /api/connector-brands" should {
    "leave the Sheets brand out when it is off for the caller, and keep every other brand" in {
      val off = brandIds(offRoutes, sessionA)
      off should not contain "google_sheets"
      off should contain allOf ("rest_api", "csv", "image")
      off should not contain "bigquery"
      brandIds(offRoutes, sessionB) shouldBe off
      brandIds(ownerOnlyRoutes, sessionA) shouldBe off
    }
    "offer the Sheets brand, last, when it is on for the caller" in {
      brandIds(allRoutes, sessionA).last shouldBe "google_sheets"
      brandIds(ownerOnlyRoutes, sessionB).last shouldBe "google_sheets"
      brandIds(allRoutes, sessionA) shouldBe brandIds(ownerOnlyRoutes, sessionB)
    }
  }

  "the grant routes" should {
    "refuse start with 403 FEATURE_OFF when off for the caller, before anything is stored" in {
      cleanDb()
      expectFeatureOff(Post("/api/google-sheets/oauth/start"), offRoutes, sessionA)
      expectFeatureOff(Post("/api/google-sheets/oauth/start"), offRoutes, sessionB)
      expectFeatureOff(Post("/api/google-sheets/oauth/start"), ownerOnlyRoutes, sessionA)
      statesCount() shouldBe 0
    }

    // HEL-2293 D6: while off the status says only whether the caller's OWN account is connected, so the app can offer Disconnect.
    "answer the status while off with the yes or no and nothing else, for the caller's own grant only" in {
      cleanDb()
      await(grantRepo.storeGrant(
        UserId(userIdA), StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1,
        clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly
      ))
      def statusBody(req: HttpRequest, routes: Route): JsObject = req ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject
      }
      Seq(offRoutes, ownerOnlyRoutes).foreach { routes =>
        statusBody(authed(Get("/api/google-sheets/oauth"), sessionA), routes) shouldBe JsObject("connected" -> JsBoolean(true))
      }
      statusBody(authed(Get("/api/google-sheets/oauth"), sessionB), offRoutes) shouldBe JsObject("connected" -> JsBoolean(false))

      val raw = ApiTokenService.generateRawToken()
      val sha = TokenHashing.sha256Hex(raw)
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO api_tokens (id, user_id, token_hash, name, expires_at)
               VALUES (gen_random_uuid(), $userIdA::uuid, $sha, 'status-pat', now() + interval '30 days')"""
      ))
      statusBody(Get("/api/google-sheets/oauth").addHeader(bearer(raw)), offRoutes) shouldBe JsObject("connected" -> JsBoolean(true))
      Get("/api/google-sheets/oauth") ~> offRoutes ~> check { status shouldBe StatusCodes.Unauthorized }
      stub.exchangeCalls.size shouldBe 0
      stub.refreshCalls.size shouldBe 0
    }

    "run the flag check before the session-only check: a personal access token gets FEATURE_OFF when off, SESSION_REQUIRED when on" in {
      cleanDb()
      val raw = ApiTokenService.generateRawToken()
      val sha = TokenHashing.sha256Hex(raw)
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO api_tokens (id, user_id, token_hash, name, expires_at)
               VALUES (gen_random_uuid(), $userIdA::uuid, $sha, 'pat', now() + interval '30 days')"""
      ))
      Post("/api/google-sheets/oauth/start").addHeader(bearer(raw)) ~> offRoutes ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[String].parseJson.asJsObject.fields("code") shouldBe JsString("FEATURE_OFF")
      }
      Post("/api/google-sheets/oauth/start").addHeader(bearer(raw)) ~> allRoutes ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[String].parseJson.asJsObject.fields("code") shouldBe JsString("SESSION_REQUIRED")
      }
    }

    "start and answer status for the tiers the flag is on for" in {
      cleanDb()
      Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(sessionB)).addHeader(csrfHeader) ~> ownerOnlyRoutes ~> check {
        status shouldBe StatusCodes.OK
      }
      Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> allRoutes ~> check {
        status shouldBe StatusCodes.OK
      }
      authed(Get("/api/google-sheets/oauth"), sessionB) ~> ownerOnlyRoutes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("connected") shouldBe JsBoolean(false)
      }
    }

    "redirect a signed-in callback to unavailable when off, without touching any state; signed-out keeps signed_out" in {
      cleanDb()
      authed(Get(callbackPath("some-state")), sessionA) ~> offRoutes ~> check {
        status shouldBe StatusCodes.Found
        header[Location].get.uri.toString shouldBe "https://app.helio.test/home?googleSheets=unavailable"
      }
      Get(callbackPath("some-state")) ~> offRoutes ~> check {
        status shouldBe StatusCodes.Found
        header[Location].get.uri.toString shouldBe "https://app.helio.test/home?googleSheets=signed_out"
      }
      stub.exchangeCalls.size shouldBe 0
      statesCount() shouldBe 0
    }

    "answer the callback 503 GOOGLE_SHEETS_UNAVAILABLE when there is no app origin, flag or not" in {
      List(FeatureFlagTestSupport.sheetsOff, FeatureFlagTestSupport.sheetsOn).foreach { flags =>
        authed(Get(callbackPath("s")), sessionA) ~> buildRoutes(origin = None, flags = flags) ~> check {
          status shouldBe StatusCodes.ServiceUnavailable
          responseAs[String].parseJson.asJsObject.fields("code") shouldBe JsString("GOOGLE_SHEETS_UNAVAILABLE")
        }
      }
    }

    "keep DELETE answering 204 whatever the flag says" in {
      List[FeatureFlagResolver](FeatureFlagTestSupport.sheetsOff, FeatureFlagTestSupport.sheetsOn, FeatureFlagTestSupport.sheetsOwnerOnly).foreach { flags =>
        val r = buildRoutes(flags = flags)
        authed(Delete("/api/google-sheets/oauth"), sessionA) ~> r ~> check { status shouldBe StatusCodes.NoContent }
        authed(Delete("/api/google-sheets/oauth"), sessionB) ~> r ~> check { status shouldBe StatusCodes.NoContent }
      }
    }
  }

  "the Sheets connector and source routes" should {
    "refuse a Sheets connector create with 403 FEATURE_OFF when off for the caller, and store nothing" in {
      expectFeatureOff(Post("/api/connectors", json(SheetsConnectorBody)), offRoutes, sessionA)
      expectFeatureOff(Post("/api/connectors", json(SheetsConnectorBody)), offRoutes, sessionB)
      expectFeatureOff(Post("/api/connectors", json(SheetsConnectorBody)), ownerOnlyRoutes, sessionA)
      count(sql"SELECT COUNT(*) FROM connectors".as[Int].head) shouldBe 0
    }

    "create it for the tier the flag is on for, then refuse a source create on it for an owner whose flag is off" in {
      val connectorId = Post("/api/connectors", json(SheetsConnectorBody)).addHeader(sessionCookie(sessionB)).addHeader(csrfHeader) ~> ownerOnlyRoutes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("id").asInstanceOf[JsString].value
      }
      val source = s"""{"name":"S","type":"rest_api","config":{"connectorId":"$connectorId","parameters":{"spreadsheetId":"1AbC","tab":"T","range":"A1:B3"}}}"""
      val before = count(sql"SELECT COUNT(*) FROM data_sources".as[Int].head)
      expectFeatureOff(Post("/api/sources", json(source)), offRoutes, sessionB)
      count(sql"SELECT COUNT(*) FROM data_sources".as[Int].head) shouldBe before
      Post("/api/sources", json(source)).addHeader(sessionCookie(sessionB)).addHeader(csrfHeader) ~> ownerOnlyRoutes ~> check {
        status should not be StatusCodes.Forbidden
        responseAs[String] // drain the body: a source create's response is chunked and its schema unit stays open on the shared rows pool until the last chunk is read (80 s otherwise)
      }
    }

    "answer the refusal body the seam fixture pins" in {
      val fixture = Files.readString(Paths.get("../shared-test-fixtures/feature-flags/sheets-feature-off.json")).parseJson
      authed(Post("/api/google-sheets/oauth/start"), sessionA) ~> offRoutes ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[String].parseJson shouldBe fixture
      }
    }
  }
}
