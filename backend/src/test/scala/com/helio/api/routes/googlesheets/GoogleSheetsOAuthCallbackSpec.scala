package com.helio.api.routes.googlesheets

import com.helio.domain.model.{ConnectorCredentialId, UserId}
import com.helio.services.auth.OAuthStateStore
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleTokenException, GoogleTokenGrant}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Future

/** HEL-492 task 5.2: the callback's outcomes and the guarantee that Google is not called on a bad state. */
class GoogleSheetsOAuthCallbackSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override def beforeEach(): Unit = cleanDb()

  private def callback(state: String, session: String = sessionA, route: Route = routes, code: String = "auth-code-1"): String =
    Get(callbackPath(state, code)).addHeader(sessionCookie(session)) ~> route ~> check {
      status shouldBe StatusCodes.Found
      header("Cache-Control").map(_.value()) shouldBe Some("no-store")
      header("Referrer-Policy").map(_.value()) shouldBe Some("no-referrer")
      header("Location").get.value()
    }

  private def landing(code: String) = s"https://app.helio.test/home?googleSheets=$code"

  "GET /api/google-sheets/oauth/callback" should {

    "store both tokens encrypted for the user and redirect with connected" in {
      val q = startFlow()
      callback(q("state")) shouldBe landing("connected")

      stub.exchangeCalls.size shouldBe 1
      val (code, verifier) = stub.exchangeCalls.peek()
      code shouldBe "auth-code-1"
      OAuthStateStore.s256Challenge(verifier) shouldBe q("code_challenge")

      sheetsCredentialNames(userIdA) shouldBe Seq("google-sheets:access", "google-sheets:refresh")
      grantsCount() shouldBe 1
      val grant = await(grantRepo.find(UserId(userIdA))).get
      grant.scopes shouldBe GoogleSheetsScopes.Readonly
      await(credentialRepo.decryptForUse(grant.refreshCredentialId, UserId(userIdA))) shouldBe Some(StubGoogleTokenClient.RefreshToken1)
      await(credentialRepo.decryptForUse(grant.accessCredentialId.get, UserId(userIdA))) shouldBe Some(StubGoogleTokenClient.AccessToken1)

      // At rest the ciphertext holds neither token.
      for (token <- Seq(StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1)) {
        count(sql"SELECT count(*) FROM connector_credentials WHERE position(convert_to($token, 'UTF8') in ciphertext) > 0".as[Int].head) shouldBe 0
      }
    }

    "refuse another user's state without calling Google or consuming it" in {
      val q = startFlow(sessionB)
      callback(q("state"), session = sessionA) shouldBe landing("invalid_state")
      stub.exchangeCalls.size shouldBe 0
      credentialsCount() shouldBe 0
      statesCount() shouldBe 1
      // The rightful owner can still finish.
      callback(q("state"), session = sessionB) shouldBe landing("connected")
    }

    "refuse a replayed state" in {
      val q = startFlow()
      callback(q("state")) shouldBe landing("connected")
      callback(q("state")) shouldBe landing("invalid_state")
      stub.exchangeCalls.size shouldBe 1
    }

    "refuse an expired state without calling Google" in {
      val q = startFlow()
      await(ctx.withSystemContext(sqlu"UPDATE google_sheets_grant_states SET expires_at = now() - interval '1 second'"))
      callback(q("state")) shouldBe landing("invalid_state")
      stub.exchangeCalls.size shouldBe 0
    }

    "refuse an unknown or missing state" in {
      callback("0123456789abcdef0123456789abcdef") shouldBe landing("invalid_state")
      Get("/api/google-sheets/oauth/callback?code=c").addHeader(sessionCookie(sessionA)) ~> routes ~> check {
        header("Location").get.value() shouldBe landing("invalid_state")
      }
      stub.exchangeCalls.size shouldBe 0
    }

    "redirect access_denied when the user declines, without calling Google, and spend the state" in {
      val q = startFlow()
      Get(s"/api/google-sheets/oauth/callback?error=access_denied&state=${q("state")}").addHeader(sessionCookie(sessionA)) ~> routes ~> check {
        header("Location").get.value() shouldBe landing("access_denied")
      }
      stub.exchangeCalls.size shouldBe 0
      statesCount() shouldBe 0
    }

    "redirect scope_not_granted and store nothing when the read-only scope is missing" in {
      val q = startFlow()
      stub.onExchange = (_, _) => Future.successful(GoogleTokenGrant("a", Some("r"), 3600L, "openid email"))
      callback(q("state")) shouldBe landing("scope_not_granted")
      credentialsCount() shouldBe 0
      grantsCount() shouldBe 0
    }

    "redirect scope_not_granted when a scope outside the allowed set came with it" in {
      val q = startFlow()
      stub.onExchange = (_, _) =>
        Future.successful(GoogleTokenGrant("a", Some("r"), 3600L, s"${GoogleSheetsScopes.Readonly} https://www.googleapis.com/auth/drive"))
      callback(q("state")) shouldBe landing("scope_not_granted")
      credentialsCount() shouldBe 0
    }

    "accept the sign-in scopes Google may echo alongside the read-only one" in {
      val q = startFlow()
      stub.onExchange = (_, _) =>
        Future.successful(GoogleTokenGrant("a", Some("r"), 3600L, s"openid email profile https://www.googleapis.com/auth/userinfo.email ${GoogleSheetsScopes.Readonly}"))
      callback(q("state")) shouldBe landing("connected")
    }

    "redirect no_refresh_token and store nothing when Google returned none" in {
      val q = startFlow()
      stub.onExchange = (_, _) => Future.successful(GoogleTokenGrant("a", None, 3600L, GoogleSheetsScopes.Readonly))
      callback(q("state")) shouldBe landing("no_refresh_token")
      credentialsCount() shouldBe 0
    }

    "redirect exchange_failed when Google refuses the code" in {
      val q = startFlow()
      stub.onExchange = (_, _) => Future.failed(GoogleTokenException(400, Some("invalid_grant")))
      callback(q("state")) shouldBe landing("exchange_failed")
      credentialsCount() shouldBe 0
    }

    "redirect storage_unavailable and store nothing when there is no master key" in {
      val q = startFlow()
      callback(q("state"), route = buildRoutes(backend = noKeyBackend)) shouldBe landing("storage_unavailable")
      credentialsCount() shouldBe 0
      grantsCount() shouldBe 0
    }

    "replace the tokens on a second grant and leave only the referenced rows" in {
      callback(startFlow()("state")) shouldBe landing("connected")
      val first = await(grantRepo.find(UserId(userIdA))).get
      stub.onExchange = (_, _) => Future.successful(GoogleTokenGrant("a-2", Some("r-2"), 3600L, GoogleSheetsScopes.Readonly))
      callback(startFlow()("state")) shouldBe landing("connected")
      val second = await(grantRepo.find(UserId(userIdA))).get
      second.refreshCredentialId should not be first.refreshCredentialId
      credentialsCount() shouldBe 2
      await(credentialRepo.decryptForUse(second.refreshCredentialId, UserId(userIdA))) shouldBe Some("r-2")
      await(credentialRepo.get(ConnectorCredentialId(first.refreshCredentialId.value), UserId(userIdA))) shouldBe None
    }
  }
}
