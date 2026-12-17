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

/** HEL-1716 D3: the per-call limits of the shared token store. A reset's window equals its lifetime and counts only unconsumed
 *  rows; a link-less notice is stored already superseded so it counts toward its own limit and can never be used. */
class EmailLinkTokenResetLimitsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {
  import EmailLinkTokenRepository._

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres           = _
  private var db: JdbcBackend.Database       = _
  private var repo: EmailLinkTokenRepository = _
  private val Reset                          = EmailLinkPurpose.ResetPassword
  private val resetLimits                    = IssueLimits(minGapSeconds = 60, max = 3, windowSeconds = 3600)

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db   = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(20))
    repo = new EmailLinkTokenRepository(new DbContext(db, db))
  }
  override def afterAll(): Unit = { db.close(); pg.close() }

  private def await[T](f: Future[T]): T = Await.result(f, 15.seconds)

  private def newUser(): UserId = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"INSERT INTO users (id, email, created_at, password_hash) VALUES ($id::uuid, ${s"u-$id@helio.test"}, now(), 'h')"))
    UserId(id)
  }

  private def age(u: UserId, interval: String): Unit =
    await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - ($interval)::interval WHERE user_id = ${u.value}::uuid"))

  "a reset's limits (60 s apart, 3 per rolling hour)" should {
    "refuse a fourth link inside the hour, counting superseded rows, and only then" in {
      val u = newUser()
      (1 to 3).foreach { i => await(repo.issue(u, Reset, s"r-$i", resetLimits)) shouldBe a[Issued]; age(u, "2 minutes") }
      await(repo.issue(u, Reset, "r-4", resetLimits)) shouldBe a[TooSoon]
      age(u, "1 hour")
      await(repo.issue(u, Reset, "r-5", resetLimits)) shouldBe a[Issued]
    }

    "not count a consumed link toward the window" in {
      val u = newUser()
      (1 to 3).foreach { i => await(repo.issue(u, Reset, s"c-$i", resetLimits)) shouldBe a[Issued]; age(u, "2 minutes") }
      await(db.run(sqlu"UPDATE email_link_tokens SET consumed_at = now() WHERE user_id = ${u.value}::uuid AND token_hash = 'c-1'"))
      await(repo.issue(u, Reset, "c-4", resetLimits)) shouldBe a[Issued]
    }
  }

  "a link-less notice (carriesLink = false)" should {
    "be stored already superseded, so it counts toward its limit and can never be used" in {
      val u      = newUser()
      val notice = IssueLimits(minGapSeconds = 60, max = 5, windowSeconds = 86400)
      await(repo.issue(u, Reset, "n-1", notice, carriesLink = false)) shouldBe a[Issued]
      await(db.run(sql"SELECT superseded_at IS NOT NULL FROM email_link_tokens WHERE token_hash = 'n-1'".as[Boolean].head)) shouldBe true
      await(repo.issue(u, Reset, "n-2", notice, carriesLink = false)) shouldBe a[TooSoon]
      await(repo.classify("n-1", Reset)).isDefined shouldBe true
    }
  }
}
