package com.helio.services.auth

import com.helio.services.auth.{AuthResult, AuthService, LoginOutcome, UserTierConfig}
import com.helio.api.protocols.auth.{AuthProtocol, GoogleProfile, LoginRequest, RegisterRequest}
import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model.UserTier
import spray.json._
import com.helio.infrastructure.persistence.auth.{OAuthStateRepository, UserRepository}
import com.helio.services.telemetry.ProductEventService
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and DB lifecycle of [[AuthServiceSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait AuthServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var userRepo: UserRepository           = _
  protected var oauthStateStore: OAuthStateRepository = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    userRepo = new UserRepository(db)
    // HEL-1019: this spec doesn't exercise OAuth, but `AuthService` now requires a real
    // `OAuthStateStore` collaborator — the embedded superuser connection stands in for both
    // pools here, matching every other single-pool test fixture in this codebase.
    oauthStateStore = new OAuthStateRepository(new DbContext(db, db))
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE user_sessions, users RESTART IDENTITY CASCADE"))
  }

  protected def serviceWith(ownerEmails: Set[String], productEvents: Option[ProductEventService] = None): AuthService =
    new AuthService(
      userRepo,
      UserTierConfig(ownerEmails, UserTierConfig.DefaultBetaDailyMessageLimit),
      stateStore = oauthStateStore,
      productEventService = productEvents
    )

  protected def register(service: AuthService, email: String, password: String = "password123"): AuthResult =
    await(service.register(RegisterRequest(email, password, None))) match {
      case Right(result) => result
      case Left(err)     => fail(s"register failed: $err")
    }

  // HEL-702 merge: `AuthService.login` now returns `LoginOutcome` (MFA gate) instead of `AuthResult`
  // directly. None of these tests enable MFA (`serviceWith` never passes an `MfaService`), so the
  // outcome is always `SessionEstablished` — unwrap it, failing loudly if that ever stops holding.
  protected def login(service: AuthService, email: String, password: String = "password123"): AuthResult =
    await(service.login(LoginRequest(email, password))) match {
      case Right(LoginOutcome.SessionEstablished(result)) => result
      case Right(other)                                   => fail(s"expected SessionEstablished, got: $other")
      case Left(err)                                       => fail(s"login failed: $err")
    }

  // HEL-1852: Google's userinfo response is STUBBED as JSON and read through the production reader
  // (`googleProfileFormat`), so `email_verified` handling is exercised exactly as `OAuthRoutes`
  // would; no live OAuth. `verified = None` omits the field entirely.
  protected val protocol = new AuthProtocol {}
  protected def googleProfile(sub: String, email: String, verified: Option[JsValue], name: Option[String] = None): GoogleProfile = {
    val fields = Map("sub" -> JsString(sub), "email" -> JsString(email)) ++
      verified.map("email_verified" -> _) ++ name.map(n => "name" -> JsString(n))
    protocol.googleProfileFormat.read(JsObject(fields))
  }
  protected def oauthUser(service: AuthService, profile: GoogleProfile) =
    await(service.completeOAuth(profile)) match {
      case Right(LoginOutcome.SessionEstablished(result)) => result.response.user
      case other                                          => fail(s"expected a session, got: $other")
    }

  /** HEL-1856: asserts the sign-in was refused and returns the refusal. */
  protected def oauthRefusal(service: AuthService, profile: GoogleProfile): AuthRefusal =
    await(service.completeOAuth(profile)) match {
      case Left(refusal) => refusal
      case other         => fail(s"expected a refusal, got: $other")
    }

  /** The "manual DB grant" path (HEL-1852 ticket AC): an explicit tier write, not an allowlist side effect. */
  protected def grantTier(email: String, tier: UserTier): Unit =
    await(userRepo.findByEmail(email).flatMap(u => userRepo.updateTier(u.get.id, tier)))

  protected def userCount(): Int = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM users".as[Int].head))
  }

  protected def storedEmails(): Vector[String] = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sql"SELECT email FROM users ORDER BY created_at".as[String])).toVector
  }

  protected def storedTier(email: String): String = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sql"SELECT tier FROM users WHERE email = $email".as[String].head))
  }
}
