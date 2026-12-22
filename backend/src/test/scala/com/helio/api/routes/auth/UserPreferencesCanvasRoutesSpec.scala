package com.helio.api.routes.auth

import com.helio.testsupport.{JsonSchemaValidation, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** The `canvas` preference of `PATCH /api/users/me/preferences`: validation and storage, plus the wire seam. The seam's bodies
 *  live under `shared-test-fixtures/user-preferences/`; the real routes must read and write exactly those, and the web client
 *  (`preferences.contract.test.ts`) feeds the same files through its preferences service. Regenerate the response/`/me`
 *  fixtures with `HELIO_WRITE_CANVAS_FIXTURE=1 sbt "testOnly *UserPreferencesCanvasRoutesSpec"`; the request fixtures are
 *  hand-written (they are the contract). */
class UserPreferencesCanvasRoutesSpec extends TwoUserRlsApiFixture {

  private def patch(user: String, body: String) = req(HttpMethods.PATCH, "/api/users/me/preferences", user, Some(body))

  private def accent(user: String, color: String) =
    req(HttpMethods.PATCH, "/api/users/me/update", user, Some(s"""{"fields":["accentColor"],"user":{"accentColor":"$color"}}"""))

  private def stored(user: String): Option[String] =
    await(privilegedDb.run(sql"SELECT preferences FROM users WHERE id = $user::uuid".as[Option[String]].head))

  private def meBody(user: String): JsObject =
    req(HttpMethods.GET, "/api/auth/me", user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject
    }

  private def me(user: String): JsObject = meBody(user).fields("preferences").asJsObject

  private def reset(): Unit = await(privilegedDb.run(sqlu"UPDATE users SET preferences = NULL"))

  "PATCH /api/users/me/preferences canvas" should {

    "accept every canvas style, reject an unknown one, and clear it with null" in {
      reset()
      accent(userA, "#3b82f6") ~> routes ~> check { status shouldBe StatusCodes.OK }
      patch(userA, """{"density":"compact"}""") ~> routes ~> check { status shouldBe StatusCodes.OK }
      Seq("dots", "plain", "tonal", "grain").foreach { v =>
        withClue(v) {
          patch(userA, s"""{"canvas":"$v"}""") ~> routes ~> check {
            status shouldBe StatusCodes.OK
            responseAs[String].parseJson.asJsObject.fields("canvas") shouldBe JsString(v)
          }
          me(userA).fields("canvas") shouldBe JsString(v)
        }
      }
      val before = stored(userA)
      Seq("""{"canvas":"stripes"}""", """{"canvas":"wash"}""", """{"canvas":1}""", """{"canvas":"Grain"}""", """{"canvas":"tonal","density":"roomy"}""")
        .foreach { b =>
          withClue(b) { patch(userA, b) ~> routes ~> check { status shouldBe StatusCodes.BadRequest } }
        }
      stored(userA) shouldBe before
      patch(userA, """{"canvas":null}""") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields.get("canvas") shouldBe None
      }
      patch(userA, """{"canvas":null}""") ~> routes ~> check { status shouldBe StatusCodes.OK } // idempotent
      val prefs = me(userA)
      prefs.fields.get("canvas") shouldBe None
      prefs.fields("density") shouldBe JsString("compact")
      prefs.fields("accentColor") shouldBe JsString("#3b82f6")
      stored(userA).get should not include "canvas"
    }

    "drop an invalid stored canvas value on /me" in {
      reset()
      await(privilegedDb.run(
        sqlu"""UPDATE users SET preferences = '{"canvas":"stripes","density":"compact"}' WHERE id = $userA::uuid"""
      ))
      val prefs = me(userA)
      prefs.fields.get("canvas") shouldBe None
      prefs.fields("density") shouldBe JsString("compact")
    }
  }

  private val dir = Paths.get("../shared-test-fixtures/user-preferences")

  private def read(name: String): String = Files.readString(dir.resolve(name))

  /** The fixture the real route's body must equal; with the write flag set the produced body is written first. */
  private def fixture(name: String, produced: JsValue): JsValue = {
    if (sys.env.contains("HELIO_WRITE_CANVAS_FIXTURE")) { Files.createDirectories(dir); Files.writeString(dir.resolve(name), produced.prettyPrint + "\n") }
    read(name).parseJson
  }

  /** The `/api/auth/me` user body with the generated identity and instants replaced by stable placeholders. */
  private def normaliseMe(body: JsObject, user: String): JsValue = {
    val instant = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z".r
    def str(s: String): String = instant.replaceAllIn(s.replace(user, "{{USER_ID}}"), "2026-01-01T00:00:00Z")
    def walk(v: JsValue): JsValue = v match {
      case JsString(s) => JsString(str(s))
      case JsObject(f) => JsObject(f.map { case (k, x) => k -> walk(x) })
      case JsArray(e)  => JsArray(e.map(walk))
      case other       => other
    }
    // HEL-1715: `emailVerification` depends on the process's email configuration; this fixture is about `preferences.canvas`.
    // HEL-2216: likewise `features` (every user payload carries it; its own seam is shared-test-fixtures/feature-flags). Set-up only: the
    // committed fixture and the canvas assertions are unchanged.
    walk(JsObject(body.fields - "emailVerification" - "features"))
  }

  "the canvas preference wire (server half)" should {

    "carry preferences.canvas on /api/auth/me exactly as the committed fixture, and validate against the schemas" in {
      reset()
      accent(userA, "#3b82f6") ~> routes ~> check { status shouldBe StatusCodes.OK }
      patch(userA, read("canvas-set-request.json")) ~> routes ~> check { status shouldBe StatusCodes.OK }
      val body = meBody(userA)
      val prefsSchema = JsonSchemaValidation.compile("auth/user-preferences.schema.json")
      JsonSchemaValidation.validationErrors(prefsSchema, body.fields("preferences").compactPrint) shouldBe empty
      val fx = fixture("me-canvas-set.json", normaliseMe(body, userA))
      withClue("fixture me-canvas-set.json differs from what /api/auth/me writes: ")(fx shouldBe normaliseMe(body, userA))
      fx.asJsObject.fields("preferences").asJsObject.fields("canvas") shouldBe JsString("grain")
    }

    "answer the committed set request with exactly the committed response" in {
      reset()
      val reqSchema  = JsonSchemaValidation.compile("auth/update-user-preferences-request.schema.json")
      val prefsSchema = JsonSchemaValidation.compile("auth/user-preferences.schema.json")
      JsonSchemaValidation.validationErrors(reqSchema, read("canvas-set-request.json")) shouldBe empty
      patch(userA, read("canvas-set-request.json")) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val produced = responseAs[String].parseJson
        JsonSchemaValidation.validationErrors(prefsSchema, produced.compactPrint) shouldBe empty
        fixture("canvas-set-response.json", produced) shouldBe produced
      }
    }

    "answer the committed clear (null) request with exactly the committed response, which has no canvas" in {
      reset()
      patch(userA, read("canvas-set-request.json")) ~> routes ~> check { status shouldBe StatusCodes.OK }
      val reqSchema = JsonSchemaValidation.compile("auth/update-user-preferences-request.schema.json")
      JsonSchemaValidation.validationErrors(reqSchema, read("canvas-clear-request.json")) shouldBe empty
      patch(userA, read("canvas-clear-request.json")) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val produced = responseAs[String].parseJson
        fixture("canvas-clear-response.json", produced) shouldBe produced
        produced.asJsObject.fields.get("canvas") shouldBe None
      }
    }

    "refuse the committed unknown-value request with exactly the committed 400 body and write nothing" in {
      reset()
      patch(userA, read("canvas-set-request.json")) ~> routes ~> check { status shouldBe StatusCodes.OK }
      val before = stored(userA)
      val reqSchema = JsonSchemaValidation.compile("auth/update-user-preferences-request.schema.json")
      JsonSchemaValidation.validationErrors(reqSchema, read("canvas-unknown-request.json")) should not be empty
      patch(userA, read("canvas-unknown-request.json")) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val produced = responseAs[String].parseJson
        fixture("canvas-unknown-response.json", produced) shouldBe produced
      }
      stored(userA) shouldBe before
    }
  }
}
