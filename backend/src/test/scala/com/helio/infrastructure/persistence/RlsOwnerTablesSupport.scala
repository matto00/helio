package com.helio.infrastructure.persistence

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.TempDirectorySupport

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.agents.{AgentMemoryRepository, AgentPreferencesRepository}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, ImageUploadRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.DataSourceService
import com.helio.domain.model._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

trait RlsOwnerTablesSupport extends BeforeAndAfterAll with TempDirectorySupport { this: AnyWordSpec with Matchers =>


  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var privilegedDb: JdbcBackend.Database = _   // postgres superuser
  protected var appDb:        JdbcBackend.Database = _   // helio_app_test (non-superuser)
  protected var ctx: DbContext = _
  protected var imageUploadRepo: ImageUploadRepository = _   // HEL-246
  protected var agentPreferencesRepo: AgentPreferencesRepository = _   // HEL-472 (420-A)
  protected var agentMemoryRepo: AgentMemoryRepository = _   // HEL-478 (420-B)

  /** Two synthetic owner UUIDs whose rows must never bleed across user contexts. */
  protected val ownerA = UserId(UUID.randomUUID().toString)
  protected val ownerB = UserId(UUID.randomUUID().toString)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    // Run Flyway as postgres superuser — creates helio_privileged + RLS policies.
    val superDs   = embeddedPostgres.getPostgresDatabase
    val superJdbc = embeddedPostgres.getJdbcUrl("postgres", "postgres")
    Flyway
      .configure()
      .dataSource(superJdbc, "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    import com.zaxxer.hikari.{HikariConfig, HikariDataSource}

    // Privileged pool — postgres superuser switches to helio_privileged (BYPASSRLS).
    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs)
    privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

    // Create helio_app_test: a NOLOGIN, non-BYPASSRLS role the app pool will SET ROLE into.
    // Also grant helio_privileged the table-level access it needs for withSystemContext.
    // We do this via a direct JDBC connection to the superuser before HikariCP pools start.
    val superConn = superDs.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute(
        """DO $$ BEGIN
          |  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'helio_app_test') THEN
          |    CREATE ROLE helio_app_test NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN;
          |  END IF;
          |END $$""".stripMargin
      )
      // Allow postgres (the login user) to SET ROLE helio_app_test.
      stmt.execute("GRANT helio_app_test TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      // helio_privileged also needs explicit table access since SET ROLE drops postgres superuser privs.
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.close()
    } finally {
      superConn.close()
    }

    // App pool — connects as postgres but immediately sets ROLE helio_app_test.
    // helio_app_test is NOT BYPASSRLS, so the V35 policies are evaluated.
    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs)
    appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx = new DbContext(appDb, privilegedDb)
    imageUploadRepo = new ImageUploadRepository(ctx)
    agentPreferencesRepo = new AgentPreferencesRepository(ctx)
    agentMemoryRepo = new AgentMemoryRepository(ctx)

    // Seed user rows so pipelines.owner_id FK references are satisfied.
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${ownerA.value}::uuid, ${s"${ownerA.value}@test.local"}, now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${ownerB.value}::uuid, ${s"${ownerB.value}@test.local"}, now())
             ON CONFLICT DO NOTHING"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close()
    privilegedDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** Truncate all tables touched by this spec between tests.  Uses the
   *  privileged pool so RLS does not interfere with the cleanup. */
  protected def cleanDb(): Unit =
    await(ctx.withSystemContext(
      sqlu"TRUNCATE TABLE data_sources, pipeline_steps, pipeline_runs, pipelines, image_uploads, agent_preferences, agent_memory CASCADE"
    ))

  // ── Helper: seed via withSystemContext (BYPASSRLS) so setup is never ──────
  // ── gated by RLS.                                                     ──────

  /** Seed a data_source row via the privileged pool and return its UUID string. */
  protected def seedSource(ownerId: UserId): String = {
    val id   = UUID.randomUUID().toString
    val name = s"src-${ownerId.value.take(8)}"
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id::uuid, $name, 'csv', '{"path":"csv/test.csv"}'::jsonb,
                     ${ownerId.value}::uuid, now(), now())"""
    ))
    id
  }
  // HEL-1076 tasks.md 4.2 / skeptic-final-1.md CR2: exercise create/refresh + the validation
  // reject path under the non-superuser `helio` role (RLS), not just local/CI superuser.
  // `DataSourceRepository`'s `insertDatasetSource`/`replaceDatasetRows` call
  // `ctx.withUserContext(user.id.value)`, and this spec's `ctx` wires `withUserContext` to
  // `appDb` (the non-superuser `helio_app_test` role) -- so a `DataSourceService` built on
  // `new DataSourceRepository(ctx)` genuinely runs its writes as that role, not as the
  // `postgres` superuser. `typedSystem`/`fileSystem` are shared by every test in this
  // describe-block via `beforeEach`-style local construction per test (kept local, not a
  // suite-wide fixture, so each test's temp dir/actor system is independent).
  def newDatasetService(): (DataSourceRepository, DataSourceService, ActorSystem[Nothing]) = {
    val repo = new DataSourceRepository(ctx)
    val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "hel1076-rls-spec")
    implicit val sys: ActorSystem[Nothing] = typedSystem
    implicit val mat: Materializer = SystemMaterializer(typedSystem).materializer
    val fileSystem = new LocalFileSystem(newTempDir("hel1076-rls"))
    (repo, new DataSourceService(repo, fileSystem), typedSystem)
  }
}
