package com.helio.infrastructure.persistence

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

trait V98PipelineRootsMigrationSupport extends BeforeAndAfterEach { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database = _

  protected val ownerId  = UUID.randomUUID().toString
  protected val granteeId = UUID.randomUUID().toString

  override def beforeEach(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val jdbcUrl = embeddedPostgres.getJdbcUrl("postgres", "postgres")

    // Migrate to V97 (everything up to, but not including, V98) as superuser, then seed a
    // realistic-shaped pre-V98 fixture: two pipelines (one with a two-step trunk, so there is a
    // real non-root step to prove byte-identical passthrough against), plus the two unrebindable
    // populations task 3.5a requires (an orphan node_snapshots row and a pipeline_id-NULL
    // binary_refs row) seeded BEFORE V98 runs, exactly like a real pre-migration database would
    // carry them.
    Flyway
      .configure()
      .dataSource(jdbcUrl, "postgres", "postgres")
      .locations("classpath:db/migration")
      .target(MigrationVersion.fromVersion("97"))
      .load()
      .migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(5))

    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, 'owner@test.local', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($granteeId::uuid, 'grantee@test.local', now())""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, created_at, updated_at, owner_id)
             VALUES ('ds-1', 'ds-1', 'static', '{}', now(), now(), $ownerId::uuid)""",
      // Seeded at the PRE-V98 (V97) schema shape -- `pipeline_roots` does not exist yet at this
      // migration target, so the source binding is still `pipelines.source_data_source_id`
      // directly (NOT NULL at V97). V98's own backfill (exercised by `migrateToLatest()` in each
      // test below) is what creates `pipeline_roots` from this column, not this fixture.
      sqlu"""INSERT INTO pipelines (id, name, source_data_source_id, created_at, updated_at, owner_id) VALUES ('pipe-1', 'pipe-1', 'ds-1', now(), now(), $ownerId::uuid)""",
      sqlu"""INSERT INTO pipelines (id, name, source_data_source_id, created_at, updated_at, owner_id) VALUES ('pipe-2', 'pipe-2', 'ds-1', now(), now(), $ownerId::uuid)""",
      // pipe-1's trunk: root step (parent_step_id NULL) + one child (parent_step_id set) -- the
      // child is the row task 3.4's byte-identical-passthrough assertion targets.
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, created_at, updated_at, enabled, parent_step_id)
             VALUES ('step-root-1', 'pipe-1', 0, 'filter', '{"field":"x"}', now(), now(), true, NULL)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, created_at, updated_at, enabled, parent_step_id)
             VALUES ('step-child-1', 'pipe-1', 0, 'filter', '{"field":"y"}', now(), now(), true, 'step-root-1')""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, created_at, updated_at, enabled, parent_step_id)
             VALUES ('step-root-2', 'pipe-2', 0, 'filter', '{"field":"z"}', now(), now(), true, NULL)""",
      // Task 3.5a fixture (a): a node_snapshots row keyed to a pipeline_id that matches NO real
      // pipeline -- the "orphan, nothing ever deletes it" population.
      sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data)
             VALUES ('nonexistent-pipeline', NULL, 0, '{}'::jsonb)""",
      // Task 3.5a fixture (b): a binary_refs row with pipeline_id IS NULL -- the "never rekeyed,
      // owning data_type had no pipeline" population.
      sqlu"""INSERT INTO binary_refs (id, row_index, field_name, storage_key, mime_type, filename, size_bytes, pipeline_id, node_step_id)
             VALUES ('ref-orphan', 0, 'f', 'k', 'text/plain', 'f.txt', 1, NULL, NULL)"""
    )))
  }

  override def afterEach(): Unit = {
    db.close()
    embeddedPostgres.close()
  }

  /** Runs V98 (and nothing beyond it in this classpath — V98 is latest as of this cycle). */
  protected def migrateToLatest(): Unit = {
    val jdbcUrl = embeddedPostgres.getJdbcUrl("postgres", "postgres")
    Flyway
      .configure()
      .dataSource(jdbcUrl, "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
  }
}
