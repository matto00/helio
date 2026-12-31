package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, OptionValues}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-2276 D13: the version of a saved table, raised by the write itself, and the filter check ("how many distinct
 *  values has this column?") remembered under it together with the id of the node's first row. */
class NodeSnapshotVersionsSpec extends AnyWordSpec with Matchers with OptionValues with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private var pg: EmbeddedPostgres     = _
  private var db: JdbcBackend.Database = _

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  /** One backend instance. `scans` counts the distinct counts it ran; `during` runs between a count and its answer. */
  private final class Instance(during: () => Future[Unit] = () => Future.unit)
      extends NodeSnapshotRepository(new DbContext(db, db)) {
    val scans = new AtomicInteger(0)

    override private[persistence] def countDistinctValues(
        pipelineId: String, nodeStepId: Option[String], explicitRootId: Option[String], column: String, capPlusOne: Int
    ): Future[Int] = {
      scans.incrementAndGet()
      super.countDistinctValues(pipelineId, nodeStepId, explicitRootId, column, capPlusOne)
        .flatMap(n => during().map(_ => n))
    }
  }

  private final case class Seeded(pipeline: String, root: String, output: String)

  /** A pipeline with one root and a table Output on it, and no saved rows. */
  private def seed(): Seeded = {
    val user, source, pipeline, root, output = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"INSERT INTO users (id, email, created_at) VALUES ($user::uuid, ${s"$user@helio.test"}, now())",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($source, 's', 'dataset', '{}', $user::uuid, now(), now())""",
      sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipeline, 'p', $user::uuid, now(), now())",
      sqlu"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($root, $pipeline, $source, 0)",
      sqlu"""INSERT INTO outputs (id, pipeline_id, root_id, owner_id, name, kind)
             VALUES ($output, $pipeline, $root, $user::uuid, 't', 'table')"""
    )))
    Seeded(pipeline, root, output)
  }

  private def rows(distinct: Int, n: Int = 20): Seq[JsObject] =
    (0 until n).map(i => JsObject("team" -> JsString(s"t${i % distinct}")))

  /** The real write of a run and of a backfill. */
  private def write(repo: NodeSnapshotRepository, s: Seeded, values: Seq[JsObject], andThen: DBIO[Unit] = DBIO.successful(())) =
    repo.replaceForOutputs(s.pipeline, None, values, Some(s.root), guard = None, andThen = _ => andThen)

  private def distinct(repo: NodeSnapshotRepository, s: Seeded): Int =
    await(repo.distinctValueCountCapped(s.pipeline, None, Some(s.root), "team", 51))

  private def version(s: Seeded): Option[String] =
    await(db.run(sql"SELECT version::text FROM node_snapshot_versions WHERE pipeline_id = ${s.pipeline} AND root_id = ${s.root}".as[String].headOption))

  private def rawRows(s: Seeded, distinctValues: Int, n: Int = 20): DBIO[Int] =
    sqlu"""INSERT INTO node_snapshots (pipeline_id, root_id, row_index, data)
           SELECT ${s.pipeline}, ${s.root}, i, jsonb_build_object('team', 'r' || (i % $distinctValues))
           FROM generate_series(0, ${n - 1}) AS i"""

  private def changeOneRow(s: Seeded): DBIO[Int] =
    sqlu"""UPDATE node_snapshots SET data = '{"team":"brand-new"}' WHERE pipeline_id = ${s.pipeline} AND row_index = 3"""

  "the write of saved rows" should {
    "give them a new version when they change, keep it when they do not, and roll it back with them" in {
      val repo = new Instance()
      val s    = seed()
      version(s) shouldBe None
      await(write(repo, s, rows(2)))
      val first = version(s).value
      await(write(repo, s, rows(2)))
      version(s) shouldBe Some(first) // HEL-2258 D14: equal rows write nothing
      await(write(repo, s, rows(4)))
      val second = version(s).value
      second should not be first

      an[IllegalStateException] shouldBe thrownBy(await(write(repo, s, rows(5), DBIO.failed(new IllegalStateException("boom")))))
      version(s) shouldBe Some(second)
      distinct(repo, s) shouldBe 4
    }
  }

  "a remembered filter check" should {
    "be worked out once while the rows stay, and again after a write" in {
      val repo = new Instance()
      val s    = seed()
      await(write(repo, s, rows(2)))
      Seq(distinct(repo, s), distinct(repo, s)) shouldBe Seq(2, 2)
      repo.scans.get shouldBe 1
      await(write(repo, s, rows(5)))
      distinct(repo, s) shouldBe 5
      repo.scans.get shouldBe 2
    }

    // The rule HEL-2258 must keep: a change in place keeps every row id, so only the version tells it apart.
    "be fresh when one saved row changes in place with a new version, and stale without one" in {
      val repo = new Instance()
      val s    = seed()
      await(write(repo, s, rows(2)))
      distinct(repo, s) shouldBe 2

      await(db.run(changeOneRow(s)))
      distinct(repo, s) shouldBe 2 // stale: nothing says the rows changed
      await(db.run(changeOneRow(s).andThen(NodeSnapshotVersions.raise(s.pipeline, None, Some(s.root))).transactionally))
      distinct(repo, s) shouldBe 3
    }

    "be worked out again after a write that changes one row of a step node in place" in {
      val repo = new Instance()
      val s    = seed()
      val step = UUID.randomUUID().toString
      def ids  = await(db.run(sql"SELECT id FROM node_snapshots WHERE node_step_id = $step ORDER BY row_index".as[Long]))
      def put(values: Seq[JsObject]) = await(repo.overwriteRows(s.pipeline, Some(step), values, None))
      def count = await(repo.distinctValueCountCapped(s.pipeline, Some(step), None, "team", 51))
      put(rows(2))
      val before = ids
      count shouldBe 2
      put(rows(2).updated(3, JsObject("team" -> JsString("brand-new"))))
      ids shouldBe before
      count shouldBe 3
    }

    "see a write made on another instance" in {
      val (here, there) = (new Instance(), new Instance())
      val s             = seed()
      await(write(here, s, rows(2)))
      distinct(here, s) shouldBe 2
      await(write(there, s, rows(4)))
      distinct(here, s) shouldBe 4
    }

    "not keep an answer past a write that happened while it was counted" in {
      val s                                   = seed()
      val writer                              = new Instance()
      var interrupt: () => Future[Unit]       = () => Future.unit
      val repo                                = new Instance(() => interrupt())
      await(write(writer, s, rows(2)))
      interrupt = () => write(writer, s, rows(6)).map(_ => ())
      distinct(repo, s) shouldBe 2
      interrupt = () => Future.unit
      distinct(repo, s) shouldBe 6
    }

    "be remembered for rows saved before there were versions" in {
      val repo = new Instance()
      val s    = seed()
      await(db.run(rawRows(s, 3)))
      version(s) shouldBe None
      Seq(distinct(repo, s), distinct(repo, s)) shouldBe Seq(3, 3)
      repo.scans.get shouldBe 1
    }

    "be worked out again when rows are replaced without a new version (the previous release)" in {
      val repo = new Instance()
      val s    = seed()
      await(write(repo, s, rows(2)))
      distinct(repo, s) shouldBe 2
      await(db.run(sqlu"DELETE FROM node_snapshots WHERE pipeline_id = ${s.pipeline}".andThen(rawRows(s, 7)).transactionally))
      distinct(repo, s) shouldBe 7
    }

    "not survive the rows being removed when the node's last Output is deleted" in {
      val repo = new Instance()
      val s    = seed()
      await(write(repo, s, rows(2)))
      distinct(repo, s) shouldBe 2
      await(db.run(sqlu"DELETE FROM outputs WHERE id = ${s.output}")) // V174 removes the node's rows
      await(db.run(sqlu"""INSERT INTO outputs (id, pipeline_id, root_id, owner_id, name, kind)
                          SELECT ${s.output}, id, ${s.root}, owner_id, 't', 'table' FROM pipelines WHERE id = ${s.pipeline}"""))
      distinct(repo, s) shouldBe 0
    }

    "be counted once by reads that arrive together" in {
      val gate = Promise[Unit]()
      val repo = new Instance(() => gate.future)
      val s    = seed()
      await(write(new Instance(), s, rows(2)))
      val three = Future.sequence(Vector.fill(3)(repo.distinctValueCountCapped(s.pipeline, None, Some(s.root), "team", 51)))
      Thread.sleep(500) // all three have asked; the one count waits at the gate
      gate.success(())
      await(three) shouldBe Vector(2, 2, 2)
      repo.scans.get shouldBe 1
    }

    "not keep a count that failed" in {
      var fail = true
      val repo = new Instance(() => if (fail) Future.failed(new IllegalStateException("boom")) else Future.unit)
      val s    = seed()
      await(write(new Instance(), s, rows(2)))
      an[IllegalStateException] shouldBe thrownBy(distinct(repo, s))
      fail = false
      distinct(repo, s) shouldBe 2
    }

    "not be remembered at all for a call that names no node, which has no mark to compare" in {
      val repo = new Instance()
      val s    = seed()
      await(write(repo, s, rows(2)))
      (1 to 2).foreach(_ => await(repo.distinctValueCountCapped(s.pipeline, None, None, "team", 51)) shouldBe 2)
      repo.scans.get shouldBe 2
    }

    "lose its version row with its pipeline" in {
      val repo = new Instance()
      val s    = seed()
      await(write(repo, s, rows(2)))
      await(db.run(sqlu"DELETE FROM node_snapshots WHERE pipeline_id = ${s.pipeline}".andThen(sqlu"DELETE FROM pipelines WHERE id = ${s.pipeline}")))
      version(s) shouldBe None
    }

    "keep at most its bound of answers, dropping the oldest first" in {
      val held  = new RememberedCounts[Int, Int](max = 3)
      val ran   = new AtomicInteger(0)
      def ask(key: Int) = await(held(key, 0)(Future.successful(ran.incrementAndGet())))
      (1 to 4).foreach(ask)
      ran.get shouldBe 4
      ask(4); ask(2)
      ran.get shouldBe 4
      ask(1)
      ran.get shouldBe 5
    }
  }

  "the size of a saved table" should {
    "be its highest row index plus one, per node" in {
      val repo           = new Instance()
      val a, b, c, empty = seed()
      Seq(a -> 9999, b -> 10000, c -> 50000).foreach { case (s, n) => await(db.run(rawRows(s, 2, n))) }
      val nodes = await(repo.outputNodes(Set(a.output, b.output, c.output, empty.output, "no-such-output")))
      nodes.keySet shouldBe Set(a.output, b.output, c.output, empty.output)
      nodes(a.output) shouldBe SnapshotNode(a.pipeline, None, Some(a.root))
      val sizes = await(repo.savedRowCounts(nodes.values.toSet))
      Seq(a, b, c, empty).map(s => sizes.getOrElse(nodes(s.output), 0L)) shouldBe Seq(9999L, 10000L, 50000L, 0L)
    }
  }
}
