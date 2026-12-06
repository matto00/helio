package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.LoginAttemptRepository.Admitted
import com.helio.services.auth.LoginThrottleConfig
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.sql.{Connection, Timestamp}
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** HEL-1989: admission must never error when the email's counter row is deleted by another transaction while the
 *  admit waits on that row's lock (an established session's `reset`, or the scheduler's `cleanupStale`).
 *
 *  Deterministic interleaving: a second connection locks the row `FOR UPDATE`, the admit is started and detected as
 *  blocked behind it via `pg_blocking_pids` (a poll that times out FAILS the test, so the delete can never race ahead
 *  of the admit and give a false green), then the second connection deletes the row and commits. On the pre-fix
 *  two-statement admit (INSERT DO NOTHING, then SELECT FOR UPDATE with `.head`) the select wakes to no row and the
 *  admit future fails with NoSuchElementException (the route's `500`). */
class LoginAttemptAdmitRaceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres         = _
  private var db: JdbcBackend.Database     = _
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
  private def count(key: String): Option[Int] = await(db.run(sql"SELECT failure_count FROM login_attempts WHERE email_key = $key".as[Int].headOption))

  private def blockedWaiters(holderPid: Int): Int =
    await(db.run(sql"SELECT count(*)::int FROM pg_stat_activity WHERE $holderPid = ANY(pg_blocking_pids(pid))".as[Int].head))

  /** Locks `key`'s row on a second connection, starts an admit, waits until it is provably blocked, runs `deleteSql`
   *  there (asserting it deleted exactly one row), commits, and returns the admit's outcome. */
  private def raceAdmit(key: String, deleteSql: Connection => Int): Try[LoginAttemptRepository.Admission] = {
    val conn = pg.getPostgresDatabase.getConnection
    try {
      conn.setAutoCommit(false)
      val rs = conn.createStatement().executeQuery("SELECT pg_backend_pid()")
      rs.next()
      val holderPid = rs.getInt(1)
      val lock = conn.prepareStatement("SELECT 1 FROM login_attempts WHERE email_key = ? FOR UPDATE")
      lock.setString(1, key)
      lock.executeQuery().next() shouldBe true

      val admit = repo.admit(key, t0, cfg)
      val deadline = System.nanoTime() + 10.seconds.toNanos
      while (blockedWaiters(holderPid) < 1 && System.nanoTime() < deadline) Thread.sleep(20)
      withClue("the admit never blocked behind the row lock; refusing to delete before it is waiting: ") {
        blockedWaiters(holderPid) should be >= 1
      }
      admit.isCompleted shouldBe false

      deleteSql(conn) shouldBe 1
      conn.commit()
      Try(await(admit))
    } finally conn.close()
  }

  private def seed(key: String, windowStart: Instant, count: Int): Unit =
    await(db.run(sqlu"INSERT INTO login_attempts (email_key, failure_count, window_started_at) VALUES ($key, $count, ${Timestamp.from(windowStart)})"))

  "admit" should {
    "charge a fresh count, not error, when a reset deletes the row while the admit waits on its lock" in {
      await(db.run(sqlu"DELETE FROM login_attempts"))
      seed("race-reset", t0, 3)
      val outcome = raceAdmit("race-reset", c => {
        val st = c.prepareStatement("DELETE FROM login_attempts WHERE email_key = ?")
        st.setString(1, "race-reset")
        st.executeUpdate()
      })
      outcome.fold(e => fail(s"admit failed: $e"), identity) shouldBe Admitted(1)
      count("race-reset") shouldBe Some(1)
    }

    "charge a fresh count, not error, when cleanupStale's predicate deletes the row while the admit waits" in {
      await(db.run(sqlu"DELETE FROM login_attempts"))
      seed("race-cleanup", t0.minusSeconds(2000), 2)
      val nowTs  = Timestamp.from(t0)
      val cutoff = Timestamp.from(t0.minusSeconds(cfg.windowSeconds))
      val outcome = raceAdmit("race-cleanup", c => {
        val st = c.prepareStatement("DELETE FROM login_attempts WHERE (locked_until IS NULL OR locked_until <= ?) AND window_started_at <= ?")
        st.setTimestamp(1, nowTs)
        st.setTimestamp(2, cutoff)
        st.executeUpdate()
      })
      outcome.fold(e => fail(s"admit failed: $e"), identity) shouldBe Admitted(1)
      count("race-cleanup") shouldBe Some(1)
    }
  }
}
