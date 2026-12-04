package com.helio.api.routes.dashboards

import com.helio.api.JsonProtocols
import com.helio.api.protocols.panels.PanelResponse
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import java.net.URLEncoder
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** HEL-906 cycle 6 (evaluation-5.md CR6): `GET /api/dashboards/:id/panels` returning `dataAsOf`
 *  for an Output-backed placement via the NEW `panel -> output -> pipeline.lastRunAt` path,
 *  rewired in `PublicDashboardRoutes` after HEL-904 task 4.1 dropped the old
 *  `dataTypeId`-keyed lookup outright. */
class PublicDashboardRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PublicDashboardRoutesSupport {

  "GET /dashboards/:id/panels" should {
    "HEL-1197: omit ownerId from the anonymous panel list wire (raw JSON key absent)" in {
      val dashId     = seedDashboardWithPublicGrant()
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      seedOutputPanel(dashId, pipelineId)

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val rawItems = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]]
        rawItems should have size 1
        rawItems.head.fields.keySet should not contain "ownerId"
        // HEL-1216: `meta.createdBy` (the creator's user id) is omitted too.
        rawItems.head.fields("meta").asJsObject.fields.keySet should not contain "createdBy"
      }
    }

    "HEL-1216: an AUTHENTICATED non-owner Viewer grantee does NOT receive ownerId or meta.createdBy (superseding HEL-1197)" in {
      val dashId     = seedDashboardWithPublicGrant()
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      seedOutputPanel(dashId, pipelineId)
      val viewer = AuthenticatedUser(UserId(UUID.randomUUID().toString))
      import PostgresProfile.api._
      await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES (${viewer.id.value}::uuid, ${s"viewer-${viewer.id.value}@helio.test"}, now())"""))
      await(permissionRepo.insert(ResourcePermission("dashboard", dashId, Some(viewer.id), Role.Viewer, Instant.now())))
      val authedRoutes =
        new PublicDashboardRoutes(panelRepo, aclDirective, userOpt = Some(viewer), outputRepo, Some(pipelineRepo), Some(nodeSnapshotRepo))(typedSystem).routes

      Get(s"/dashboards/$dashId/panels") ~> authedRoutes ~> check {
        status shouldBe StatusCodes.OK
        val item = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]].head
        item.fields.keySet should not contain "ownerId"
        item.fields("meta").asJsObject.fields.keySet should not contain "createdBy"
      }
    }

    "return dataAsOf = the bound pipeline's lastRunAt for an Output-backed placement" in {
      val dashId       = seedDashboardWithPublicGrant()
      val lastRunAt    = Instant.parse("2026-08-30T12:00:00Z")
      val pipelineId   = newPipelineWithLastRunAt(lastRunAt)
      seedOutputPanel(dashId, pipelineId)

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[PanelResponse]]
        items should have size 1
        items.head.`type` shouldBe "output"
        items.head.dataAsOf shouldBe Some(lastRunAt.toString)
      }
    }

    "return dataAsOf = None for a non-Output panel kind (unchanged pre-existing behaviour)" in {
      val dashId = seedDashboardWithPublicGrant()
      import PostgresProfile.api._
      val panelId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
                 VALUES ($panelId, $dashId, 'Text Panel', $ownerId, now(), now(),
                         '{"background":"transparent","color":"inherit","transparency":0.0}',
                         'text', ${ownerId}::uuid)"""
      ))

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[PanelResponse]]
        items should have size 1
        items.head.dataAsOf shouldBe None
      }
    }

    "return dataAsOf = None for an Output-backed placement whose pipeline has not run yet" in {
      val dashId     = seedDashboardWithPublicGrant()
      val now        = Instant.now()
      val source     = DatasetSource(DataSourceId(UUID.randomUUID().toString), "src2", owner.id, now, now)
      val createdSrc = await(dataSourceRepo.insert(source, owner))
      val pipeline   = await(pipelineRepo.create("pipe-no-run", Vector(createdSrc.id), owner)).getOrElse(
        throw new IllegalStateException("fixture: pipeline create failed")
      )
      seedOutputPanel(dashId, PipelineId(pipeline.id))

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[PanelResponse]]
        items.head.dataAsOf shouldBe None
      }
    }

    // HEL-1189 design.md D5 / evaluation-1.md CR1 — the panel-READ path (this route) is where
    // `output-panel-placement`'s Requirement 3 ("reported as orphaned wherever the panel's
    // controls are read") is actually enforced. Both AC drift scenarios covered: column removed
    // from the schema entirely, and column retyped so it no longer fits the control's kind.
    "reports orphaned: false for a control whose bound column is still eligible" in {
      val dashId   = seedDashboardWithPublicGrant()
      val pipeline = await(pipelineRepo.create(
        "controls-pipe",
        Vector(await(dataSourceRepo.insert(DatasetSource(DataSourceId(UUID.randomUUID().toString), "src-controls", owner.id, Instant.now(), Instant.now()), owner)).id),
        owner
      )).getOrElse(throw new IllegalStateException("fixture: pipeline create failed"))
      seedOutputPanelWithDateRangeControl(dashId, PipelineId(pipeline.id), "created_at")

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[PanelResponse]]
        firstControlOrphaned(items) shouldBe false
      }
    }

    "reports orphaned: true after the bound column is removed from the Output's schema" in {
      val dashId   = seedDashboardWithPublicGrant()
      val pipeline = await(pipelineRepo.create(
        "controls-pipe-removed",
        Vector(await(dataSourceRepo.insert(DatasetSource(DataSourceId(UUID.randomUUID().toString), "src-removed", owner.id, Instant.now(), Instant.now()), owner)).id),
        owner
      )).getOrElse(throw new IllegalStateException("fixture: pipeline create failed"))
      val (_, outputId) = seedOutputPanelWithDateRangeControl(dashId, PipelineId(pipeline.id), "created_at")

      // Schema drift: the column the control was bound to is dropped from the Output entirely.
      await(outputRepo.updateSchemaInternal(outputId, Vector.empty))

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[PanelResponse]]
        firstControlOrphaned(items) shouldBe true
      }
    }

    "reports orphaned: true after the bound column is retyped to no longer fit the control's kind" in {
      val dashId   = seedDashboardWithPublicGrant()
      val pipeline = await(pipelineRepo.create(
        "controls-pipe-retyped",
        Vector(await(dataSourceRepo.insert(DatasetSource(DataSourceId(UUID.randomUUID().toString), "src-retyped", owner.id, Instant.now(), Instant.now()), owner)).id),
        owner
      )).getOrElse(throw new IllegalStateException("fixture: pipeline create failed"))
      val (_, outputId) = seedOutputPanelWithDateRangeControl(dashId, PipelineId(pipeline.id), "created_at")

      // Schema drift: "created_at" survives but is no longer a timestamp column, so the
      // date-range control (Gte+Lte AND type = timestamp, design.md D3) no longer fits it.
      await(outputRepo.updateSchemaInternal(outputId, Vector(SchemaField("created_at", "string"))))

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[PanelResponse]]
        firstControlOrphaned(items) shouldBe true
      }
    }

    // evaluation-1.md CR2 — genuine end-to-end coverage of the refactored `dropdown` branch
    // (`OutputControlsValidator.resolveOperators` -> a REAL `eqInEligibleColumn` cardinality scan
    // -> `OutputControlEligibility.kindsFor`), not just the pure-function `kindsFor` coverage
    // `OutputControlEligibilitySpec` already has. Low real cardinality (2 distinct values, well
    // under the 50 cap) on a real `node_snapshots` row set -> eq/in-eligible -> not orphaned.
    "reports orphaned: false for a dropdown control whose real cardinality is low (real eq/in scan, not just schema/type)" in {
      val dashId   = seedDashboardWithPublicGrant()
      val pipeline = await(pipelineRepo.create(
        "controls-pipe-dropdown",
        Vector(await(dataSourceRepo.insert(DatasetSource(DataSourceId(UUID.randomUUID().toString), "src-dropdown", owner.id, Instant.now(), Instant.now()), owner)).id),
        owner
      )).getOrElse(throw new IllegalStateException("fixture: pipeline create failed"))
      val pipelineId = PipelineId(pipeline.id)
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "Dropdown Output", OutputKind.Table,
        schema = Vector(SchemaField("region", "string")),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      import PostgresProfile.api._
      val panelId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
                 VALUES ($panelId, $dashId, 'Dropdown Panel', $ownerId, now(), now(),
                         '{"background":"transparent","color":"inherit","transparency":0.0}',
                         'output', ${output.id.value},
                         '[{"id":"c1","kind":"dropdown","column":"region","label":"Region"}]'::jsonb, ${ownerId}::uuid)"""
      ))
      await(nodeSnapshotRepo.overwriteRows(
        pipelineId.value, None,
        Seq(JsObject("region" -> JsString("east")), JsObject("region" -> JsString("west"))),
        explicitRootId = None
      ))

      Get(s"/dashboards/$dashId/panels") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[PanelResponse]]
        firstControlOrphaned(items) shouldBe false
      }
    }
  }
}
