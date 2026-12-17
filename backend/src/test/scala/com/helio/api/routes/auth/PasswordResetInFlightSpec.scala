package com.helio.api.routes.auth

import com.github.t3hnar.bcrypt._
import com.helio.api._
import com.helio.api.protocols.auth.{LoginRequest, MfaVerifyRequest}
import com.helio.domain.model.{MfaLoginChallenge, UserSession}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{EmailLinkTokenRepository, MfaRepository, OAuthStateRepository, UserRepository}
import com.helio.services.ServiceError
import com.helio.services.auth.{AuthService, EmailLinkTokens, EmailVerificationStates, LoginOutcome, MfaService, UserTierConfig}
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Future

/** HEL-1716 D5: a sign-in that started from the OLD password must not produce a session or a challenge once a reset commits.
 *
 *  Deterministic interleaving: the repository under test is wrapped so the reset's real transaction (`consumeResetPassword`) runs at
 *  exactly the point where the sign-in has already verified the old password (or the MFA code) and is about to write. The guard under
 *  test is what makes the write refuse.
 *
 *  Recorded mutations (each red, see the evidence directory): the password session insert without the password check; the
 *  challenge insert without it; `mfa/verify`'s exchange without its "challenge deleted" check. */
class PasswordResetInFlightSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private def tokenRepo = new EmailLinkTokenRepository(new DbContext(db, db))

  /** Runs a real reset (new password `NewPw`) for the account behind `raw`. */
  private def resetNow(raw: String): Unit = {
    val hash = EmailLinkTokens.hash(raw)
    await(tokenRepo.consumeResetPassword(hash, "an-in-flight-new-password".bcryptBounded(4))).isRight shouldBe true
  }

  private def hookedUsers(beforeSession: () => Unit): UserRepository = new UserRepository(db) {
    override def createSessionIfPasswordUnchanged(session: UserSession, verifiedHash: String): Future[Boolean] = {
      beforeSession()
      super.createSessionIfPasswordUnchanged(session, verifiedHash)
    }
  }

  private def hookedMfa(beforeChallenge: () => Unit, beforeExchange: () => Unit): MfaRepository = new MfaRepository(db) {
    override def createChallengeIfPasswordUnchanged(challenge: MfaLoginChallenge, verifiedHash: String): Future[Boolean] = {
      beforeChallenge()
      super.createChallengeIfPasswordUnchanged(challenge, verifiedHash)
    }
    override def exchangeChallengeForSession(challengeToken: String, session: UserSession): Future[Boolean] = {
      beforeExchange()
      super.exchangeChallengeForSession(challengeToken, session)
    }
  }

  private def authService(users: UserRepository, mfa: Option[MfaService]): AuthService =
    new AuthService(users, UserTierConfig(Set.empty, UserTierConfig.DefaultBetaDailyMessageLimit), mfa, null,
      stateStore = new OAuthStateRepository(new DbContext(db, db)))

  private def seededAccount(email: String, raw: String): Unit = {
    resetCleanDb()
    register(email)
    markVerified(email)
    seedResetToken(email, raw)
    await(db.run(sqlu"DELETE FROM user_sessions"))
  }

  "A password sign-in in flight when a reset commits" should {
    "fail as a wrong password and leave no session" in {
      val raw = "inflight-login-token-0000000000000000000000000"
      seededAccount("f-login@example.test", raw)
      val service = authService(hookedUsers(() => resetNow(raw)), None)
      val result  = await(service.login(LoginRequest("f-login@example.test", "password123")))
      result.left.toOption.get shouldBe a[ServiceError.Unauthorized]
      sessionCount("f-login@example.test") shouldBe 0
    }

    "still sign in when no reset happens (the guard is not a blanket refusal)" in {
      seededAccount("f-login-ok@example.test", "unused-token-1111111111111111111111111111")
      val result = await(authService(hookedUsers(() => ()), None).login(LoginRequest("f-login-ok@example.test", "password123")))
      result.toOption.get shouldBe a[LoginOutcome.SessionEstablished]
      sessionCount("f-login-ok@example.test") shouldBe 1
    }
  }

  "An MFA sign-in in flight when a reset commits" should {
    def mfaService(repo: MfaRepository): MfaService =
      new MfaService(repo, new UserRepository(db), null, None, None, EmailVerificationStates.NotTracked)

    "not start a challenge from the old password" in {
      val raw = "inflight-challenge-token-000000000000000000000"
      seededAccount("f-chal@example.test", raw)
      seedMfa("f-chal@example.test", "backup-inflight-1")
      val service = authService(new UserRepository(db), Some(mfaService(hookedMfa(() => resetNow(raw), () => ()))))
      val result  = await(service.login(LoginRequest("f-chal@example.test", "password123")))
      result.left.toOption.get shouldBe a[ServiceError.Unauthorized]
      await(db.run(sql"SELECT count(*) FROM mfa_login_challenges".as[Int].head)) shouldBe 0
    }

    "not turn a verified code into a session once the reset has deleted the challenge" in {
      val raw = "inflight-verify-token-00000000000000000000000"
      seededAccount("f-verify@example.test", raw)
      seedMfa("f-verify@example.test", "backup-inflight-2")
      val mfa       = mfaService(hookedMfa(() => (), () => resetNow(raw)))
      val service   = authService(new UserRepository(db), Some(mfa))
      val challenge = await(service.login(LoginRequest("f-verify@example.test", "password123"))).toOption.get match {
        case LoginOutcome.MfaRequired(t) => t
        case other                       => fail(s"expected a challenge, got $other")
      }
      val result = await(mfa.verifyLogin(MfaVerifyRequest(challenge, "backup-inflight-2")))
      result.isLeft shouldBe true
      sessionCount("f-verify@example.test") shouldBe 0
    }

    "still establish a session when no reset happens" in {
      seededAccount("f-verify-ok@example.test", "unused-token-2222222222222222222222222222")
      seedMfa("f-verify-ok@example.test", "backup-inflight-3")
      val mfa       = mfaService(hookedMfa(() => (), () => ()))
      val service   = authService(new UserRepository(db), Some(mfa))
      val challenge = await(service.login(LoginRequest("f-verify-ok@example.test", "password123"))).toOption.get match {
        case LoginOutcome.MfaRequired(t) => t
        case other                       => fail(s"expected a challenge, got $other")
      }
      await(mfa.verifyLogin(MfaVerifyRequest(challenge, "backup-inflight-3"))).isRight shouldBe true
      sessionCount("f-verify-ok@example.test") shouldBe 1
    }
  }
}
