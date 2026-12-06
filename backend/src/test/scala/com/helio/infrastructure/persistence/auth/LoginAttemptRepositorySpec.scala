package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.LoginAttemptRepository.{Admitted, Refused}
import com.helio.services.auth.LoginThrottleConfig
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-499 D2: the atomic charge-before-check admission, refund, reset and cleanup against a real database. */
class LoginAttemptRepositorySpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres     = _
  private var db: JdbcBackend.Database = _
  private var repo: LoginAttemptRepository = _

  private val cfg = LoginThrottleConfig(maxFailures = 5, windowSeconds = 900L, lockoutSeconds = 900L)
  private val t0  = Instant.parse("2026-12-05T10:00:00Z")

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db   = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(30))
    repo = new LoginAttemptRepository(new DbContext(db, db))
  }
  override def afterAll(): Unit = { db.close(); pg.close() }

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)
  private def clean(): Unit = await(db.run(sqlu"DELETE FROM login_attempts"))
  private def count(key: String): Option[Int] = await(db.run(sql"SELECT failure_count FROM login_attempts WHERE email_key = $key".as[Int].headOption))
  private def rows(): Int = await(db.run(sql"SELECT count(*) FROM login_attempts".as[Int].head))

  "admit" should {
    "admit the first max attempts, locking on the max-th, and refuse the next with the remaining seconds" in {
      clean()
      (1 to 5).map(i => await(repo.admit("k1", t0.plusSeconds(i.toLong), cfg))) shouldBe (1 to 5).map(Admitted(_))
      await(repo.admit("k1", t0.plusSeconds(10), cfg)) shouldBe Refused(895L) // locked at t0+5 for 900 s
    }
    "write nothing on a refusal" in {
      clean()
      (1 to 5).foreach(i => await(repo.admit("k2", t0, cfg)))
      await(repo.admit("k2", t0.plusSeconds(1), cfg)) shouldBe a[Refused]
      count("k2") shouldBe Some(5)
    }
    "report at least 1 second of Retry-After" in {
      clean()
      (1 to 5).foreach(_ => await(repo.admit("k3", t0, cfg)))
      await(repo.admit("k3", t0.plusMillis(899500), cfg)) shouldBe Refused(1L)
    }
    "start a new window once the window has elapsed" in {
      clean()
      (1 to 4).foreach(_ => await(repo.admit("k4", t0, cfg)))
      await(repo.admit("k4", t0.plusSeconds(900), cfg)) shouldBe Admitted(1)
    }
    "start a fresh count after the cooldown has elapsed" in {
      clean()
      (1 to 5).foreach(_ => await(repo.admit("k5", t0, cfg)))
      await(repo.admit("k5", t0.plusSeconds(900), cfg)) shouldBe Admitted(1)
    }
    "key each email separately" in {
      clean()
      (1 to 5).foreach(_ => await(repo.admit("ka", t0, cfg)))
      await(repo.admit("kb", t0, cfg)) shouldBe Admitted(1)
    }
    "never admit more than max attempts under concurrency" in {
      clean()
      val results = await(Future.sequence((1 to 25).map(_ => repo.admit("kc", t0, cfg))))
      results.count(_.isInstanceOf[Admitted]) shouldBe 5
      results.count(_.isInstanceOf[Refused]) shouldBe 20
      count("kc") shouldBe Some(5)
    }
    "be seen by an independently constructed repository on the same database" in {
      clean()
      val other = new LoginAttemptRepository(new DbContext(db, db))
      (1 to 5).foreach(_ => await(repo.admit("kd", t0, cfg)))
      await(other.admit("kd", t0.plusSeconds(1), cfg)) shouldBe a[Refused]
    }
  }

  "refund" should {
    "give back one charge and lift a lock that the refunded charge caused" in {
      clean()
      (1 to 5).foreach(_ => await(repo.admit("ke", t0, cfg)))
      await(repo.refund("ke", cfg))
      count("ke") shouldBe Some(4)
      await(repo.admit("ke", t0.plusSeconds(1), cfg)) shouldBe Admitted(5)
    }
    "never take the count below zero and ignore a missing row" in {
      clean()
      await(repo.refund("missing", cfg))
      await(repo.admit("kf", t0, cfg))
      await(repo.refund("kf", cfg))
      await(repo.refund("kf", cfg))
      count("kf") shouldBe Some(0)
    }
  }

  "reset" should {
    "delete the row so the next failures start from zero" in {
      clean()
      (1 to 5).foreach(_ => await(repo.admit("kg", t0, cfg)))
      await(repo.reset("kg"))
      count("kg") shouldBe None
      await(repo.admit("kg", t0.plusSeconds(1), cfg)) shouldBe Admitted(1)
    }
  }

  "cleanupStale" should {
    "delete rows whose window and lock are over and keep live ones" in {
      clean()
      await(repo.admit("old", t0, cfg))
      (1 to 5).foreach(_ => await(repo.admit("locked", t0.plusSeconds(1000), cfg)))
      await(repo.admit("fresh", t0.plusSeconds(1000), cfg))
      val deleted = await(repo.cleanupStale(t0.plusSeconds(1100), cfg))
      deleted shouldBe 1
      count("old") shouldBe None
      count("locked") shouldBe Some(5)
      count("fresh") shouldBe Some(1)
      rows() shouldBe 2
    }
  }
}
