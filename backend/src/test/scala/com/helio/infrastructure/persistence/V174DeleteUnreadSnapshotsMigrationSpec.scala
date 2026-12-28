package com.helio.infrastructure.persistence

import com.helio.infrastructure.persistence.panels.LockRaceSupport
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, SQLException}

/** HEL-2272 / MISTAKES.md "RLS policies never run in dev or CI": V174 applied the way production applies it, as a
 *  NOSUPERUSER / NOBYPASSRLS role that owns the schema. A trigger running under the caller's rights would delete zero rows,
 *  silently, when a source owner's delete cascades into a pipeline that user cannot see; this spec is where that shows. */
class V174DeleteUnreadSnapshotsMigrationSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport {

  private val owner       = newId()
  private val sourceOwner = newId()

  override def beforeAll(): Unit = {
    startPostgres()
    flyway(None).migrate()
    val su = superConn()
    try { seedUser(su, owner); seedUser(su, sourceOwner) } finally su.close()
  }

  override def afterAll(): Unit = { pg.close(); super.afterAll() }

  private def scalar(c: Connection, sql: String): String = rows(c, sql)(_.getString(1)).head

  private def asSuper[A](body: Connection => A): A = {
    val su = superConn()
    try body(su) finally su.close()
  }

  private def catalog(sql: String): String = asSuper(scalar(_, sql))

  "V174 applied as a non-superuser role that owns the schema" should {
    "create both functions as SECURITY DEFINER with row_security off, owned by helio_privileged" in {
      Seq("hel2272_delete_unread_node_snapshots", "hel2272_lock_pipelines_for_delete").foreach { fn =>
        withClue(s"$fn: ") {
          catalog(s"SELECT prosecdef::text FROM pg_proc WHERE proname='$fn'") shouldBe "true"
          catalog(s"SELECT proowner::regrole::text FROM pg_proc WHERE proname='$fn'") shouldBe "helio_privileged"
          catalog(s"SELECT array_to_string(proconfig, ';') FROM pg_proc WHERE proname='$fn'") should include("row_security=off")
          catalog(s"SELECT array_to_string(proconfig, ';') FROM pg_proc WHERE proname='$fn'") should include("search_path=pg_catalog, public")
        }
      }
    }

    "attach the trigger to outputs deferred to commit and ENABLE ALWAYS" in {
      catalog("""SELECT tgdeferrable::text || ' ' || tginitdeferred::text || ' ' || tgenabled FROM pg_trigger
                |WHERE tgname = 'hel2272_delete_unread_node_snapshots_trigger' AND tgrelid = 'outputs'::regclass""".stripMargin) shouldBe "true true A"
    }

    "grant what the functions need, and execute on the lock to the migrating role only" in {
      catalog("SELECT has_table_privilege('helio_privileged', 'outputs', 'SELECT')::text") shouldBe "true"
      catalog("SELECT has_table_privilege('helio_privileged', 'node_snapshots', 'SELECT')::text") shouldBe "true"
      catalog("SELECT has_table_privilege('helio_privileged', 'node_snapshots', 'DELETE')::text") shouldBe "true"
      catalog("SELECT has_function_privilege('public', 'hel2272_lock_pipelines_for_delete(text[],text[])', 'EXECUTE')::text") shouldBe "false"
      catalog(s"SELECT has_function_privilege('$AppRole', 'hel2272_lock_pipelines_for_delete(text[],text[])', 'EXECUTE')::text") shouldBe "true"
    }

    "delete both node kinds' rows when a source owner's delete cascades into a pipeline they cannot see" in {
      val p      = seedTwoRootPipeline(owner)
      val step   = seedRootStep(p.pipelineId, p.root1)
      val onStep = seedOutput(owner, p.pipelineId, None, Some(step))
      val onRoot = seedOutput(owner, p.pipelineId, Some(p.root1), None)
      seedOutput(owner, p.pipelineId, Some(p.root2), None)
      superExec(s"UPDATE data_sources SET owner_id = '$sourceOwner'::uuid WHERE id = '${p.source1}'")
      superExec(s"""INSERT INTO node_snapshots (pipeline_id, node_step_id, root_id, row_index, data) VALUES
                   |('${p.pipelineId}', '$step', NULL, 0, '{}'), ('${p.pipelineId}', NULL, '${p.root1}', 0, '{}'),
                   |('${p.pipelineId}', NULL, '${p.root2}', 0, '{}')""".stripMargin)
      val conn = appConn(sourceOwner)
      try {
        // Positive control: under this caller's rights the rows are invisible and a plain delete matches nothing.
        scalar(conn, s"SELECT count(*) FROM node_snapshots WHERE pipeline_id='${p.pipelineId}'") shouldBe "0"
        exec(conn, s"DELETE FROM node_snapshots WHERE pipeline_id='${p.pipelineId}'") shouldBe 0
        exec(conn, s"DELETE FROM data_sources WHERE id='${p.source1}'") shouldBe 1
      } finally conn.close()
      Seq(onStep, onRoot).foreach(o => exists("outputs", o) shouldBe false)
      savedRows(p.pipelineId) shouldBe 1
    }

    "lock a pipeline the caller cannot see FOR UPDATE, so a FOR KEY SHARE holder is waited for" in {
      val p      = seedTwoRootPipeline(owner)
      val holder = appConn(owner)
      val locker = appConn(sourceOwner)
      try {
        holder.setAutoCommit(false)
        scalar(holder, s"SELECT id FROM pipelines WHERE id='${p.pipelineId}' FOR KEY SHARE")
        locker.setAutoCommit(false)
        exec(locker, "SET LOCAL lock_timeout = '500ms'")
        // hel1629 (FOR NO KEY UPDATE) does not wait for the key share; the delete lock does, until its timeout.
        scalar(locker, s"SELECT hel1629_lock_pipelines(ARRAY['${p.pipelineId}'], ARRAY[]::text[])") shouldBe "1"
        val refused = intercept[SQLException](
          scalar(locker, s"SELECT hel2272_lock_pipelines_for_delete(ARRAY['${p.pipelineId}'], ARRAY[]::text[])"))
        refused.getSQLState shouldBe "55P03"
        locker.rollback()
        holder.rollback()
        exec(locker, "SET LOCAL lock_timeout = '500ms'")
        scalar(locker, s"SELECT hel2272_lock_pipelines_for_delete(ARRAY['${p.pipelineId}','gone'], ARRAY[]::text[])") shouldBe "1"
        locker.rollback()
      } finally { holder.close(); locker.close() }
    }
  }
}
