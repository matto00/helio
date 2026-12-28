package com.helio.services.pipelines

import com.helio.domain.engine.{InProcessExecutionBackend, InProcessPipelineEngine, NodeKey, PipelineExecutionBackend, PipelineExecutionOutcome}
import com.helio.domain.model._
import com.helio.domain.steps.{AssertConfig, AssertRule, UpsertMode, UpsertSourceConfig, UpsertTarget}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunGuardRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.DatasetRowsTestSupport
import com.typesafe.config.ConfigFactory
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** Shared fixtures and DB lifecycle of [[PipelineRunEditorPersistenceSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait PipelineRunEditorPersistenceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var pg: EmbeddedPostgres                  = _
  protected var url: String                           = _
  protected var appDb: JdbcBackend.Database           = _
  protected var privDb: JdbcBackend.Database          = _
  protected var ctx: DbContext                        = _
  protected var pipelineRepo: PipelineRepository      = _
  protected var stepRepo: PipelineStepRepository      = _
  protected var runRepo: PipelineRunRepository        = _
  protected var guardRepo: PipelineRunGuardRepository = _
  protected var dsRepo: DataSourceRepository          = _
  protected var snapRepo: NodeSnapshotRepository      = _
  protected var outRepo: OutputRepository             = _

  protected val owner = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val sc = pg.getPostgresDatabase.getConnection
    try {
      val st = sc.createStatement()
      st.execute("CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
      st.execute("ALTER SCHEMA public OWNER TO helio_migration_test")
      st.execute("GRANT CREATE, USAGE ON SCHEMA public TO helio_migration_test")
      st.execute("CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
      st.execute("GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION")
      st.close()
    } finally sc.close()
    url = pg.getJdbcUrl("helio_migration_test", "postgres")
    Flyway.configure().dataSource(url, "helio_migration_test", "test").locations("classpath:db/migration").load().migrate()
    val full = s"$url${if (url.contains('?')) "&" else "?"}stringtype=unspecified"
    appDb = JdbcBackend.Database.forURL(full, user = "helio_migration_test", password = "test", driver = "org.postgresql.Driver")
    privDb = JdbcBackend.Database.forConfig("privileged", ConfigFactory.parseString(
      s"""privileged { url = "$full", user = "helio_migration_test", password = "test",
         |  driver = "org.postgresql.Driver", connectionInitSql = "SET ROLE helio_privileged",
         |  numThreads = 4, connectionPool = "HikariCP" }""".stripMargin))
    ctx          = new DbContext(appDb, privDb)
    dsRepo       = new DataSourceRepository(ctx)
    stepRepo     = new PipelineStepRepository(ctx)
    pipelineRepo = new PipelineRepository(ctx, dsRepo)
    runRepo      = new PipelineRunRepository(ctx)
    guardRepo    = new PipelineRunGuardRepository(ctx)
    snapRepo     = new NodeSnapshotRepository(ctx)
    outRepo      = new OutputRepository(ctx)
  }

  override def afterAll(): Unit = {
    appDb.close(); privDb.close(); pg.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 30.seconds)
  protected def priv[T](a: slick.dbio.DBIO[T]): T = await(privDb.run(a))

  /** Counts executions, optionally fails or gates the run, and can append a failing `error` assertion so the real
   *  engine's result is turned into a blocked run. Everything else delegates to the real in-process engine. */
  protected final class ScriptedBackend(
      failWith: Option[Throwable] = None,
      gate: Option[Future[Unit]] = None,
      entered: Option[Promise[Unit]] = None
  ) extends PipelineExecutionBackend {
    val executions = new AtomicInteger(0)
    private val fs   = new LocalFileSystem(Paths.get("/"))
    private val real = new InProcessExecutionBackend(new InProcessPipelineEngine(fs), stepRepo)
    override def supportsWriteBack: Boolean = real.supportsWriteBack
    override def execute(
        pipeline: Pipeline,
        roots: Vector[(String, DataSource)],
        steps: Vector[PipelineStep],
        dataSourceRepo: DataSourceRepository,
        assertionSink: AssertionSink,
        truncationSink: TruncationSink,
        retain: Set[NodeKey],
        onNodeProgress: (NodeKey, Long) => Unit,
        writeBackSink: WriteBackSink,
        ownerUserId: Option[String]
    )(implicit ec: ExecutionContext): Future[PipelineExecutionOutcome] = {
      executions.incrementAndGet()
      entered.foreach(_.trySuccess(()))
      val waited = gate.getOrElse(Future.unit)
      waited.flatMap { _ =>
        failWith match {
          case Some(ex) => Future.failed(ex)
          case None     => real.execute(pipeline, roots, steps, dataSourceRepo, assertionSink, truncationSink, retain, onNodeProgress, writeBackSink, ownerUserId)
        }
      }
    }
  }

  protected def service(cfg: PipelineRunGuardConfig, backend: PipelineExecutionBackend = null): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, stepRepo, dsRepo, runRepo, new PipelineRunCache(), registry = null,
      new LocalFileSystem(Paths.get("/")),
      outputRepo = outRepo, nodeSnapshotRepo = snapRepo,
      pipelineRunGuardRepo = guardRepo,
      executionBackend = backend,
      guardConfig = cfg
    )

  protected val roomy = PipelineRunGuardConfig(1000, 3600, 1000, 15, 1000)
  protected val passRule  = AssertRule("notNull", Some("name"), JsObject.empty, "error")
  protected val blockRule = AssertRule("rowCountMax", None, JsObject("count" -> JsNumber(1)), "error")

  protected val DefaultOwnerId = "00000000-0000-0000-0000-000000000001"

  protected def seedPipeline(rule: AssertRule = passRule, writeBackColumns: Option[String] = None, ownerId: String = DefaultOwnerId): (PipelineId, Option[String]) = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val pid  = UUID.randomUUID().toString
    val cfg  = """{"columns":[{"name":"name","type":"string"},{"name":"score","type":"double"}],"rows":[["alice",42.0],["bob",37.0]]}"""
    priv(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'ds', 'dataset', '{}', $ownerId::uuid, now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, cfg),
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    ))
    val p = PipelineId(pid)
    val parent0 = stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(p))).lastOption.map(_.id)
    val assertStep = await(stepRepo.insertInternal(p, "assert", AssertConfig(Vector(rule)), true, parent0, explicitRootId = None))
    val targetId = writeBackColumns.map { columns =>
      val tid = UUID.randomUUID().toString
      priv(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($tid, 'ds-target', 'dataset', '{}', '00000000-0000-0000-0000-000000000001', now(), now())""",
        DatasetRowsTestSupport.seedActionsFromRaw(tid, columns)
      ))
      await(stepRepo.insertInternal(p, "upsertsource", UpsertSourceConfig(UpsertTarget.ExistingSource(tid), UpsertMode.Append),
        enabled = true, Some(assertStep.id), explicitRootId = None, actingUserId = owner.id.value))
      tid
    }
    (p, targetId)
  }

  protected def seedPipelineId(rule: AssertRule = passRule): PipelineId = seedPipeline(rule)._1

  protected def seedPipelineOwnedBy(ownerId: String): PipelineId = seedPipeline(ownerId = ownerId)._1

  /** A pipeline of a brand-new owner: the HEL-505 cap counts across every pipeline an owner has, so cap cases must not
   *  share the default owner (rows left `queued` by one case would fill the next one's budget). */
  protected def freshOwnerPipelines(n: Int): (AuthenticatedUser, Vector[PipelineId]) = {
    val ownerId = seedUser()
    (AuthenticatedUser(UserId(ownerId)), Vector.fill(n)(seedPipelineOwnedBy(ownerId)))
  }

  protected def seedUser(): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    priv(sqlu"""INSERT INTO users (id, email, display_name, created_at, updated_at)
                VALUES ($id::uuid, ${"u-" + id + "@test"}, 'U', now(), now())""")
    id
  }

  protected def grant(p: PipelineId, role: String): AuthenticatedUser = {
    import PostgresProfile.api._
    val id = seedUser()
    priv(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                VALUES ('pipeline', ${p.value}, $id::uuid, $role, now())""")
    AuthenticatedUser(UserId(id))
  }

  protected def seedEditor(p: PipelineId): AuthenticatedUser = grant(p, "editor")

  protected final case class RunRow(status: String, rowCount: Option[Int], errorLog: Option[String])
  protected final case class LastRun(status: Option[String], at: Option[String], rowCount: Option[Long], truncated: Option[Boolean])

  protected def runs(p: PipelineId): Vector[RunRow] = {
    import PostgresProfile.api._
    priv(sql"SELECT status, row_count, error_log FROM pipeline_runs WHERE pipeline_id = ${p.value} ORDER BY started_at".as[(String, Option[Int], Option[String])])
      .map(r => RunRow(r._1, r._2, r._3)).toVector
  }
  protected def assertionRows(p: PipelineId): Int = {
    import PostgresProfile.api._
    priv(sql"SELECT COUNT(*) FROM pipeline_run_assertions a JOIN pipeline_runs r ON r.id = a.run_id WHERE r.pipeline_id = ${p.value}".as[Int].head)
  }
  protected def lastRun(p: PipelineId): LastRun = {
    import PostgresProfile.api._
    val r = priv(sql"SELECT last_run_status, last_run_at::text, last_run_row_count, last_run_truncated FROM pipelines WHERE id = ${p.value}".as[(Option[String], Option[String], Option[Long], Option[Boolean])].head)
    LastRun(r._1, r._2, r._3, r._4)
  }
  protected def isTooMany(r: Either[ServiceError, _]): Boolean = r.left.toOption.exists(_.isInstanceOf[ServiceError.TooManyRequests])
}
