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
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2276 D13 for rows saved on a STEP. Each query of the version, the mark and the size has one branch per node kind;
 *  `NodeSnapshotVersionsSpec` covers the root one. */
class NodeSnapshotStepVersionsSpec extends AnyWordSpec with Matchers with OptionValues with BeforeAndAfterAll {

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

  private final case class Seeded(pipeline: String, step: String, output: String)

  private def seed(): Seeded = {
    val user, source, pipeline, root, step, output = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"INSERT INTO users (id, email, created_at) VALUES ($user::uuid, ${s"$user@helio.test"}, now())",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($source, 's', 'dataset', '{}', $user::uuid, now(), now())""",
      sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipeline, 'p', $user::uuid, now(), now())",
      sqlu"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($root, $pipeline, $source, 0)",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, root_id)
             VALUES ($step, $pipeline, 0, 'limit', '{"count":100}', $root)""",
      sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind)
             VALUES ($output, $pipeline, $step, $user::uuid, 't', 'table')"""
    )))
    Seeded(pipeline, step, output)
  }

  private def write(repo: NodeSnapshotRepository, s: Seeded, distinct: Int, n: Int = 20) =
    await(repo.replaceForOutputs(s.pipeline, Some(s.step), (0 until n).map(i => JsObject("team" -> JsString(s"t${i % distinct}"))), None, guard = None))

  private def distinct(repo: NodeSnapshotRepository, s: Seeded): Int =
    await(repo.distinctValueCountCapped(s.pipeline, Some(s.step), None, "team", 51))

  "rows saved on a step" should {
    "get a new version with every write, and a fresh filter check after a rewrite" in {
      val repo = new NodeSnapshotRepository(new DbContext(db, db))
      val s    = seed()
      def version = await(db.run(
        sql"SELECT version::text FROM node_snapshot_versions WHERE pipeline_id = ${s.pipeline} AND node_step_id = ${s.step}".as[String].headOption))
      write(repo, s, 2)
      val first = version.value
      distinct(repo, s) shouldBe 2
      write(repo, s, 5)
      version.value should not be first
      distinct(repo, s) shouldBe 5
    }

    "have a fresh filter check when one row changes in place with a new version" in {
      val repo = new NodeSnapshotRepository(new DbContext(db, db))
      val s    = seed()
      write(repo, s, 2)
      distinct(repo, s) shouldBe 2
      await(db.run(sqlu"""UPDATE node_snapshots SET data = '{"team":"brand-new"}' WHERE pipeline_id = ${s.pipeline} AND row_index = 3"""
        .andThen(NodeSnapshotVersions.raise(s.pipeline, Some(s.step), None)).transactionally))
      distinct(repo, s) shouldBe 3
    }

    "be weighed by their own number" in {
      val repo = new NodeSnapshotRepository(new DbContext(db, db))
      val s    = seed()
      write(repo, s, 2, n = 250)
      val nodes = await(repo.outputNodes(Set(s.output)))
      nodes shouldBe Map(s.output -> SnapshotNode(s.pipeline, Some(s.step), None))
      await(repo.savedRowCounts(nodes.values.toSet)) shouldBe Map(nodes(s.output) -> 250L)
    }
  }
}
