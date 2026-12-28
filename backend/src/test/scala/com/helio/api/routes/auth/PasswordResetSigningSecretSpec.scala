package com.helio.api.routes.auth

import com.helio.api._
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HEL-2271 task 2.5: a password reset deletes the signing secret of every webhook source of the account, in the reset's own transaction. */
class PasswordResetSigningSecretSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  override protected def featureFlagsFor: FeatureFlagResolver =
    FeatureFlagResolver.build(FeatureFlags.all, Some("webhookSource=free,beta,owner"), log = FeatureFlagLog.Silent)

  private val Body = """[{"a":1}]"""

  private def createSigned(session: String): (String, String) = {
    var id = ""
    Post("/api/sources", json("""{"name":"hook","type":"webhook","config":{"service":"github"}}""")) ~> authed(session) ~> check {
      status.intValue shouldBe 201
      id = responseAs[String].parseJson.asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
    }
    var secret = ""
    Post(s"/api/data-sources/$id/signing-secret") ~> authed(session) ~> check {
      status.intValue shouldBe 201
      secret = responseAs[String].parseJson.asJsObject.fields("secret").convertTo[String]
    }
    id -> secret
  }

  private def deliver(id: String, secret: String): Int = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"))
    val signature = "sha256=" + mac.doFinal(Body.getBytes(UTF_8)).map(b => f"${b & 0xff}%02x").mkString
    var s = 0
    Post(s"/api/ingest/webhook/$id", json(Body)) ~> addHeader(RawHeader("X-Hub-Signature-256", signature)) ~> apiRoutes ~> check { s = status.intValue }
    s
  }

  private def count(q: DBIO[Int]): Int = await(db.run(q))

  private def secretRows(id: String): Int =
    count(sql"SELECT count(*) FROM connector_credentials WHERE name = ${"webhook:" + id}".as[Int].head)

  "A reset" should {
    "delete the signing secrets of the account, keep the rows, leave other accounts' secrets, and say so" in {
      resetCleanDb()
      val session = verifiedAccount("s-own@example.test")
      requestReset("s-own@example.test").status shouldBe 202
      settle()
      val raw           = sender.lastResetToken.get
      val (mine, secret) = createSigned(session)
      val other         = verifiedAccount("s-other@example.test")
      val (theirs, theirSecret) = createSigned(other)
      seedResetToken("s-own@example.test", raw)
      deliver(mine, secret) shouldBe 200
      deliver(theirs, theirSecret) shouldBe 200
      val userId = userIdOf("s-own@example.test")

      confirmReset(raw, "a-brand-new-pass-9").status shouldBe 200
      settle()

      deliver(mine, secret) shouldBe 401
      secretRows(mine) shouldBe 0
      count(sql"SELECT count(*) FROM webhook_signing_secrets WHERE data_source_id = $mine".as[Int].head) shouldBe 0
      count(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $mine".as[Int].head) shouldBe 1
      deliver(theirs, theirSecret) shouldBe 200
      awaitAuditCount(sql"SELECT count(*) FROM audit_events WHERE action = 'auth.password_reset' AND resource_id = $userId".as[Int].head, atLeast = 1) shouldBe 1
      val meta = await(db.run(sql"SELECT metadata::text FROM audit_events WHERE action = 'auth.password_reset' AND resource_id = $userId".as[String].head))
      meta.parseJson.asJsObject.fields("webhookSigningSecretsRevoked") shouldBe JsNumber(1)
      val notice = sender.sent.filter(_.subject == "Your Helio password was changed")
      notice should have size 1
      notice.head.text should include("signing secret")
    }
  }
}
