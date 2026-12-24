package com.helio.testsupport

import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.RunResultResponse
import com.helio.api.protocols.sources.DataSourceResponse
import com.helio.domain.connectors.{DefaultReadPools, LargeReadGate, RestApiConnectorDriver, RestPagination}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineRunService
import com.helio.services.sources.{ContentSourceSupport, SourceService}
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.{BeforeAndAfterAll, Suite}
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import java.util.concurrent.{ConcurrentHashMap, ConcurrentLinkedQueue}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-1901: a REAL pipeline run (`PipelineRunService.submit`) over paged REST sources served by a local stub, with the real
 *  driver (no `fetchOverride`, which disables paging) and an embedded Postgres. Exposes the two places an early stop is
 *  reported exactly as the routes serialise them: the newest run-history record and the source JSON. */
trait PagingRunHarness extends BeforeAndAfterAll with JsonProtocols { this: Suite =>

  protected implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "paging-run-harness")
  protected implicit val ec: ExecutionContext              = typedSystem.executionContext

  protected val log                                = new ConcurrentLinkedQueue[String]()
  private var binding: Http.ServerBinding          = _
  protected var port: Int                          = _
  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var service: PipelineRunService        = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var driver: RestApiConnectorDriver       = _
  /** HEL-1012: the source service over the same driver, for the preview, infer, test and dry-run read paths. */
  protected var sourceService: SourceService         = _
  /** HEL-2227: the stub connector repository `sourceService` and `driver` use, for a spec that builds its own service over them (a connectorId edit, infer, test or analyze needs a repository). */
  protected var stubConnectorRepo: ConnectorRepository = _

  /** Flipped by a test to make `/toggle` stop clamping (the server fixed its page size). */
  protected val toggleClamps = new AtomicBoolean(true)

  /** HEL-597: `/ratelimited` answers its first request with `429` + `Retry-After: 1`, then serves rows. The driver's retry
   *  timing is fake, so the retry costs no real time. */
  protected val limitedHits  = new AtomicInteger(0)
  protected val retryClock   = new FakeRetryTiming

  protected val dummyUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))

  protected def objs(ids: Seq[Int]): String = ids.map(i => s"""{"id":$i}""").mkString("[", ",", "]")
  protected def jsonResponse(body: String): HttpResponse = HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, body))

  /** `total` rows served `perPage` at a time, whatever page size the client asks for. */
  protected def pageSlice(page: Int, perPage: Int, total: Int): String = {
    val from = (page - 1) * perPage + 1
    objs(from to math.min(total, from + perPage - 1))
  }

  /** HEL-1012: bodies a test registers per path (`/rows`), served before the fixed routes; a `page` query param is passed to the function. */
  protected val extraBodies = new ConcurrentHashMap[String, Int => String]()

  private def handle(req: HttpRequest): Future[HttpResponse] = {
    log.add(req.uri.path.toString + "?" + req.uri.rawQueryString.getOrElse(""))
    Option(extraBodies.get(req.uri.path.toString)).fold(handleFixed(req))(f => Future.successful(jsonResponse(f(req.uri.query().get("page").fold(1)(_.toInt)))))
  }

  private def handleFixed(req: HttpRequest): Future[HttpResponse] = {
    val q    = req.uri.query()
    val page = q.get("page").fold(1)(_.toInt)
    val off  = q.get("offset").fold(0)(_.toInt)
    val response = req.uri.path.toString match {
      case "/clamp"     => jsonResponse(pageSlice(page, 2, 6))
      case "/toggle"    => jsonResponse(if (toggleClamps.get) pageSlice(page, 2, 6) else pageSlice(page, 4, 6))
      case "/probe404"  => if (page == 1) jsonResponse(pageSlice(1, 2, 6)) else HttpResponse(StatusCodes.NotFound)
      case "/ratelimited" =>
        if (limitedHits.getAndIncrement == 0) HttpResponse(StatusCodes.custom(429, "x"), headers = List(RawHeader("Retry-After", "1")))
        else jsonResponse(objs(Seq(1, 2)))
      case "/fail"      => HttpResponse(StatusCodes.InternalServerError)
      case "/fits"      => jsonResponse(pageSlice(page, 4, 2))
      case "/final"     => jsonResponse(pageSlice(page, 2, 5))
      case "/ignore"    => jsonResponse(objs(Seq(1, 2)))
      case "/offclamp"  => jsonResponse(objs((off + 1) to math.min(6, off + 2)))
      case "/offfits"   => jsonResponse(if (off < 2) objs((off + 1) to 2) else "[]")
      case "/curmiss"   => jsonResponse("""{"data":[{"id":1},{"id":2}],"meta":{"next_cursor":"abc"}}""")
      case "/curveto"   => jsonResponse("""{"data":[{"id":1},{"id":2}],"has_more":false,"cursor":"abc"}""")
      case "/cursignal" => jsonResponse("""{"data":[{"id":1},{"id":2}]}""")
      case _            => HttpResponse(StatusCodes.NotFound)
    }
    Future.successful(response)
  }

  /** HEL-1012: the large-read permit pool the driver under test uses; a test overrides it to shorten the wait or record the permit's scope. */
  protected def largeReadGate: LargeReadGate = LargeReadGate.shared

  /** HEL-1961: the default-read slots and pools the driver under test uses, and its paging deadline; a test overrides them. */
  protected def defaultReadPools: DefaultReadPools = DefaultReadPools.shared
  protected def pagingDeadline: FiniteDuration = RestPagination.TotalTimeout

  private def connector(id: String): Connector =
    Connector(ConnectorId(id), dummyUser.id, id, DataSourceKind.RestApi, s"http://localhost:$port", "{}", Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(handle _), 10.seconds)
    port = binding.localAddress.getPort
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    org.flywaydb.core.Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)
    dataSourceRepo = new DataSourceRepository(ctx)
    val connectorRepo = new ConnectorRepository(null, null) {
      override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] = Future.successful(Some(connector(id.value)))
      override def findByIdOwned(id: ConnectorId, user: AuthenticatedUser): Future[Option[Connector]] = Future.successful(Some(connector(id.value)))
    }
    val credentialRepo = new ConnectorCredentialRepository(null, null) {
      override def decryptForUse(id: ConnectorCredentialId, ownerId: UserId): Future[Option[String]] = Future.successful(Some("sekret"))
    }
    val blocked = (host: String, addr: java.net.InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    driver = new RestApiConnectorDriver(connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentialRepo), isBlocked = blocked, retryTiming = Some(retryClock.timing), largeReadGate = largeReadGate, defaultReadPools = defaultReadPools, pagingTotalTimeout = pagingDeadline)
    sourceService = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo)
    stubConnectorRepo = connectorRepo
    service = new PipelineRunService(
      new PipelineRepository(ctx, dataSourceRepo), new PipelineStepRepository(ctx), dataSourceRepo, new PipelineRunRepository(ctx),
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = driver,
      isBlocked = blocked, outputRepo = new OutputRepository(ctx), nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    )
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  private val OwnerId = "00000000-0000-0000-0000-000000000001"

  private def insertSource(endpoint: String, pagination: Option[String], rootSelector: Option[String], extraConfig: String = ""): String = {
    import PostgresProfile.api._
    val dsId   = UUID.randomUUID().toString
    val paging = pagination.fold("")(p => s""","pagination":$p""")
    val root   = rootSelector.fold("")(r => s""","rootSelector":"$r"""")
    val config = s"""{"connectorId":"c-plain","endpoint":"$endpoint","queryParams":[]$paging$root$extraConfig}"""
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, ${"paged-" + endpoint.drop(1)}, 'rest_api', $config, $OwnerId::uuid, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')"""))
    dsId
  }

  /** A one-root pipeline over a REST source; its single step is a no-op `limit`. */
  protected def seed(endpoint: String, pagination: String, rootSelector: Option[String] = None): (PipelineId, DataSourceId) =
    seedWith(endpoint, Some(pagination), rootSelector, "")

  /** HEL-1012: [[seed]] with an optional pagination and extra raw config members (e.g. `,"rowCap":2000`), written to the stored config verbatim. */
  protected def seedWith(endpoint: String, pagination: Option[String], rootSelector: Option[String], extraConfig: String): (PipelineId, DataSourceId) = {
    import PostgresProfile.api._
    val dsId   = insertSource(endpoint, pagination, rootSelector, extraConfig)
    val pid    = UUID.randomUUID().toString
    val stepId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'pipe', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($stepId, $pid, 0, 'limit', '{"count":2000}', true, now(), now(), NULL, $pid)"""
    )))
    (PipelineId(pid), DataSourceId(dsId))
  }

  /** A pipeline whose only step is a `join` against a second REST source (the secondary), which is not a root. */
  protected def seedJoin(primaryEndpoint: String, primaryPaging: String, secondaryEndpoint: String, secondaryPaging: String, primaryExtra: String = "", secondaryExtra: String = ""): (PipelineId, DataSourceId, DataSourceId) = {
    import PostgresProfile.api._
    val primary   = insertSource(primaryEndpoint, Some(primaryPaging), None, primaryExtra)
    val secondary = insertSource(secondaryEndpoint, Some(secondaryPaging), None, secondaryExtra)
    val pid       = UUID.randomUUID().toString
    val stepId    = UUID.randomUUID().toString
    val cfg       = s"""{"joinKey":"id","joinType":"left","secondaryInput":{"kind":"source","dataSourceId":"$secondary"}}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'pipe', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $primary, 0)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($stepId, $pid, 0, 'join', $cfg::text, true, now(), now(), NULL, $pid)"""
    )))
    (PipelineId(pid), DataSourceId(primary), DataSourceId(secondary))
  }

  /** The id of the pipeline's one seeded step (the target of a step preview). */
  protected def firstStepId(pid: PipelineId): String = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT id FROM pipeline_steps WHERE pipeline_id = ${pid.value} ORDER BY position LIMIT 1".as[String])).head
  }

  protected val pageClamp   = """{"style":"page","pageSizeParam":"size","pageSize":4}"""
  protected val offsetClamp = """{"style":"offset","limit":4}"""
  protected val cursorPath  = """{"style":"cursor","cursorPath":"meta.next","cursorParam":"after"}"""

  protected def runEither(pid: PipelineId, dry: Boolean = false): Either[ServiceError, RunResultResponse] =
    await(service.submit(pid, isDry = dry, dummyUser))

  protected def run(pid: PipelineId, dry: Boolean = false): RunResultResponse = runEither(pid, dry).toOption.get

  protected def requestsTo(prefix: String): Vector[String] = log.asScala.toVector.filter(_.startsWith(prefix))

  /** The newest run-history record exactly as the history route serialises it. */
  protected def historyJson(pid: PipelineId): JsObject =
    await(service.history(pid, dummyUser)).toOption.get.head.toJson.asJsObject

  /** HEL-1939: one run's record exactly as the by-id route serialises it (same service method the route calls). */
  protected def recordJson(pid: PipelineId, runId: String): JsObject =
    await(service.record(pid, runId, dummyUser)).toOption.get.toJson.asJsObject

  protected def truncationJson(pid: PipelineId): JsObject = historyJson(pid).fields("truncation").asJsObject

  protected def pagingStops(pid: PipelineId): Option[Vector[JsValue]] =
    truncationJson(pid).fields.get("pagingStops").map(_.asInstanceOf[JsArray].elements)

  protected def sourceJson(id: DataSourceId): JsObject =
    await(StoredColumns.attach(dataSourceRepo, await(dataSourceRepo.findByIdInternal(id)))).map(ds => (DataSourceResponse.fromDomain(ds, ds.inferredSchema): DataSourceResponse).toJson.asJsObject).get

  /** The source JSON once `until` holds (the warning is written after the run settles, so the read polls). */
  protected def sourceJsonWhen(id: DataSourceId)(until: JsObject => Boolean): JsObject = {
    val end = System.nanoTime() + 5.seconds.toNanos
    var cur = sourceJson(id)
    while (!until(cur) && System.nanoTime() < end) { Thread.sleep(100); cur = sourceJson(id) }
    cur
  }

  protected def withWarning(j: JsObject): Boolean = j.fields.contains("pagingWarning")

  /** The source JSON after letting any in-flight asynchronous warning write land (for assertions that nothing is set). */
  protected def sourceJsonSettled(id: DataSourceId): JsObject = { Thread.sleep(500); sourceJson(id) }
}
