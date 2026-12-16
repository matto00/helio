package com.helio.infrastructure.persistence.auth

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.EmailLinkPurpose
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1715: the generic, purpose-scoped single-use token store (reused by password reset, HEL-1716). */
class EmailLinkTokenRepositorySpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {
  import EmailLinkTokenRepository._

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres          = _
  private var db: JdbcBackend.Database      = _
  private var repo: EmailLinkTokenRepository = _
  private val limits                         = IssueLimits(minGapSeconds = 60, max = 5, windowSeconds = 24 * 3600)
  private val Verify                         = EmailLinkPurpose.VerifyEmail

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db   = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(20))
    repo = new EmailLinkTokenRepository(new DbContext(db, db))
  }
  override def afterAll(): Unit = { db.close(); pg.close() }

  private def await[T](f: Future[T]): T = Await.result(f, 15.seconds)

  private def newUser(email: String = s"u-${UUID.randomUUID()}@helio.test"): (UserId, String) = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"INSERT INTO users (id, email, created_at) VALUES ($id::uuid, $email, now())"))
    (UserId(id), email)
  }

  private def age(userId: UserId, interval: String): Unit =
    await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - ($interval)::interval WHERE user_id = ${userId.value}::uuid"))

  private def issue(u: UserId, hash: String, purpose: EmailLinkPurpose = Verify) = await(repo.issue(u, purpose, hash, limits))

  "issue" should {
    "store the user's current email and refuse a second link inside 60 s with a Retry-After" in {
      val (u, email) = newUser()
      issue(u, "h1") shouldBe Issued(email)
      issue(u, "h2") should matchPattern { case TooSoon(s) if s > 0 && s <= 60 => }
    }
    "refuse a sixth link in 24 hours" in {
      val (u, _) = newUser()
      (1 to 5).foreach { i => issue(u, s"cap-$i") shouldBe a[Issued]; age(u, "2 minutes") }
      issue(u, "cap-6") shouldBe a[TooSoon]
    }
    "count each purpose separately" in {
      val (u, _) = newUser()
      issue(u, "p-verify") shouldBe a[Issued]
      issue(u, "p-reset", EmailLinkPurpose.ResetPassword) shouldBe a[Issued]
    }
    "prune rows older than 30 days" in {
      val (u, _) = newUser()
      issue(u, "old-1") shouldBe a[Issued]
      age(u, "31 days")
      issue(u, "old-2") shouldBe a[Issued]
      await(db.run(sql"SELECT count(*) FROM email_link_tokens WHERE token_hash = 'old-1'".as[Int].head)) shouldBe 0
    }
  }

  "consume" should {
    def action(t: ConsumedToken): slick.dbio.DBIO[Either[ConsumeFailure, String]] = slick.dbio.DBIO.successful(Right(t.email))

    "run the action once and then report Used" in {
      val (u, email) = newUser()
      issue(u, "once")
      await(repo.consume("once", Verify)(action)) shouldBe Right(email)
      await(repo.consume("once", Verify)(action)) shouldBe Left(ConsumeFailure.Used)
    }
    "judge expiry on the database clock" in {
      val (u, _) = newUser()
      issue(u, "exp")
      await(db.run(sqlu"UPDATE email_link_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = 'exp'"))
      await(repo.consume("exp", Verify)(action)) shouldBe Left(ConsumeFailure.Expired)
    }
    "treat a superseded link as Expired" in {
      val (u, _) = newUser()
      issue(u, "sup-1"); age(u, "2 minutes"); issue(u, "sup-2")
      await(repo.confirmSent("sup-2"))
      await(repo.consume("sup-1", Verify)(action)) shouldBe Left(ConsumeFailure.Expired)
      await(repo.consume("sup-2", Verify)(action)) shouldBe a[Right[_, _]]
    }
    "not supersede on a rejected send: discard removes the new link and leaves the earlier one live" in {
      val (u, _) = newUser()
      issue(u, "keep"); age(u, "2 minutes"); issue(u, "gone")
      await(repo.discard("gone"))
      await(repo.consume("gone", Verify)(action)) shouldBe Left(ConsumeFailure.Unknown)
      await(repo.consume("keep", Verify)(action)) shouldBe a[Right[_, _]]
    }
    "refuse a token of another purpose as Unknown and leave it unconsumed" in {
      val (u, _) = newUser()
      issue(u, "reset-1", EmailLinkPurpose.ResetPassword)
      await(repo.consume("reset-1", Verify)(action)) shouldBe Left(ConsumeFailure.Unknown)
      await(repo.consume("reset-1", EmailLinkPurpose.ResetPassword)(action)) shouldBe a[Right[_, _]]
    }
    "let exactly one of many concurrent consumes win" in {
      val (u, _) = newUser()
      issue(u, "race")
      val results = await(Future.sequence((1 to 8).map(_ => repo.consume("race", Verify)(action))))
      results.count(_.isRight) shouldBe 1
      results.count(_ == Left(ConsumeFailure.Used)) shouldBe 7
    }
    "confirm two live links of one user at once without deadlocking" in {
      val (u, _) = newUser()
      issue(u, "two-a"); age(u, "2 minutes"); issue(u, "two-b")
      val results = await(Future.sequence(Seq(repo.consume("two-a", Verify)(action), repo.consume("two-b", Verify)(action))))
      results.count(_.isRight) shouldBe 2
    }
    "roll the token back to live when the action refuses" in {
      val (u, _) = newUser()
      issue(u, "refused")
      await(repo.consume("refused", Verify)(_ => slick.dbio.DBIO.successful(Left(ConsumeFailure.Used): Either[ConsumeFailure, Unit]))) shouldBe Left(ConsumeFailure.Used)
      await(repo.hasLiveToken(u, Verify)) shouldBe true
    }
  }

  "consumeVerifyEmail" should {
    "refuse a link whose stored email no longer matches the account" in {
      val (u, _) = newUser()
      issue(u, "chg")
      await(db.run(sqlu"UPDATE users SET email = 'changed@helio.test' WHERE id = ${u.value}::uuid"))
      await(repo.consumeVerifyEmail("chg")) shouldBe Left(ConsumeFailure.Unknown)
      await(db.run(sql"SELECT email_verified_at IS NULL FROM users WHERE id = ${u.value}::uuid".as[Boolean].head)) shouldBe true
    }
    "mark verified, consume the user's other live links and report Used when already verified" in {
      val (u, email) = newUser()
      issue(u, "v-a"); age(u, "2 minutes"); issue(u, "v-b")
      await(repo.consumeVerifyEmail("v-b")) shouldBe Right(email)
      await(repo.consumeVerifyEmail("v-a")) shouldBe Left(ConsumeFailure.Used)
      await(repo.hasLiveToken(u, Verify)) shouldBe false
    }
  }
}
