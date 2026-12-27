package com.helio.testsupport

import com.helio.api.JsonProtocols
import com.helio.api.http.{AccessCheckerImpl, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.api.routes.pipelines.{OutputRoutes, PipelineDraftRoutes, PipelineRoutes, PipelineRunHistoryRoutes, PipelineRunStatusRoutes, PipelineRunSubmitRoutes, PipelineStepRoutes}
import com.helio.api.routes.sources.{DataSourcePreviewRoutes, DataSourceRoutes}
import com.helio.domain.connectors.{BigQueryConnectorDriver, BigQueryStub, RestApiConnectorDriver, ServiceAccountKey}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.util.SystemClock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, ResourcePermissionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.patchsets.PatchSetApplicationRepository
import com.helio.infrastructure.persistence.pipelines._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.pipelines.{AutoRunTriggerService, OutputService, PipelineRunService, PipelineSchedulerService, PipelineService}
import com.helio.services.pipelines.draft.DraftSaveService
import com.helio.services.sources.{DataSourceService, SourceSampleService}
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives.{concat, pathPrefix}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.apache.pekko.stream.scaladsl.Sink
import org.flywaydb.core.Flyway
import org.scalatest.Suite
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.{Base64, UUID}
import scala.collection.concurrent.TrieMap
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-2288: the pipeline editor's routes over services whose BigQuery driver reads the loopback stub, so every read of a billed source is
 *  counted. The routes and services are the production classes; only the driver's address and token are replaced (`ApiRoutes` has no seam
 *  for them, and its own driver would sign in to Google). One owner, one embedded Postgres, the flag on. */
trait BilledReadsFixture extends BigQueryStub with JsonProtocols { this: Suite =>

  private var pg: EmbeddedPostgres     = _
  protected var db: JdbcBackend.Database = _

  protected val ownerId: UserId             = UserId(UUID.randomUUID().toString)
  protected val owner: AuthenticatedUser    = AuthenticatedUser(ownerId)
  protected val restCalls: AtomicInteger    = new AtomicInteger()
  private val backfills                     = TrieMap.empty[String, Future[Unit]]

  private var sourceRepo: DataSourceRepository          = _
  private var credentialRepo: ConnectorCredentialRepository = _
  private var debounceRepo: PipelineAutoRunDebounceRepository = _
  private var runRepo: PipelineRunRepository            = _
  private var scheduler: PipelineSchedulerService       = _
  private var handler: HttpRequest => Future[HttpResponse] = _

  private implicit lazy val mat: Materializer = SystemMaterializer(bqSystem).materializer

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, ownerId)
    wire()
    script = s =>
      if (s.isDryRun) dryRun(Some("SELECT"), 10)
      else jsonOk(s"""{"jobComplete":true,"jobReference":{"jobId":"j1"},"schema":${schemaOf(field("name", "STRING"))},"rows":${rowsOf(rowOf(Some("alice")))},"totalRows":"1"}""")
  }

  override def afterAll(): Unit = {
    db.close(); pg.close(); super.afterAll()
  }

  private def wire(): Unit = {
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val secrets = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2288")))
    credentialRepo = new ConnectorCredentialRepository(ctx, secrets)
    sourceRepo     = new DataSourceRepository(ctx)
    val resolveHost = (_: String) => Success(Array(InetAddress.getByName("127.0.0.1")))
    val driver = new BigQueryConnectorDriver(credentialRepo, resolveHost, (_, _) => false, ownerGate = _ => Future.successful(Some(true)))(bqSystem) {
      override protected def apiBase: String = apiBaseUrl
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    val rest = new RestApiConnectorDriver(Some { _ =>
      restCalls.incrementAndGet()
      Future.successful(Right(JsArray(JsObject("name" -> JsString("alice")))))
    })
    val fs          = new LocalFileSystem(Paths.get("/"))
    val pipelines   = new PipelineRepository(ctx, sourceRepo)
    val steps       = new PipelineStepRepository(ctx)
    val roots       = new PipelineRootRepository(ctx)
    val outputs     = new OutputRepository(ctx)
    val snapshots   = new NodeSnapshotRepository(ctx)
    val panels      = new PanelRepository(ctx)
    val dashboards  = new DashboardRepository(ctx)
    val permissions = new ResourcePermissionRepository(ctx)
    runRepo      = new PipelineRunRepository(ctx)
    debounceRepo = new PipelineAutoRunDebounceRepository(ctx)

    val runs = new PipelineRunService(
      pipelines, steps, sourceRepo, runRepo, new PipelineRunCache(), registry = null, fs, connector = rest,
      outputRepo = outputs, nodeSnapshotRepo = snapshots, bigQuery = driver, autoRunDebounceRepo = debounceRepo
    )
    val trigger     = new AutoRunTriggerService(roots, pipelines, steps, sourceRepo, debounceRepo, debounceSeconds = 0L)
    val sources     = new DataSourceService(sourceRepo, fs, autoRunTriggerService = trigger)(bqEc, mat, bqSystem)
    val sample      = new SourceSampleService(sourceRepo, fs, rest, bqSystem, resolveHost, (_, _) => false, pipelines, steps, bigQuery = driver)
    scheduler = new PipelineSchedulerService(
      new PipelineScheduleRepository(ctx), pipelines, steps, runRepo, runs, SystemClock,
      autoRunDebounceRepo = debounceRepo, autoRunTriggerService = trigger, staleClaimAfterSeconds = 300L
    )

    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard",   id => dashboards.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("panel",       id => panels.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("data-source", id => sourceRepo.findByIdInternal(DataSourceId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("pipeline",    id => pipelines.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value)))
    )
    val outputService = new OutputService(
      outputs, panels, new AccessCheckerImpl(permissions, registry), pipelineRunRepo = runRepo, nodeSnapshotRepo = snapshots,
      pipelineRunService = runs, pipelineRootRepo = roots,
      backfillObserver = (id, done) => { backfills.put(id.value, done); () }
    )
    val pipelineService = new PipelineService(pipelines, steps, sourceRepo, rest, outputRepo = outputs, pipelineRootRepo = roots, dataSourceService = sources)
    val draftSave = new DraftSaveService(
      pipelines, steps, outputs, panels, sourceRepo, roots, new PatchSetApplicationRepository(ctx), new AuditEventRepository(ctx), runs
    )

    val routes: Route = pathPrefix("api") {
      concat(
        new PipelineDraftRoutes(draftSave, owner).routes,
        new PipelineRunSubmitRoutes(runs, owner).routes,
        new PipelineRunStatusRoutes(runs, owner).routes,
        new PipelineRunHistoryRoutes(runs, owner).routes,
        new OutputRoutes(outputService, owner).routes,
        new PipelineStepRoutes(pipelineService, owner).routes,
        new PipelineRoutes(pipelineService, owner, Some(draftSave)).routes,
        new DataSourcePreviewRoutes(sources, owner, sampleService = sample)(bqSystem).routes,
        new DataSourceRoutes(sources, owner)(bqSystem).routes
      )
    }
    handler = Route.toFunction(routes)(bqSystem.classicSystem)
  }

  protected def await[A](f: Future[A]): A = Await.result(f, 30.seconds)

  protected def send(method: HttpMethod, uri: String, body: Option[JsValue] = None): (Int, String) = {
    val entity  = body.fold(HttpEntity.Empty: RequestEntity)(b => HttpEntity(ContentTypes.`application/json`, b.compactPrint))
    val request = HttpRequest(method, uri, entity = entity)
    await(handler(request).flatMap { response =>
      response.entity.dataBytes.runWith(Sink.fold("")(_ + _.utf8String)).map(response.status.intValue() -> _)
    })
  }

  protected def sendOk(method: HttpMethod, uri: String, body: Option[JsValue] = None): JsValue = {
    val (status, text) = send(method, uri, body)
    require(status < 300, s"${method.value} $uri answered $status: $text")
    if (text.isEmpty) JsObject.empty else text.parseJson
  }

  protected def idOf(json: JsValue): String = json.asJsObject.fields("id").asInstanceOf[JsString].value

  /** Wait for the background backfill of one Output create. */
  protected def awaitBackfill(outputId: String): Unit = await(backfills.getOrElse(outputId, sys.error(s"no backfill for $outputId")))

  /** Forget what the stub saw, so the next count belongs to one request. */
  protected def resetReads(): Unit = { seen.clear(); restCalls.set(0) }

  /** Billable reads of the stubbed BigQuery source since [[resetReads]] (a dry run is free). */
  protected def billedReads: Int = realQueries.size

  protected def bigQuerySource(name: String): String = {
    val sid = DataSourceId(UUID.randomUUID().toString)
    await(sourceRepo.insertWithCredential(owner, credentialRepo, validKeyJson, sid) { cid =>
      val now = Instant.now()
      BigQuerySource(sid, name, ownerId, now, now, BigQuerySourceConfig("my-project", None, None, Some("SELECT name FROM ds.t"), None, None, cid, "sa@my-project.iam.gserviceaccount.com"))
    })
    sid.value
  }

  protected def datasetSource(name: String): String = {
    val now      = Instant.now()
    val source   = DatasetSource(DataSourceId(UUID.randomUUID().toString), name, ownerId, now, now)
    val declared = Vector(DatasetFieldDeclaration("name", DataFieldType.StringType))
    val schema   = Vector(SchemaField("name", DataFieldType.asString(DataFieldType.StringType)))
    await(sourceRepo.insertDatasetSource(source, declared, Vector(Vector(JsString("alice"))), schema, owner))
    source.id.value
  }

  protected def restSource(name: String): String = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                        VALUES ($id, $name, 'rest_api', '{"url":"https://billed-reads.test/ok"}', ${ownerId.value}::uuid, now(), now())"""))
    id
  }

  /** One dataset-write auto-run pass: the scheduler claims what is due, then the runs it started finish. Returns how many runs there are. */
  protected def fireAutoRuns(pipelineId: String): Int = {
    await(scheduler.tick())
    val deadline = System.nanoTime() + 10.seconds.toNanos
    while (await(runRepo.hasActiveRunInternal(PipelineId(pipelineId))) && System.nanoTime() < deadline) Thread.sleep(20)
    runCount(pipelineId)
  }

  protected def runCount(pipelineId: String): Int =
    await(db.run(sql"SELECT count(*) FROM pipeline_runs WHERE pipeline_id = $pipelineId".as[Int].head))

  protected def pendingAutoRun(pipelineId: String): Boolean =
    await(db.run(sql"SELECT count(*) FROM pipeline_auto_run_debounce WHERE pipeline_id = $pipelineId".as[Int].head)) > 0
}
