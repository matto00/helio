package com.helio.api.routes.panels

import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, Multipart}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.api.{ApiRoutes, JsonProtocols}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.StoredObjectDeletionService
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._
import java.time.Instant
import java.util.UUID
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1976: shared lifecycle, fixtures and helpers of [[FormSubmitRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait FormSubmitRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                   = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var ctx: DbContext                     = _
  protected var routes: Route                    = _

  protected val ownerId   = UUID.randomUUID().toString
  protected val granteeId = UUID.randomUUID().toString
  protected val strangerId = UUID.randomUUID().toString
  protected val owner    = AuthenticatedUser(UserId(ownerId))
  protected val grantee  = AuthenticatedUser(UserId(granteeId))
  protected val stranger = AuthenticatedUser(UserId(strangerId))

  protected val ownerToken    = "token-owner"
  protected val granteeToken  = "token-grantee"
  protected val strangerToken = "token-stranger"

  protected val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(token match {
        case `ownerToken`    => Some(owner)
        case `granteeToken`  => Some(grantee)
        case `strangerToken` => Some(stranger)
        case _               => None
      })
  }

  // HEL-1086 tasks.md 3.1/3.2: records every `write` call so a test can assert "no file written"
  // (C3) by before/after count, without a real FileSystem backend.
  protected val writtenPaths = ArrayBuffer.empty[String]
  // HEL-1434: paths the service asked the file system to delete, and a one-shot hook run after a successful write
  // (used to make the in-lock append fail AFTER the objects were stored).
  protected val deletedPaths = ArrayBuffer.empty[String]
  @volatile protected var afterWrite: () => Unit = () => ()

  protected val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit] = {
      writtenPaths.synchronized(writtenPaths += path)
      afterWrite()
      Future.successful(())
    }
    def read(path: String): Future[Array[Byte]]                                                 = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                       = { deletedPaths.synchronized(deletedPaths += path); Future.successful(()) }
    def exists(path: String): Future[Boolean]                                                    = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  // Declared schema shared by every seeded dataset source: `quantity` (integer, required),
  // `note` (string, declared OPTIONAL — the form's own field tightens it to required, D3(v)),
  // `status` (string, `select`-bound), `extra` (string, optional, with a declared default —
  // never configured by the form at all, D3 "unconfigured declared field takes its default").
  protected val declaredSchemaJson =
    """[{"name":"quantity","type":"integer","required":true},
      | {"name":"note","type":"string","required":false},
      | {"name":"status","type":"string","required":false},
      | {"name":"extra","type":"string","required":false,"default":"def-value"}]"""
      .stripMargin.replaceAll("\n", "")

  protected def seedDataset(ownerUuid: String, name: String, schemaJson: String = declaredSchemaJson): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, dataset_schema)
             VALUES ($id::uuid, $name, 'dataset', '{}'::jsonb, ${ownerUuid}::uuid, now(), now(), $schemaJson::jsonb)"""
    ))
    id
  }

  protected def seedDashboard(ownerUuid: String): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($id, 'Test Dashboard', $ownerUuid, now(), now(),
                     '{"background":"transparent","gridBackground":"transparent"}',
                     '{"lg":[],"md":[],"sm":[],"xs":[]}',
                     ${ownerUuid}::uuid)"""
    ))
    id
  }

  /** Seeds a `form`-kind panel directly, bypassing the create-panel API entirely — the only way
   *  to construct an "undeclared configured field" fixture (design.md D3(iii)) without a second
   *  schema-drift step, since `PanelService.rejectInconsistentForm` would reject that config at
   *  create time. */
  protected def seedFormPanel(dashboardId: String, ownerUuid: String, formConfigJson: String): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id, form_config)
             VALUES ($id, $dashboardId, 'Test Form', $ownerUuid, now(), now(),
                     '{"background":"transparent","color":"inherit","transparency":0.0}',
                     'form', ${ownerUuid}::uuid, $formConfigJson::jsonb)"""
    ))
    id
  }

  protected def seedTextPanel(dashboardId: String, ownerUuid: String): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
             VALUES ($id, $dashboardId, 'Text Panel', $ownerUuid, now(), now(),
                     '{"background":"transparent","color":"inherit","transparency":0.0}',
                     'text', ${ownerUuid}::uuid)"""
    ))
    id
  }

  protected def rowCount(dataSourceId: String): Int =
    await(ctx.withSystemContext(
      sql"""SELECT count(*) FROM dataset_rows WHERE data_source_id = $dataSourceId""".as[Int].head
    ))

  protected def formConfig(fieldsJson: String): String =
    s"""{"dataSourceId":"__DS__","fields":$fieldsJson,"submit":{"writeMode":"append"}}"""

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)(routeEc)

    val dashboardRepo    = new DashboardRepository(ctx)(routeEc)
    val panelRepo        = new PanelRepository(ctx)(routeEc)
    val dataSourceRepo   = new DataSourceRepository(ctx)(routeEc)
    val userRepo         = new UserRepository(db)(routeEc)
    val userPrefRepo     = new UserPreferenceRepository(db)(routeEc)
    val permissionRepo   = new ResourcePermissionRepository(ctx)(routeEc)
    val pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    val pipelineStepRepo = new PipelineStepRepository(ctx)(routeEc)

    routes = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo,
      stubFileSystem, new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP")))),
      userRepo, stubSessionRepo, userPrefRepo, pipelineRepo, pipelineStepRepo,
      new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(routeEc),
      dbContext = ctx
    ).routes

    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, 'owner@helio.test', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($granteeId::uuid, 'grantee@helio.test', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($strangerId::uuid, 'stranger@helio.test', now())"""
    )))
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def graceClock(offsetSeconds: Long): Clock = new Clock { def now(): Instant = Instant.now().plusSeconds(offsetSeconds) }
  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)
  protected def sessionCookie(token: String) = Cookie(SessionCookies.Name -> token)
  protected def csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
  protected def json(s: String) = HttpEntity(ContentTypes.`application/json`, s)

  protected def submit(panelId: String, body: String, token: String = ownerToken) =
    Post(s"/api/panels/$panelId/submit", json(body)).addHeader(sessionCookie(token)).addHeader(csrfHeader)

  // HEL-1086 tasks.md 3.1/3.2: builds the multipart body `PanelRoutes.submitFormMultipartRoute`
  // expects — one `values` part (the same JSON shape the plain-JSON `submit` helper sends) plus
  // one file part per `(fieldName, filename, bytes)` triple, named by its `sourceField`.
  protected def submitMultipart(
      panelId: String,
      valuesJson: String,
      files: Seq[(String, String, Array[Byte])],
      token: String = ownerToken
  ) = {
    val fileParts = files.map { case (fieldName, filename, bytes) =>
      Multipart.FormData.BodyPart.Strict(fieldName, HttpEntity(bytes), Map("filename" -> filename))
    }
    val formData = Multipart.FormData(
      Multipart.FormData.BodyPart.Strict("values", HttpEntity(ContentTypes.`text/plain(UTF-8)`, valuesJson)) +: fileParts: _*
    )
    Post(s"/api/panels/$panelId/submit", formData).addHeader(sessionCookie(token)).addHeader(csrfHeader)
  }

  protected val validFieldsJson =
    """[{"sourceField":"quantity","control":"number","required":true},
      | {"sourceField":"note","control":"text","required":true},
      | {"sourceField":"status","control":"select","options":["a","b"]}]""".stripMargin
}
