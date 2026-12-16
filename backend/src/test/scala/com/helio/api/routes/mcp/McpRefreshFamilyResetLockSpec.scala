package com.helio.api.routes.mcp

import com.helio.api.JsonProtocols
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future, Promise}

/** HEL-1716 D6: the users-row lock of `McpRefreshFamilyRepository.create` and `rotate`. A password reset takes the user row
 *  `FOR UPDATE`, then deletes the account's tokens (whose cascade removes the families); a family write that took its token or family
 *  lock first and the user row afterwards would deadlock with it. Each test parks one family write inside a trigger (an advisory lock
 *  the test holds), starts a reset-shaped transaction, and releases the park. With the lock the write finishes before the reset
 *  proceeds and both succeed; without it the run ends in a deadlock or an error.
 *
 *  The reset here is its own locking sequence in plain SQL (user row, then one `api_tokens` delete), the order `consumeResetPassword`
 *  runs in; `PasswordResetRevocationSpec` runs the real route. */
class McpRefreshFamilyResetLockSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with McpRefreshFamilyRoutesSupport {

  private val Key = 7161602L

  /** DDL as the superuser: the pools' roles do not own the tables, so they cannot create triggers. */
  private def run(sqlText: String): Unit = {
    val conn = embeddedPostgres.getPostgresDatabase.getConnection
    try conn.createStatement().execute(sqlText)
    finally conn.close()
  }

  /** How many connections wait on the advisory lock; read as the superuser, since `pg_stat_activity` hides other roles' rows. */
  private def advisoryWaiters(): Int = {
    val conn = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val rs = conn.createStatement().executeQuery("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND wait_event = 'advisory'")
      rs.next()
      rs.getInt(1)
    } finally conn.close()
  }

  private def pollUntil(cond: => Boolean): Unit = {
    val deadline = System.currentTimeMillis() + 10000
    while (!cond && System.currentTimeMillis() < deadline) Thread.sleep(50)
    cond shouldBe true
  }

  /** Parks the write that the trigger SQL parks, runs a reset-shaped transaction against it and releases the park. */
  private def interleave(triggerSql: String, dropSql: String)(write: => Future[Int]): (Int, Int) = {
    run(triggerSql)
    val release = Promise[Unit]()
    try {
      val holder = privilegedDb.run((sql"SELECT pg_advisory_xact_lock($Key)::text".as[String] andThen DBIO.from(release.future)).transactionally)
      Thread.sleep(300)
      val parked = write
      pollUntil(advisoryWaiters() == 1)
      val reset = privilegedDb.run((sql"SELECT 1 FROM users WHERE id = $userIdA::uuid FOR UPDATE".as[Int] andThen
        sqlu"DELETE FROM api_tokens WHERE user_id = $userIdA::uuid").transactionally)
      Thread.sleep(800)
      release.success(())
      Await.result(holder, 10.seconds)
      val outcome = Await.result(parked, 20.seconds)
      (outcome, Await.result(reset, 20.seconds))
    } finally {
      if (!release.isCompleted) release.success(())
      run(dropSql)
    }
  }

  "A family write parked while a reset holds the user row" should {
    "create: finish before the reset proceeds, and the reset then removes the family" in {
      cleanDb()
      val (_, pat) = createPat(sessionA)
      val (created, deleted) = interleave(
        s"""CREATE OR REPLACE FUNCTION hel1716_fam_wait() RETURNS trigger AS $$$$ BEGIN PERFORM pg_advisory_xact_lock($Key); RETURN NEW; END $$$$ LANGUAGE plpgsql;
           |CREATE TRIGGER hel1716_fam_wait BEFORE INSERT ON mcp_refresh_families FOR EACH ROW EXECUTE FUNCTION hel1716_fam_wait()""".stripMargin,
        "DROP TRIGGER hel1716_fam_wait ON mcp_refresh_families"
      )(Future { Post("/api/mcp-refresh-families", json(createBody("client-1", "jti-0"))).addHeader(bearer(pat)) ~> routes ~> check { status.intValue } })
      created shouldBe 201
      deleted shouldBe 1
      count(sql"SELECT COUNT(*) FROM mcp_refresh_families".as[Int].head) shouldBe 0
    }

    "rotate: finish its replay handling (deleting the token) before the reset proceeds, which then finds nothing left" in {
      cleanDb()
      val (_, pat) = createPat(sessionA)
      val family   = createFamily(pat)
      rotateStatus(pat, family, rotateBody("client-1", "jti-0", "jti-1"))._1.intValue shouldBe 200
      // The replay of the rotated-away token takes the family row, then deletes the PAT; the statement trigger parks it between the two.
      val (rotated, deleted) = interleave(
        s"""CREATE OR REPLACE FUNCTION hel1716_pat_wait() RETURNS trigger AS $$$$ BEGIN
           |  IF current_user = 'helio_app_test' THEN PERFORM pg_advisory_xact_lock($Key); END IF; RETURN NULL; END $$$$ LANGUAGE plpgsql;
           |CREATE TRIGGER hel1716_pat_wait BEFORE DELETE ON api_tokens FOR EACH STATEMENT EXECUTE FUNCTION hel1716_pat_wait()""".stripMargin,
        "DROP TRIGGER hel1716_pat_wait ON api_tokens"
      )(Future { rotateStatus(pat, family, rotateBody("client-1", "jti-0", "jti-2"))._1.intValue })
      rotated should be < 500
      deleted shouldBe 0
      count(sql"SELECT COUNT(*) FROM api_tokens".as[Int].head) shouldBe 0
      count(sql"SELECT COUNT(*) FROM mcp_refresh_families".as[Int].head) shouldBe 0
    }
  }
}
