package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{CountingDataSource, StatementLog}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2091: `distinctValueCountsCapped` (ONE statement for many keys) returns, for every key, exactly what
 *  `distinctValueCountCapped` (one statement per key) returns, for each of the three node cases (step, root, neither),
 *  a node with no rows (0), a column of only NULLs (0), a column over the cap (cap + 1), duplicated keys (deduplicated,
 *  one statement), two roots of one pipeline (the root id isolates them), and a column name that is bound, never interpolated. */
class NodeSnapshotCardinalityBatchSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private var pg: EmbeddedPostgres              = _
  private var db: JdbcBackend.Database          = _
  private var repo: NodeSnapshotRepository      = _
  private val count = new AtomicInteger(0)
  private val log   = new StatementLog

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db = JdbcBackend.Database.forDataSource(CountingDataSource.wrap(pg.getPostgresDatabase, count, log, "priv"), Some(10))
    repo = new NodeSnapshotRepository(new DbContext(db, db))
    seedAll()
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private val Cap = 51

  private val pipe = UUID.randomUUID().toString
  private val step = UUID.randomUUID().toString
  private val rootA = UUID.randomUUID().toString
  private val rootB = UUID.randomUUID().toString
  private val emptyPipe = UUID.randomUUID().toString

  private def seedAll(): Unit = {
    // step node: team 2 distinct, many 60 distinct
    await(db.run(
      sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data, root_id)
             SELECT $pipe, $step, i, jsonb_build_object('team', 's' || (i % 2), 'many', 'n' || i, 'nulls', NULL), NULL
             FROM generate_series(0, 59) AS i"""
    ))
    // root A of the pipeline: team 3 distinct
    await(db.run(
      sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data, root_id)
             SELECT $pipe, NULL, i, jsonb_build_object('team', 'a' || (i % 3), 'nulls', NULL), $rootA
             FROM generate_series(0, 8) AS i"""
    ))
    // root B of the SAME pipeline: team 1 distinct value
    await(db.run(
      sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data, root_id)
             SELECT $pipe, NULL, i, jsonb_build_object('team', 'b'), $rootB FROM generate_series(0, 4) AS i"""
    ))
  }

  private def keys: Vector[CardinalityKey] = Vector(
    CardinalityKey(pipe, Some(step), None, "team"),          // step node, 2
    CardinalityKey(pipe, Some(step), None, "many"),          // step node over the cap
    CardinalityKey(pipe, Some(step), None, "nulls"),         // nulls only: 0
    CardinalityKey(pipe, Some(step), None, "absent"),        // column absent: 0
    CardinalityKey(pipe, None, Some(rootA), "team"),         // root A: 3
    CardinalityKey(pipe, None, Some(rootB), "team"),         // root B: 1 (root id isolates the roots)
    CardinalityKey(pipe, None, Some(rootA), "nulls"),        // nulls only: 0
    CardinalityKey(pipe, None, None, "team"),                // neither: every root-node row of the pipeline (a, b values: 4)
    CardinalityKey(emptyPipe, None, Some(emptyPipe), "team"),// node with no rows: 0
    CardinalityKey(pipe, Some(step), None, "te'am\"; DROP TABLE node_snapshots; --") // bound, never interpolated: 0
  )

  "distinctValueCountsCapped" should {
    "return, for every key, exactly what distinctValueCountCapped returns, in ONE statement" in {
      val single = keys.map(k => k -> await(repo.distinctValueCountCapped(k.pipelineId, k.nodeStepId, k.explicitRootId, k.column, Cap))).toMap
      count.set(0); log.clear()
      val batch = await(repo.distinctValueCountsCapped(keys, Cap))
      count.get() shouldBe 1
      batch shouldBe single
      // the values themselves, so a shared bug cannot make the two agree on a wrong answer
      batch(CardinalityKey(pipe, Some(step), None, "team")) shouldBe 2
      batch(CardinalityKey(pipe, Some(step), None, "many")) shouldBe Cap
      batch(CardinalityKey(pipe, Some(step), None, "nulls")) shouldBe 0
      batch(CardinalityKey(pipe, Some(step), None, "absent")) shouldBe 0
      batch(CardinalityKey(pipe, None, Some(rootA), "team")) shouldBe 3
      batch(CardinalityKey(pipe, None, Some(rootB), "team")) shouldBe 1
      batch(CardinalityKey(pipe, None, Some(rootA), "nulls")) shouldBe 0
      batch(CardinalityKey(pipe, None, None, "team")) shouldBe 4
      batch(CardinalityKey(emptyPipe, None, Some(emptyPipe), "team")) shouldBe 0
    }

    "deduplicate repeated keys and still use one statement" in {
      val k = CardinalityKey(pipe, Some(step), None, "team")
      count.set(0)
      val batch = await(repo.distinctValueCountsCapped(Vector.fill(5)(k), Cap))
      batch shouldBe Map(k -> 2)
      count.get() shouldBe 1
    }

    "honour the cap it is given" in {
      val k = CardinalityKey(pipe, Some(step), None, "many")
      await(repo.distinctValueCountsCapped(Vector(k), 5)) shouldBe Map(k -> 5)
      await(repo.distinctValueCountsCapped(Vector(k), 60)) shouldBe Map(k -> 60)
    }

    "run no statement and return an empty map for no keys" in {
      count.set(0)
      await(repo.distinctValueCountsCapped(Vector.empty, Cap)) shouldBe Map.empty
      count.get() shouldBe 0
    }
  }
}
