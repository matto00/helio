package com.helio.services.auth

import com.helio.api.protocols.auth.RegisterRequest
import com.helio.domain.model.User
import com.helio.infrastructure.persistence.auth.UserRepository
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future

/** HEL-1856 (design D5): a unique violation on the Google new-user insert (a competing row written between the lookups and the
 *  insert) is re-resolved once and never surfaces as a failure. The repository subclass writes the competing row through the
 *  real database first, so the real 23505 reaches the service's recover. */
class GoogleSignInRaceSpec extends AnyWordSpec with Matchers with AuthServiceSupport {

  private val email = "race@example.test"

  private def serviceRacing(competing: => Future[Int]): AuthService = {
    val racing = new UserRepository(db) {
      override def insertGoogleUser(googleId: String, email: String, displayName: Option[String], avatarUrl: Option[String], ownerEligible: Boolean): Future[User] =
        competing.flatMap(_ => super.insertGoogleUser(googleId, email, displayName, avatarUrl, ownerEligible))
    }
    new AuthService(racing, UserTierConfig(Set.empty, UserTierConfig.DefaultBetaDailyMessageLimit), stateStore = oauthStateStore)
  }

  private def verified(sub: String) = googleProfile(sub, email, Some(JsBoolean(true)))

  /** A service whose register insert first writes a competing row through the real database, so the real 23505 reaches
   *  `register`'s recover (design D6). */
  private def registerRacing(competing: => Future[Int]): AuthService = {
    val racing = new UserRepository(db) {
      override def insert(user: User, passwordHash: Option[String]): Future[User] =
        competing.flatMap(_ => super.insert(user, passwordHash))
    }
    new AuthService(racing, UserTierConfig(Set.empty, UserTierConfig.DefaultBetaDailyMessageLimit), stateStore = oauthStateStore)
  }

  "register when a competing row appears before the insert" should {

    "answer EMAIL_REGISTERED_WITH_GOOGLE when the competing row is a Google account" in {
      cleanDb()
      val svc = registerRacing(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), $email, 'race-reg-google')"))
      await(svc.register(RegisterRequest(email, "password123", None))) match {
        case Left(ServiceError.AuthRefused(refusal)) => refusal.code shouldBe "EMAIL_REGISTERED_WITH_GOOGLE"
        case other                                   => fail(s"expected the Google refusal, got $other")
      }
      userCount() shouldBe 1
    }

    "answer the plain conflict when the competing row is a password account" in {
      cleanDb()
      val svc = registerRacing(db.run(sqlu"INSERT INTO users (id, email, password_hash) VALUES (gen_random_uuid(), $email, 'hash-x')"))
      await(svc.register(RegisterRequest(email, "password123", None))) shouldBe Left(ServiceError.Conflict("email already registered"))
      userCount() shouldBe 1
    }
  }

  "completeOAuth when a competing row appears before the insert" should {

    "sign in the returning user when the competing row has the same google_id" in {
      cleanDb()
      val svc = serviceRacing(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), $email, 'race-same')"))
      await(svc.completeOAuth(verified("race-same"))) match {
        case Right(LoginOutcome.SessionEstablished(r)) => r.response.user.email shouldBe email
        case other                                     => fail(s"expected a session, got $other")
      }
      userCount() shouldBe 1
    }

    "refuse EMAIL_REGISTERED_WITH_PASSWORD when the competing row is a password account" in {
      cleanDb()
      val svc = serviceRacing(db.run(sqlu"INSERT INTO users (id, email, password_hash) VALUES (gen_random_uuid(), $email, 'hash-x')"))
      await(svc.completeOAuth(verified("race-new"))) match {
        case Left(AuthRefusal(_, code, _)) => code shouldBe "EMAIL_REGISTERED_WITH_PASSWORD"
        case other                         => fail(s"expected a refusal, got $other")
      }
      userCount() shouldBe 1
    }

    "refuse EMAIL_REGISTERED_WITH_OTHER_GOOGLE when the competing row has another google_id" in {
      cleanDb()
      val svc = serviceRacing(db.run(sqlu"INSERT INTO users (id, email, google_id) VALUES (gen_random_uuid(), $email, 'race-other')"))
      await(svc.completeOAuth(verified("race-new"))) match {
        case Left(AuthRefusal(_, code, _)) => code shouldBe "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"
        case other                         => fail(s"expected a refusal, got $other")
      }
      userCount() shouldBe 1
    }
  }
}
