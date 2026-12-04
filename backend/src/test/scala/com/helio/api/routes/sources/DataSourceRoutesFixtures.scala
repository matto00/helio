package com.helio.api.routes.sources

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.api._
import com.helio.api.http.{AuthDirectives, SessionCookies}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import com.helio.domain.model.AuthenticatedUser
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import org.apache.pekko.util.ByteString
import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.engine.SchemaField
import com.helio.api.protocols.sources.RowWriteResponse
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.persistence.auth.{UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.PdfFixtures
import scala.concurrent.Future
import com.helio.testsupport.JsonSchemaValidation
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.nio.file.Files
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.imageio.ImageIO
import scala.concurrent.duration.DurationInt

/** HEL-1977: shared lifecycle, fixtures and helpers of [[DataSourceRoutesSpec]] (fixtures: seeders, connectors, route builder, multipart helpers, dataset-source helpers), moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait DataSourceRoutesFixtures extends DataSourceRoutesLifecycle { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  /** HEL-987: seeds a pipeline whose sole root binds to `sourceId` (or, when
   *  `extraRootSourceIds` is non-empty, whose roots also include those additional
   *  sources at later `position`s) -- the fixture the sole-root-conflict / multi-root
   *  control DELETE tests exercise. Mirrors `V99PreventZeroRootPipelinesMigrationSpec`'s
   *  own seeding since no authoring route in this spec's route set creates a pipeline. */
  protected def seedSoleRootPipeline(sourceId: String, name: String, extraRootSourceIds: Seq[String] = Seq.empty): String = {
    import slick.jdbc.PostgresProfile.api._
    val pipelineId = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at)
             VALUES ($pipelineId, $name, $testUserId::uuid, now(), now())"""
    ))
    await(db.run(
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
             VALUES (${UUID.randomUUID().toString}, $pipelineId, $sourceId, 0)"""
    ))
    extraRootSourceIds.zipWithIndex.foreach { case (extraId, idx) =>
      await(db.run(
        sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
               VALUES (${UUID.randomUUID().toString}, $pipelineId, $extraId, ${idx + 1})"""
      ))
    }
    pipelineId
  }

  /** HEL-1252: the 409 body against the `schemas/sources/data-source-delete-conflict-*` contracts. The top-level
   *  schema `$ref`s its entry schemas by `$id` (an unresolvable host offline), so each entry is validated against its
   *  own schema and the top-level key set is pinned to the schema's `required` list. */
  protected def assertConflictMatchesSchemas(body: JsObject): Unit = {
    body.fields.keySet shouldBe Set("resourceKind", "resourceId", "resourceName", "reason", "message", "pipelines", "panels", "hiddenPipelineCount", "hiddenPanelCount")
    body.fields("hiddenPipelineCount").convertTo[Int] shouldBe 0
    body.fields("hiddenPanelCount").convertTo[Int] shouldBe 0
    val pipelineSchema = JsonSchemaValidation.compile("sources/data-source-delete-conflict-pipeline-response.schema.json")
    val panelSchema    = JsonSchemaValidation.compile("sources/data-source-delete-conflict-panel-response.schema.json")
    body.fields("pipelines").convertTo[Vector[JsValue]].foreach(p => JsonSchemaValidation.validationErrors(pipelineSchema, p.compactPrint) shouldBe empty)
    body.fields("panels").convertTo[Vector[JsValue]].foreach(p => JsonSchemaValidation.validationErrors(panelSchema, p.compactPrint) shouldBe empty)
  }

  protected def countRows(sql: String): Int = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sql"#$sql".as[Int].head))
  }

  /** HEL-989: places a panel on the Output of `sourceId`'s root in `pipelineId` (looked up by
   *  data_source_id) -- the row the outputs -> panels cascade used to silently destroy. */
  protected def seedPanelOnRootOutput(pipelineId: String, sourceId: String): String = {
    import slick.jdbc.PostgresProfile.api._
    val rootId      = await(db.run(sql"SELECT id FROM pipeline_roots WHERE pipeline_id = $pipelineId AND data_source_id = $sourceId".as[String].head))
    val outputId    = UUID.randomUUID().toString
    val dashboardId = UUID.randomUUID().toString
    val panelId     = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO outputs (id, pipeline_id, root_id, owner_id, name, kind)
             VALUES ($outputId, $pipelineId, $rootId, $testUserId::uuid, 'root-output', 'table')"""
    ))
    await(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($dashboardId, 'd', 'test', now(), now(), '{}', '{}', $testUserId::uuid)"""
    ))
    await(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, owner_id)
             VALUES ($panelId, $dashboardId, 'p', 'test', now(), now(), '{}', 'text', $outputId, $testUserId::uuid)"""
    ))
    panelId
  }

  /** HEL-1252: adds a step carrying `config` to the pipeline's first root (privileged-free: this spec's pools are one superuser). */
  protected def seedStep(pipelineId: String, op: String, config: String): Unit = {
    import slick.jdbc.PostgresProfile.api._
    val rootId = await(db.run(sql"SELECT id FROM pipeline_roots WHERE pipeline_id = $pipelineId ORDER BY position LIMIT 1".as[String].head))
    await(db.run(
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, root_id, enabled)
             VALUES (${UUID.randomUUID().toString}, $pipelineId, 0, $op, $config, $rootId, true)"""
    ))
  }

  /** HEL-1252: a form panel (and its dashboard) bound to `sourceId`, owned by the test user. */
  protected def seedFormPanel(sourceId: String, dashboardName: String, panelTitle: String): (String, String) = {
    import slick.jdbc.PostgresProfile.api._
    val dashboardId = UUID.randomUUID().toString
    val panelId     = UUID.randomUUID().toString
    val formConfig  = s"""{"dataSourceId":"$sourceId","fields":[],"submit":{}}"""
    await(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($dashboardId, $dashboardName, 'test', now(), now(), '{}', '{}', $testUserId::uuid)"""
    ))
    await(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id, form_config)
             VALUES ($panelId, $dashboardId, $panelTitle, 'test', now(), now(), '{}', 'form', $testUserId::uuid, $formConfig::jsonb)"""
    ))
    (dashboardId, panelId)
  }

  /** A bare, owned `data_sources` row (never fetched, only FK'd from `pipeline_roots`) for
   *  the multi-root control fixture's second root. */
  protected def seedExtraRootDataSource(): String = {
    import slick.jdbc.PostgresProfile.api._
    val id  = UUID.randomUUID().toString
    val cfg = """{"columns":[],"rows":[]}"""
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, 'extra-root', 'dataset', $cfg, $testUserId::uuid, now(), now())"""
    ))
    id
  }

  // HEL-879: `testConnectionEphemeral` deliberately does NOT consult `fetchOverride` (design.md
  // Decision 2's asymmetry note), so the "POST /api/sources/test" REST cases below hit the
  // real guarded issuer against this spec's local "localhost" test server. Admit ONLY that
  // hostname via the hostname-keyed `isBlocked` seam (design.md Decision 5) -- never widen the
  // loopback address class -- so those pre-existing (non-egress) test-connection specs keep
  // passing without weakening the guard.
  protected val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  protected val stubConnector: RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Left("no real HTTP in tests"))), isBlocked = admitLocalhost)

  protected def successConnector(json: JsValue): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(json))))

  protected def errorConnector(msg: String): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Left(msg))))

  protected val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(if (token == testToken) Some(testUser) else None)
  }

  protected def routes(): Route = routesWith(stubConnector)

  protected def routesWith(c: RestApiConnectorDriver): Route = {
    import com.helio.infrastructure.persistence.dashboards.DashboardRepository
    import com.helio.infrastructure.persistence.panels.PanelRepository
    val ec             = typedSystem.executionContext
    val ctx            = new DbContext(db, db)(ec)
    val dashboardRepo      = new DashboardRepository(ctx)(ec)
    val panelRepo          = new PanelRepository(ctx)(ec)
    val userRepo           = new UserRepository(db)(ec)
    val userPreferenceRepo = new UserPreferenceRepository(db)(ec)
    val pipelineRepo       = new PipelineRepository(ctx, dataSourceRepo)(ec)
    val pipelineStepRepo   = new PipelineStepRepository(ctx)(ec)
    // HEL-287: session auth moved from an `Authorization` bearer header to a
    // `helio_session` cookie; the CSRF header is required on non-GET
    // requests once that cookie is present.
    mapRequest { req =>
      val withCookie =
        if (req.header[Cookie].exists(_.cookies.exists(_.name == SessionCookies.Name))) req
        else req.withHeaders(req.headers :+ Cookie(SessionCookies.Name -> testToken))
      if (withCookie.headers.exists(_.is(AuthDirectives.CsrfHeaderName.toLowerCase))) withCookie
      else withCookie.withHeaders(withCookie.headers :+ RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
    } {
      new ApiRoutes(
        dashboardRepo, panelRepo, dataSourceRepo, permissionRepo, fileSystem, c, userRepo,
        stubSessionRepo, userPreferenceRepo, pipelineRepo, pipelineStepRepo, new PipelineRunCache(),
        new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(typedSystem.executionContext),
        dataSourceUrlIsBlocked = testIsBlocked,
        // HEL-952 task 8.1b: same "localhost"-only admission as dataSourceUrlIsBlocked above,
        // for the SQL path — repairs the /api/sources/test SQL-connection coverage below now
        // that SqlConnectorDriver.connect enforces the egress guard.
        sqlUrlIsBlocked = testIsBlocked,
        // HEL-822: dbContext wired so SourceService.createRest's bare-url dual-support path has
        // a real ConnectorRepository to synthesize an implicit Connector through.
        dbContext = ctx
      ).routes
    }
  }

  protected val sampleJson: JsValue =
    """[{"id": 1, "name": "Alice"}, {"id": 2, "name": "Bob"}]""".parseJson

  protected val inferConfigBody: String = """{"url": "http://example.com", "method": "GET"}"""

  protected val validCsv      = "id,name,score\n1,Alice,9.5\n2,Bob,8.0"
  protected val largeCsv      = "id,value\n" + (1 to 250).map(i => s"$i,${i * 10}").mkString("\n")
  protected val nonUtf8Bytes  = Array[Byte](0xff.toByte, 0xfe.toByte, 0x00.toByte)

  protected def multipartUpload(name: String, csvContent: String): Multipart.FormData =
    Multipart.FormData(
      Multipart.FormData.BodyPart.Strict("name", HttpEntity(ContentTypes.`text/plain(UTF-8)`, name)),
      Multipart.FormData.BodyPart.Strict("file", HttpEntity(ContentTypes.`text/plain(UTF-8)`, csvContent))
    )

  // HEL-215: multipart upload carrying an explicit `type` part, with the
  // `file` part's Content-Disposition `filename` set (as a browser file input
  // sends it) so the route can determine the extension.
  protected def textMultipartUpload(name: String, content: String, filename: String, typeValue: String = "text"): Multipart.FormData =
    Multipart.FormData(
      Multipart.FormData.BodyPart.Strict("type", HttpEntity(ContentTypes.`text/plain(UTF-8)`, typeValue)),
      Multipart.FormData.BodyPart.Strict("name", HttpEntity(ContentTypes.`text/plain(UTF-8)`, name)),
      Multipart.FormData.BodyPart.Strict(
        "file",
        HttpEntity(ContentTypes.`text/plain(UTF-8)`, content),
        Map("filename" -> filename)
      )
    )

  // HEL-214: multipart upload carrying binary PDF bytes, with the `file`
  // part's Content-Disposition `filename` set (as a browser file input sends
  // it) so the route can determine the extension.
  protected def pdfMultipartUpload(name: String, bytes: Array[Byte], filename: String, typeValue: String = "pdf"): Multipart.FormData =
    Multipart.FormData(
      Multipart.FormData.BodyPart.Strict("type", HttpEntity(ContentTypes.`text/plain(UTF-8)`, typeValue)),
      Multipart.FormData.BodyPart.Strict("name", HttpEntity(ContentTypes.`text/plain(UTF-8)`, name)),
      Multipart.FormData.BodyPart.Strict(
        "file",
        HttpEntity(ContentType(MediaTypes.`application/pdf`), bytes),
        Map("filename" -> filename)
      )
    )

  // HEL-216: image multipart upload — same shape as `textMultipartUpload`
  // but carrying raw binary bytes.
  protected def imageMultipartUpload(name: String, bytes: Array[Byte], filename: String): Multipart.FormData =
    Multipart.FormData(
      Multipart.FormData.BodyPart.Strict("type", HttpEntity(ContentTypes.`text/plain(UTF-8)`, "image")),
      Multipart.FormData.BodyPart.Strict("name", HttpEntity(ContentTypes.`text/plain(UTF-8)`, name)),
      Multipart.FormData.BodyPart.Strict(
        "file",
        HttpEntity(ContentTypes.`application/octet-stream`, bytes),
        Map("filename" -> filename)
      )
    )

  // ── HEL-1077: POST/PUT /api/data-sources/:id/rows ──────────────────────────

  protected def createDatasetSource(name: String, columns: String, rows: String): String = {
    val body =
      s"""{
         |  "name": "$name",
         |  "type": "static",
         |  "columns": $columns,
         |  "rows": $rows
         |}""".stripMargin
    var sourceId = ""
    Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check {
      status shouldBe StatusCodes.Created
      sourceId = responseAs[DataSourceResponse].id
    }
    sourceId
  }

  /** A `dataset`-kind source owned by a DIFFERENT user, seeded directly (mirrors
   *  `seedExtraRootDataSource`'s raw-insert pattern) -- proves the row-write routes enforce
   *  ownership via `findByIdOwned`, not merely "some session is authenticated". */
  protected def seedOtherOwnerDatasetSource(): String = {
    import slick.jdbc.PostgresProfile.api._
    val id = UUID.randomUUID().toString
    val otherOwnerId = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($otherOwnerId::uuid, ${s"$otherOwnerId@test.local"}, now())
             ON CONFLICT DO NOTHING"""
    ))
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, dataset_schema, owner_id, created_at, updated_at)
             VALUES ($id, 'other-owner-dataset', 'dataset', '{}'::jsonb, '[{"name":"a","type":"string"}]'::jsonb,
                     $otherOwnerId::uuid, now(), now())"""
    ))
    id
  }

  /** Appends one row to `sourceId` via the real POST route and returns its `(id, updatedAt)`,
   *  so patch/delete tests always start from an `updatedAt` the row-write API actually issued
   *  (design.md D4 -- a precondition value comes from a prior write response). */
  protected def appendOneRow(sourceId: String, dataJson: String): (String, String) = {
    var rowId = ""
    var updatedAt = ""
    Post(s"/api/data-sources/$sourceId/rows", HttpEntity(ContentTypes.`application/json`, s"""{"rows": [$dataJson]}""")) ~> routes() ~> check {
      status shouldBe StatusCodes.OK
      val resp = responseAs[RowWriteResponse]
      rowId = resp.rows.head.id
      updatedAt = resp.rows.head.updatedAt
    }
    (rowId, updatedAt)
  }
}
