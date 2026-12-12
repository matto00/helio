package com.helio.api.routes.dashboards

import com.helio.api._
import com.helio.api.http.{AclDirective, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.domain.model._
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository}
import com.helio.infrastructure.persistence.sharing.ShareTokenRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sharing.ShareTokenValidatorImpl
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.JsonSchemaValidation
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.nio.file.{Files, Paths}
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2029 D6 seam. What the REAL public panel-list route writes as `dashboardBackground` (flat, gradient, texture, none)
 *  is pinned to the json files under `shared-test-fixtures/dashboard-background/`, which the share viewer's frontend parser test reads.
 *  The exact key set is asserted for the owner, a share-token holder and an anonymous public viewer: no owner id, layout
 *  version or other appearance field. Regenerate with `HEL2029_WRITE_FIXTURE=1 sbt "testOnly *DashboardBackgroundSeamSpec"`. */
class DashboardBackgroundSeamSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres   = _
  private var db: JdbcBackend.Database             = _
  private var panelRepo: PanelRepository           = _
  private var dashboardRepo: DashboardRepository   = _
  private var shareTokenRepo: ShareTokenRepository = _
  private var permissionRepo: ResourcePermissionRepository = _
  private var aclDirective: AclDirective           = _
  private var outputRepo: OutputRepository         = _
  private var pipelineRepo: PipelineRepository     = _
  private var nodeSnapshotRepo: NodeSnapshotRepository = _
  private var dataSourceRepo: DataSourceRepository = _

  private val ownerId = UUID.randomUUID().toString
  private val owner   = AuthenticatedUser(UserId(ownerId))
  private val dir     = Paths.get("../shared-test-fixtures/dashboard-background")
  private val write   = sys.env.contains("HEL2029_WRITE_FIXTURE")

  private val appearances: Seq[(String, String)] = Seq(
    "flat" -> """{"background":"#20232f","gridBackground":"#263040"}""",
    "gradient" -> """{"background":"transparent","gridBackground":"transparent","canvas":{"kind":"gradient","stops":["#9ca3af","#a1a1aa"],"direction":"to-bottom-right"}}""",
    "texture" -> """{"background":"transparent","gridBackground":"transparent","canvas":{"kind":"texture","texture":"paper"}}""",
    // HEL-2083: the image kind carries exactly kind, uploadId and fit to every caller; the id is a fixed canonical UUID.
    "image" -> """{"background":"transparent","gridBackground":"transparent","canvas":{"kind":"image","uploadId":"3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90","fit":"cover"}}""",
    "none" -> """{"background":"transparent","gridBackground":"transparent"}"""
  )

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)(routeEc)
    dashboardRepo    = new DashboardRepository(ctx)(routeEc)
    panelRepo        = new PanelRepository(ctx)(routeEc)
    shareTokenRepo   = new ShareTokenRepository(ctx)(routeEc)
    dataSourceRepo   = new DataSourceRepository(ctx)(routeEc)
    pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    outputRepo       = new OutputRepository(ctx)(routeEc)
    nodeSnapshotRepo = new NodeSnapshotRepository(ctx)(routeEc)
    permissionRepo   = new ResourcePermissionRepository(ctx)(routeEc)
    val validator    = new ShareTokenValidatorImpl(Some(shareTokenRepo))(routeEc)
    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value)))
    )
    aclDirective = new AclDirective(permissionRepo, registry, Some(validator))(routeEc)
    await(db.run({
      import PostgresProfile.api._
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"owner-$ownerId@helio.test"}, now())"""
    }))
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close(); super.afterAll() }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def routes(user: Option[AuthenticatedUser]): Route =
    new PublicDashboardRoutes(
      panelRepo, aclDirective, user, outputRepo, Some(pipelineRepo), Some(nodeSnapshotRepo),
      dashboardRepoOpt = Some(dashboardRepo)
    )(typedSystem).routes

  private def seed(appearanceJson: String): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($id, 'Seam', $ownerId, now(), now(), $appearanceJson,
                     '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)"""
    ))
    id
  }

  private def token(dashboardId: String): String = {
    val raw = "seam-" + UUID.randomUUID()
    await(shareTokenRepo.insert(ShareToken(
      id = ShareTokenId(UUID.randomUUID().toString), dashboardId = DashboardId(dashboardId), userId = UserId(ownerId),
      tokenHash = TokenHashing.sha256Hex(raw), expiresAt = None, revokedAt = None, createdAt = Instant.now()
    )))
    raw
  }

  private def publicGrant(dashboardId: String): Unit = {
    import PostgresProfile.api._
    await(db.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('dashboard', $dashboardId, NULL, 'viewer', now())"""
    ))
  }

  "GET /dashboards/:id/panels dashboardBackground" should {
    "answer a non-public dashboard with an invalid share token the single 404 (the share-token caller needs its token)" in {
      val id = seed(appearances.head._2)
      Get(s"/dashboards/$id/panels?token=not-a-real-token") ~> routes(None) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    appearances.foreach { case (name, appearanceJson) =>
      s"be exactly {color, gridColor, canvas?} for the owner, a share-token holder and a public viewer ($name)" in {
        val id  = seed(appearanceJson)
        val raw = token(id)
        val stored = appearanceJson.parseJson.asJsObject
        val expected = JsObject(
          Map("color" -> stored.fields("background"), "gridColor" -> stored.fields("gridBackground")) ++ stored.fields.get("canvas").map("canvas" -> _)
        )
        def background(body: String): JsValue = {
          val parsed = body.parseJson.asJsObject
          parsed.fields.keySet should contain("dashboardBackground")
          parsed.fields.keySet should not contain "appearance"
          parsed.fields("dashboardBackground")
        }
        // The dashboard is NOT public until the last caller: the share-token caller must pass on its token alone.
        val callers = Seq(
          "owner"       -> (() => Get(s"/dashboards/$id/panels") ~> routes(Some(owner))),
          "share-token" -> (() => Get(s"/dashboards/$id/panels?token=$raw") ~> routes(None)),
          "public"      -> (() => { publicGrant(id); Get(s"/dashboards/$id/panels") ~> routes(None) })
        )
        var seen: Option[JsValue] = None
        callers.foreach { case (caller, run) =>
          run() ~> check {
            withClue(caller) {
              status shouldBe StatusCodes.OK
              val body = responseAs[String]
              val bg   = background(body)
              bg shouldBe expected
              bg.asJsObject.fields.keySet should (be(Set("color", "gridColor")) or be(Set("color", "gridColor", "canvas")))
              // HEL-2083 D3: the canvas's own key set is the per-kind allow-list, nothing else.
              bg.asJsObject.fields.get("canvas").foreach { c =>
                val keys = c.asJsObject.fields.keySet
                c.asJsObject.fields("kind") match {
                  case JsString("image")    => keys shouldBe Set("kind", "uploadId", "fit")
                  case JsString("gradient") => keys shouldBe Set("kind", "stops", "direction")
                  case JsString("texture")  => keys shouldBe Set("kind", "texture")
                  case other                => fail(s"unexpected kind $other")
                }
              }
              JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile("dashboards/public-panel-list-response.schema.json"), body) shouldBe empty
              seen = Some(bg)
            }
          }
        }
        val file = dir.resolve(s"$name.json")
        if (write) { Files.createDirectories(dir); Files.writeString(file, seen.get.prettyPrint + "\n") }
        Files.readString(file).parseJson shouldBe seen.get
      }
    }
  }
}
