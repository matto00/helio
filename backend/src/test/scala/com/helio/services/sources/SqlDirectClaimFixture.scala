package com.helio.services.sources

import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.domain.connectors.{ClaimBudget, RowsHold, SqlRowsClaim, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model._
import com.helio.api.protocols.sources.DataSourceConfigCodec
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRootRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, ResourceType => AclResourceType}
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.services.patchsets.PatchSetPreviewService
import com.helio.services.pipelines.{PipelineProposalService, PipelineRunService, PipelineService}
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, Suite}
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.net.InetAddress
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** HEL-2000: the shared stack of the direct-SQL-caller specs: embedded PostgreSQL, a real service stack whose `SourceService` is built with an INJECTED
 *  [[SqlRowsClaim]] (a small pool held full and a short budget), and the counting seam of design D6. Every read in these specs reads the same embedded
 *  PostgreSQL the stack persists to (`localhost`, admitted by the egress seam), so a read that is NOT stopped by its claim connects and succeeds, which is
 *  what makes each spec red without the claim. */
trait SqlDirectClaimFixture extends BeforeAndAfterAll { this: Suite =>

  protected implicit val claimSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "sql-direct-claim")
  protected implicit val claimEc: ExecutionContext         = ExecutionContext.global

  protected var pg: EmbeddedPostgres               = _
  protected var db: JdbcBackend.Database           = _
  protected var dataSourceRepo: DataSourceRepository = _
  private var ctx: DbContext                       = _
  private var connectorRepo: ConnectorRepository   = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db             = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    ctx            = new DbContext(db, db)
    dataSourceRepo = new DataSourceRepository(ctx)
    connectorRepo  = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider())))
  }

  override def afterAll(): Unit = {
    db.close(); pg.close(); claimSystem.terminate(); super.afterAll()
  }

  protected val KiB: Long = 1024L

  protected def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  /** The egress seam: counts every host resolution (create-time validation, the connect-time check, the pooled path's own), admits `localhost` only. */
  protected final class Resolves {
    val count = new AtomicInteger(0)
    val resolve: String => Try[Array[InetAddress]] = h => { count.incrementAndGet(); ContentSourceSupport.defaultResolveHost(h) }
    def reset(): Unit = count.set(0)
  }
  protected val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  /** A pool of `Capacity` bytes held FULL by a filler unit: every claim waits. `release()` hands it back. */
  protected final class FullPool {
    val pool: WeightedReadPool = new WeightedReadPool(64 * KiB)
    private val filler          = new RowsHold(pool, ClaimBudget.perClaim(30.seconds))
    require(Await.result(filler.claim(64 * KiB), 5.seconds), "the filler could not take the pool")
    def claim(wait: FiniteDuration = 1.second): SqlRowsClaim = SqlRowsClaim(pool, () => ClaimBudget.requestDeadline(wait))
    def release(): Unit = filler.close()
  }

  /** The full stack over an injected claim and a counting resolve seam. */
  protected final class Stack(claim: SqlRowsClaim, val resolves: Resolves) {
    val fs                     = new LocalFileSystem(Paths.get("/"))
    val rest                   = new RestApiConnectorDriver(fetchOverride = Some(_ => Future.successful(Left("no HTTP"))))
    val sourceService          = new SourceService(dataSourceRepo, rest, connectorRepo = connectorRepo, sqlResolveHost = resolves.resolve, sqlIsBlocked = admitLocalhost, sqlRowsClaim = claim)
    val dataSourceService      = new DataSourceService(dataSourceRepo, fs, connectorRepo = connectorRepo)
    private val outputRepo     = new OutputRepository(ctx)
    private val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)
    private val stepRepo       = new PipelineStepRepository(ctx)
    val pipelineService        = new PipelineService(pipelineRepo, stepRepo, dataSourceRepo, outputRepo = outputRepo, pipelineRootRepo = new PipelineRootRepository(ctx), sourceService = sourceService, dataSourceService = dataSourceService)
    private val runService     = new PipelineRunService(pipelineRepo, stepRepo, dataSourceRepo, new PipelineRunRepository(ctx), new PipelineRunCache, registry = null, fs, outputRepo = outputRepo, nodeSnapshotRepo = new NodeSnapshotRepository(ctx))
    val proposalService        = new PipelineProposalService(sourceService, dataSourceService, pipelineService, runService, dataSourceRepo, outputRepo, SourceFetchBudget.default())

    /** The patch-set preview, over the same seamed `SourceService` (its resolver reads an inline SQL root through `dryRunSqlSchema`). */
    lazy val previewService: PatchSetPreviewService = {
      val registry = new ResourceTypeRegistry(AclResourceType("pipeline", id => pipelineRepo.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value))))
      new PatchSetPreviewService(
        new PanelRepository(ctx), new DashboardRepository(ctx), dataSourceRepo, pipelineRepo, stepRepo,
        new AccessCheckerImpl(new ResourcePermissionRepository(ctx), registry), outputRepo, sourceService, SourceFetchBudget.default()
      )
    }
  }

  protected def stack(claim: SqlRowsClaim): Stack = new Stack(claim, new Resolves)

  protected def newUser(): AuthenticatedUser = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"hel2000-$id@example.test"}, now())"""))
    AuthenticatedUser(UserId(id))
  }

  protected val Query = "select g from generate_series(1, 3) g order by g"

  protected def sqlPayload(query: String = Query): SqlSourceConfigPayload =
    SqlTestTls.insecure(SqlSourceConfigPayload("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", query, None))

  /** A stored `sql` source owned by `user`. */
  protected def seedSql(user: AuthenticatedUser, query: String = Query): DataSourceId = {
    val id  = UUID.randomUUID().toString
    val cfg = DataSourceConfigCodec.encodeSql(SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", query, None)))
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, ${s"sql-$id"}, 'sql', $cfg, ${user.id.value}::uuid, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')"""))
    DataSourceId(id)
  }

  protected def sourceCount(user: AuthenticatedUser): Int =
    await(db.run(sql"SELECT count(*) FROM data_sources WHERE owner_id = ${user.id.value}::uuid".as[Int].head))

  protected val BusyMessage: String = SourceReadLimits.SourceRowsBusyMessage
}
