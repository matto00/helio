package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.panels.LockRaceSupport
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.ExecutionContext.global
import scala.concurrent.{Await, Promise}
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2272 D4: the snapshot write sends ONE insert statement per batch, and what it stores is what one insert per row
 *  stored: the same `jsonb` per `row_index`, for text that a Postgres array literal has to quote and escape. */
class NodeSnapshotBatchStatementSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with LockRaceSupport {

  private val owner                        = newId()
  private var appDb: JdbcBackend.Database  = _
  private var privDb: JdbcBackend.Database = _
  private var repo: NodeSnapshotRepository = _

  override def beforeAll(): Unit = {
    startPostgres()
    flyway(None).migrate()
    val su = superConn()
    try {
      seedUser(su, owner)
      exec(su, "CREATE TABLE hel2272_statements (n serial)")
      exec(su, "GRANT INSERT ON hel2272_statements TO helio_privileged")
      exec(su, "GRANT USAGE ON SEQUENCE hel2272_statements_n_seq TO helio_privileged")
      exec(su, """CREATE FUNCTION hel2272_count() RETURNS trigger LANGUAGE plpgsql AS $$
                 |BEGIN INSERT INTO hel2272_statements DEFAULT VALUES; RETURN NULL; END $$""".stripMargin)
      exec(su, "CREATE TRIGGER hel2272_count AFTER INSERT ON node_snapshots FOR EACH STATEMENT EXECUTE FUNCTION hel2272_count()")
    } finally su.close()
    appDb  = racePool(None)
    privDb = racePool(Some("SET ROLE helio_privileged"))
    repo   = new NodeSnapshotRepository(raceDbContext(appDb, privDb))
  }

  override def afterAll(): Unit = {
    Try(appDb.close()); Try(privDb.close()); pg.close(); super.afterAll()
  }

  private val Awkward: Vector[String] = Vector(
    "", "NULL", "null", "a,b", "{}", "{a,b}", "\"quoted\"", "back\\slash", "\\\"", "line\nbreak\r\ttab", "'single'", "ж 漢 🜨", " padded ", "\u0001\u001f", "\uFFFF"
  )

  private def awkwardRows(n: Int): Vector[JsObject] =
    Vector.tabulate(n)(i => JsObject("i" -> JsNumber(i), Awkward(i % Awkward.size) + "k" -> JsString(Awkward(i % Awkward.size)),
      "nested" -> JsArray(JsString(Awkward((i + 3) % Awkward.size)), JsNull, JsBoolean(true), JsNumber(BigDecimal("1234567890.000000001")))))

  private def statements(): Int = {
    val su = superConn()
    try rows(su, "SELECT count(*) FROM hel2272_statements")(_.getInt(1)).head finally su.close()
  }

  /** `(row_index, stored jsonb as text)` of one node. */
  private def stored(where: String): Vector[(Int, String)] = {
    val su = superConn()
    try rows(su, s"SELECT row_index, data::text FROM node_snapshots WHERE $where ORDER BY row_index")(r => (r.getInt(1), r.getString(2)))
    finally su.close()
  }

  /** What one single-row `::jsonb` insert per row would have stored, read back the same way. */
  private def expected(written: Vector[JsObject]): Vector[(Int, String)] = {
    val su = superConn()
    try {
      val st = su.prepareStatement("SELECT (?::jsonb)::text")
      try written.zipWithIndex.map { case (row, i) =>
        st.setString(1, row.compactPrint)
        val rs = st.executeQuery(); rs.next(); (i, rs.getString(1))
      } finally st.close()
    } finally su.close()
  }

  "the snapshot write" should {
    Seq("step-bound", "root-bound").foreach { kind =>
      s"send one statement per batch and store every $kind row unchanged, special characters included" in {
        val fx = seedTwoRootPipeline(owner)
        val step = if (kind == "step-bound") Some(seedRootStep(fx.pipelineId, fx.root1)) else None
        val root = if (step.isDefined) None else Some(fx.root1)
        val written = awkwardRows(450)
        val before  = statements()
        Await.result(repo.overwriteRows(fx.pipelineId, step, written, root), 30.seconds)
        statements() - before shouldBe repo.batchesOf(written, repo.SnapshotBatchMaxChars).size
        statements() - before shouldBe 3
        val where = step.fold(s"root_id = '${fx.root1}' AND node_step_id IS NULL")(s => s"node_step_id = '$s' AND root_id IS NULL")
        stored(s"pipeline_id = '${fx.pipelineId}' AND $where") shouldBe expected(written)
      }
    }
  }

  /** One node to write: a step, or a root. */
  private final case class Node(pipeline: String, step: Option[String], root: Option[String]) {
    def rows: String    = step.fold(s"root_id = '${root.get}' AND node_step_id IS NULL")(s => s"node_step_id = '$s' AND root_id IS NULL")
    def version: String = step.fold(s"root_id = '${root.get}'")(s => s"node_step_id = '$s'")
  }

  private def node(kind: String): Node = {
    val fx = seedTwoRootPipeline(owner)
    if (kind == "step-bound") Node(fx.pipelineId, Some(seedRootStep(fx.pipelineId, fx.root1)), None)
    else Node(fx.pipelineId, None, Some(fx.root1))
  }

  /** A saved row: `physical` changes when anything writes or locks the row in place. */
  private final case class Saved(index: Int, id: Long, physical: String, data: String)

  private def saved(n: Node): Vector[Saved] = {
    val su = superConn()
    try rows(su, s"""SELECT row_index, id, ctid::text || ' ' || xmin::text || ' ' || xmax::text, data::text FROM node_snapshots
                    |WHERE pipeline_id = '${n.pipeline}' AND ${n.rows} ORDER BY row_index""".stripMargin)(r =>
        Saved(r.getInt(1), r.getLong(2), r.getString(3), r.getString(4)))
    finally su.close()
  }

  private def version(n: Node): String = {
    val su = superConn()
    try rows(su, s"SELECT version::text FROM node_snapshot_versions WHERE pipeline_id = '${n.pipeline}' AND ${n.version}")(_.getString(1)).head
    finally su.close()
  }

  private def write(n: Node, written: Vector[JsObject]): Unit =
    Await.result(repo.overwriteRows(n.pipeline, n.step, written, n.root), 30.seconds)

  private def plain(n: Int, value: Int => String = _ => "x"): Vector[JsObject] =
    Vector.tabulate(n)(i => JsObject("i" -> JsNumber(i), "v" -> JsString(value(i))))

  private def contents(of: Vector[Saved]): Vector[(Int, String)] = of.map(r => (r.index, r.data))

  /** HEL-2258 D14. */
  "a write of rows that are already saved" should {
    Seq("step-bound", "root-bound").foreach { kind =>
      s"write only the one changed row of a $kind node, and give it a new version" in {
        val n = node(kind)
        write(n, plain(450))
        val (before, first) = (saved(n), version(n))
        val next = plain(450, i => if (i == 307) "changed" else "x")
        write(n, next)
        val after = saved(n)
        contents(after) shouldBe expected(next)
        after.map(_.id) shouldBe before.map(_.id)
        after.zip(before).collect { case (a, b) if a != b => a.index } shouldBe Vector(307)
        version(n) should not be first
      }

      s"write and lock no $kind row, and keep the version, when nothing changed" in {
        val n = node(kind)
        write(n, plain(450))
        val (before, first) = (saved(n), version(n))
        write(n, plain(450))
        saved(n) shouldBe before
        version(n) shouldBe first
      }

      s"remove only the surplus of a $kind node and add only the missing rows" in {
        val n = node(kind)
        write(n, plain(450))
        val (all, first) = (saved(n), version(n))
        write(n, plain(150))
        saved(n) shouldBe all.take(150)
        val second = version(n)
        second should not be first
        write(n, plain(500))
        val grown = saved(n)
        grown.take(150) shouldBe all.take(150)
        contents(grown) shouldBe expected(plain(500))
        version(n) should not be second
      }

      // GUARD: green before D14 as well; a `jsonb` comparison in place of the stored text turns it red.
      s"store the new spelling of an equal number on a $kind node" in {
        val n = node(kind)
        write(n, Vector(JsObject("v" -> JsNumber(BigDecimal("1")))))
        val first = version(n)
        write(n, Vector(JsObject("v" -> JsNumber(BigDecimal("1.0")))))
        saved(n).map(_.data) shouldBe Vector("""{"v": 1.0}""")
        version(n) should not be first
      }

      // GUARD: green before D14 as well; writing changed rows without first locking the version row turns it red.
      s"leave the rows of one of two writers of a $kind node that write at the same time, over several batches" in {
        val n = node(kind)
        write(n, plain(450))
        // The first changes only the later batches, the second only the first one.
        val first  = plain(450, i => if (i >= 200) "a" else "x")
        val second = plain(450, i => if (i < 200) "b" else "x")
        val paused = new CountDownLatch(1)
        val done   = Promise[Unit]()
        // The first writer stops between its first and second batch until the second has finished, or 2 s have passed
        // (it cannot finish while the first holds the node).
        def render(row: JsObject): String = {
          if (row.fields("i") == JsNumber(200)) { paused.countDown(); Try(Await.ready(done.future, 2.seconds)) }
          row.compactPrint
        }
        val one = repo.ctx.withSystemContext(repo.overwriteRowsActionRendering(n.pipeline, n.step, first, n.root, None, render))
        paused.await(20, TimeUnit.SECONDS) shouldBe true
        val two = repo.overwriteRows(n.pipeline, n.step, second, n.root)
        done.completeWith(two)
        Await.result(one, 30.seconds)
        Await.result(two, 30.seconds)
        Vector(expected(first), expected(second)) should contain(contents(saved(n)))
      }

      // GUARD, the rollout: the release before this one takes the version row first (`raise`), then replaces every row.
      s"make a $kind write wait for one of the release before that is under way" in {
        val n = node(kind)
        write(n, plain(3))
        val held, finish = Promise[Unit]()
        val gate = DBIO.successful(()).flatMap { _ => held.success(()); DBIO.from(finish.future) }(global)
        val older = NodeSnapshotVersions.raise(n.pipeline, n.step, n.root)
          .andThen(gate)
          .andThen(sqlu"DELETE FROM node_snapshots WHERE pipeline_id = ${n.pipeline}")
        val one = repo.ctx.withSystemContext(older.transactionally)
        Await.result(held.future, 20.seconds)
        val two = repo.overwriteRows(n.pipeline, n.step, plain(5), n.root)
        Try(Await.ready(two, 1.second)).isSuccess shouldBe false
        finish.success(())
        Await.result(one, 30.seconds)
        Await.result(two, 30.seconds)
        contents(saved(n)) shouldBe expected(plain(5))
      }

      s"make a write of the release before wait for a $kind write that is under way" in {
        val n = node(kind)
        write(n, plain(3))
        val paused = new CountDownLatch(1)
        val finish = Promise[Unit]()
        def render(row: JsObject): String = {
          if (row.fields("i") == JsNumber(0)) { paused.countDown(); Try(Await.ready(finish.future, 20.seconds)) }
          row.compactPrint
        }
        val one = repo.ctx.withSystemContext(
          repo.overwriteRowsActionRendering(n.pipeline, n.step, plain(5, _ => "y"), n.root, None, render))
        paused.await(20, TimeUnit.SECONDS) shouldBe true
        val two = repo.ctx.withSystemContext(NodeSnapshotVersions.raise(n.pipeline, n.step, n.root).transactionally)
        Try(Await.ready(two, 1.second)).isSuccess shouldBe false
        finish.success(())
        Await.result(one, 30.seconds)
        Await.result(two, 30.seconds)
      }
    }
  }
}
