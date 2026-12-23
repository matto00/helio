package com.helio.api.routes.googlesheets

import com.helio.testsupport.{FeatureFlagTestSupport, JsonSchemaValidation}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-2216 D10, the server half of the feature-flag wire seam: the REAL `/api/auth/me` and `/api/connector-brands` bodies, for Sheets off, on
 *  for all and on for owner only, asked by a free and an owner-tier user, equal the committed files under `shared-test-fixtures/feature-flags`
 *  (the per-run `id`, `email` and `createdAt` of `/me` normalised to fixed placeholders). The web client's jest seam test reads the same
 *  files, so a drift on either side fails one of the two. */
class FeatureFlagSeamSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture {

  private val dir = Paths.get("../shared-test-fixtures/feature-flags")

  override def beforeAll(): Unit = {
    super.beforeAll()
    await(ctx.withSystemContext(sqlu"UPDATE users SET tier = 'owner' WHERE id = $userIdB::uuid"))
  }

  private def fixture(file: String): JsValue = Files.readString(dir.resolve(file)).parseJson

  /** The per-run fields of a `/me` body, replaced by the placeholders the fixtures carry. */
  private def normalised(body: String): JsValue = {
    val fields = body.parseJson.asJsObject.fields
    JsObject(fields ++ Map("id" -> JsString("00000000-0000-0000-0000-000000000000"), "email" -> JsString("user@example.test"), "createdAt" -> JsString("2026-01-01T00:00:00Z")))
  }

  private def me(routes: Route, session: String): JsValue =
    Get("/api/auth/me").addHeader(sessionCookie(session)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      normalised(responseAs[String])
    }

  private def brands(routes: Route, session: String): JsValue =
    Get("/api/connector-brands").addHeader(sessionCookie(session)).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson
    }

  // The route trees need the database the fixture starts in `beforeAll`, so each is a lazy val read only inside a test body.
  private lazy val offRoutes: Route       = buildRoutes(flags = FeatureFlagTestSupport.sheetsOff)
  private lazy val allRoutes: Route       = buildRoutes(flags = FeatureFlagTestSupport.sheetsOn)
  private lazy val ownerOnlyRoutes: Route = buildRoutes(flags = FeatureFlagTestSupport.sheetsOwnerOnly)

  private val cases: Seq[(String, () => Route, String, String)] = Seq(
    ("off", () => offRoutes, "me-off-free.json", "me-off-owner.json"),
    ("on for all", () => allRoutes, "me-all-free.json", "me-all-owner.json"),
    ("on for owner only", () => ownerOnlyRoutes, "me-ownerOnly-free.json", "me-ownerOnly-owner.json")
  )

  "the /me wire" should {
    cases.foreach { case (label, routes, freeFile, ownerFile) =>
      s"match the committed fixtures for Sheets $label" in {
        withClue(s"$freeFile: ")(me(routes(), sessionA) shouldBe fixture(freeFile))
        withClue(s"$ownerFile: ")(me(routes(), sessionB) shouldBe fixture(ownerFile))
      }
    }

    "carry a features object that validates against schemas/auth/user-features.schema.json" in {
      val schema = JsonSchemaValidation.compile("auth/user-features.schema.json")
      cases.foreach { case (_, routes, _, _) =>
        val features = me(routes(), sessionB).asJsObject.fields("features")
        JsonSchemaValidation.validationErrors(schema, features.compactPrint) shouldBe empty
      }
      JsonSchemaValidation.validationErrors(schema, """{"googleSheets":"yes"}""") should not be empty
    }
  }

  "the /connector-brands wire" should {
    "match the committed brand fixtures: the all-off list when Sheets is off for the caller, the full list when on" in {
      val off = fixture("brands-off.json")
      val on  = Files.readString(Paths.get("../shared-test-fixtures/connector-brands/brands.json")).parseJson
      brands(offRoutes, sessionA) shouldBe off
      brands(offRoutes, sessionB) shouldBe off
      brands(allRoutes, sessionA) shouldBe on
      brands(allRoutes, sessionB) shouldBe on
      brands(ownerOnlyRoutes, sessionA) shouldBe off
      brands(ownerOnlyRoutes, sessionB) shouldBe on
    }
  }

  "the FEATURE_OFF refusal body" should {
    "validate against schemas/auth/auth-error-response.schema.json and match the committed fixture" in {
      val schema = JsonSchemaValidation.compile("auth/auth-error-response.schema.json")
      val body   = Files.readString(dir.resolve("sheets-feature-off.json"))
      JsonSchemaValidation.validationErrors(schema, body) shouldBe empty
      Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> offRoutes ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[String].parseJson shouldBe body.parseJson
      }
    }
  }
}
