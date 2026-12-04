package com.helio.api.routes.dashboards

import com.helio.api.JsonProtocols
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

/** HEL-1976: the public panel rows, filter-capabilities, distinct-values and output-meta routes (same subjects as the original [[PublicDashboardRoutesSpec]]); shared setup in [[PublicDashboardRoutesSupport]]. */
class PublicDashboardRoutesRowsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PublicDashboardRoutesSupport {

  /** HEL-910 task 1.1/1.2: `GET /dashboards/:dashboardId/panels/:panelId/rows` -- the public
   *  path's row-data gap this ticket closes (see design.md Context). */
  "GET /dashboards/:dashboardId/panels/:panelId/rows" should {
    "return rows for a shared dashboard's output panel with no auth header" in {
      val dashId     = seedDashboardWithPublicGrant()
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      val panelId    = seedOutputPanel(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("a" -> JsString("1"))), explicitRootId = None))

      Get(s"/dashboards/$dashId/panels/$panelId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]]
        items should have size 1
        items.head.fields("a") shouldBe JsString("1")
      }
    }

    // HEL-1705 H (C2): the wire key order of the public rows route, read off the raw body.
    "write each row's keys and `columns` in the Output's schema order (HEL-1705)" in {
      val dashId     = seedDashboardWithPublicGrant()
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "Ordered Output", OutputKind.Table,
        schema = Vector(SchemaField("zeta", "string"), SchemaField("10", "integer"), SchemaField("alpha", "string")),
        explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      import PostgresProfile.api._
      val panelId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, owner_id)
                 VALUES ($panelId, $dashId, 'Ordered Panel', $ownerId, now(), now(),
                         '{"background":"transparent","color":"inherit","transparency":0.0}',
                         'output', ${output.id.value}, ${ownerId}::uuid)"""
      ))
      await(nodeSnapshotRepo.overwriteRows(
        pipelineId.value, None,
        Seq(JsObject("alpha" -> JsString("a"), "10" -> JsNumber(1), "zeta" -> JsString("z"), "extra" -> JsBoolean(true))),
        explicitRootId = None
      ))

      Get(s"/dashboards/$dashId/panels/$panelId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val body      = responseAs[String]
        val rowText   = body.substring(body.indexOf("["), body.indexOf("]"))
        val positions = Vector("\"zeta\"", "\"10\"", "\"alpha\"", "\"extra\"").map(rowText.indexOf)
        positions.forall(_ >= 0) shouldBe true
        positions shouldEqual positions.sorted
        responseAs[JsObject].fields("columns").convertTo[Vector[String]] shouldEqual Vector("zeta", "10", "alpha", "extra")
      }
    }

    "return an authorization error for a non-shared dashboard" in {
      import PostgresProfile.api._
      val dashId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
                 VALUES ($dashId, 'Private Dashboard', $ownerId, now(), now(),
                         '{"background":"transparent","gridBackground":"transparent"}',
                         '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)"""
      ))
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      val panelId    = seedOutputPanel(dashId, pipelineId)

      Get(s"/dashboards/$dashId/panels/$panelId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-910 final-gate CR2: `resolveRows` deliberately uses `findAllByDashboardId` (which
    // proves the panel belongs to THIS dashboard) rather than an unscoped `findByIdInternal`
    // lookup -- but nothing previously asserted that a panel from a DIFFERENT dashboard is
    // rejected. This is exactly the plausible future refactor that would silently open
    // cross-tenant row leakage on an unauthenticated route with every other test still green.
    "return not-found for a panelId that belongs to a DIFFERENT dashboard than the one in the URL" in {
      val sharedDashId  = seedDashboardWithPublicGrant()
      val otherDashId   = seedDashboardWithPublicGrant()
      val pipelineId    = newPipelineWithLastRunAt(Instant.now())
      val otherPanelId  = seedOutputPanel(otherDashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("a" -> JsString("1"))), explicitRootId = None))

      // otherPanelId genuinely resolves rows on ITS OWN (also-shared) dashboard...
      Get(s"/dashboards/$otherDashId/panels/$otherPanelId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]]
        items should have size 1
      }
      // ...but requesting it against a DIFFERENT dashboard's URL must be rejected, not silently
      // served -- proving cross-dashboard confinement rather than assuming it from the ACL check
      // alone (the ACL only proves sharedDashId is visible, not that otherPanelId belongs to it).
      Get(s"/dashboards/$sharedDashId/panels/$otherPanelId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
        responseAs[String] should include("Panel not found")
      }
    }

    "return an empty rows result (not a 500) when the panel's Output/pipeline no longer resolves" in {
      val dashId  = seedDashboardWithPublicGrant()
      import PostgresProfile.api._
      val panelId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
                 VALUES ($panelId, $dashId, 'Text Panel', $ownerId, now(), now(),
                         '{"background":"transparent","color":"inherit","transparency":0.0}',
                         'text', ${ownerId}::uuid)"""
      ))

      Get(s"/dashboards/$dashId/panels/$panelId/rows") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]]
        items shouldBe empty
      }
    }

    // HEL-1190 design.md D5/D6 (owner ruling C11, task 1.2/1.3) — the public rows route's NEW
    // sort/filter support. Red-first: before this ticket, `sort`/`filter` were not accepted
    // params on this route at all, so a `filter=` naming ANY column (control or not) was silently
    // ignored and every row came back unfiltered — this test would have failed pre-fix both by
    // returning the wrong (unfiltered) row count for the first case and by returning 200 (not
    // 400) for the second.
    "narrow the result via filter= on a column that IS one of the panel's own configured controls" in {
      val dashId     = seedDashboardWithPublicGrant()
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _) = seedOutputPanelWithDropdownControl(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(
        pipelineId.value, None,
        Seq(
          JsObject("region" -> JsString("east"), "amount" -> JsNumber(10)),
          JsObject("region" -> JsString("west"), "amount" -> JsNumber(20))
        ),
        explicitRootId = None
      ))

      val filter = encodeFilter("""{"ops":[{"column":"region","op":"eq","value":"east"}]}""")
      Get(s"/dashboards/$dashId/panels/$panelId/rows?filter=$filter") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[JsObject]]
        items should have size 1
        items.head.fields("region") shouldBe JsString("east")
      }
    }

    "reject a filter= naming a column that is Output-eligible but NOT one of the panel's own configured controls" in {
      val dashId     = seedDashboardWithPublicGrant()
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _) = seedOutputPanelWithDropdownControl(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(
        pipelineId.value, None,
        Seq(JsObject("region" -> JsString("east"), "amount" -> JsNumber(10))),
        explicitRootId = None
      ))

      // "amount" is a real, gte-eligible Output column -- just not a control on THIS panel.
      val filter = encodeFilter("""{"ops":[{"column":"amount","op":"gte","value":"5"}]}""")
      Get(s"/dashboards/$dashId/panels/$panelId/rows?filter=$filter") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("amount")
      }
    }

    "reject a quick filter, which would match across non-control columns" in {
      val dashId       = seedDashboardWithPublicGrant()
      val pipelineId   = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _) = seedOutputPanelWithDropdownControl(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("region" -> JsString("east"), "amount" -> JsNumber(10))), explicitRootId = None))
      Get(s"/dashboards/$dashId/panels/$panelId/rows?filter=${encodeFilter("""{"quick":"10"}""")}") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "reject a sort on a column that is not one of the panel's control columns, and allow a control column" in {
      val dashId       = seedDashboardWithPublicGrant()
      val pipelineId   = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _) = seedOutputPanelWithDropdownControl(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("region" -> JsString("east"), "amount" -> JsNumber(10))), explicitRootId = None))
      Get(s"/dashboards/$dashId/panels/$panelId/rows?sort=amount:asc") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Get(s"/dashboards/$dashId/panels/$panelId/rows?sort=region:asc") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }

  /** HEL-1190 design.md D5 (task 2.1) — panel-scoped `filter-capabilities`, mounted alongside
   *  `.../rows` on the same optional-auth tree. */
  "GET /dashboards/:dashboardId/panels/:panelId/filter-capabilities" should {
    "report only the panel's own configured control columns, even when another Output column is independently eq/in-eligible" in {
      val dashId       = seedDashboardWithPublicGrant()
      val pipelineId   = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _) = seedOutputPanelWithDropdownControl(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(
        pipelineId.value, None,
        Seq(
          JsObject("region" -> JsString("east"), "amount" -> JsNumber(10)),
          JsObject("region" -> JsString("west"), "amount" -> JsNumber(20))
        ),
        explicitRootId = None
      ))

      Get(s"/dashboards/$dashId/panels/$panelId/filter-capabilities") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val columns = responseAs[JsObject].fields("columns").convertTo[Vector[JsObject]].map(_.fields("column").convertTo[String])
        columns shouldBe Vector("region")
      }
    }

    "return an authorization error for a non-shared dashboard, identically to rows" in {
      import PostgresProfile.api._
      val dashId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
                 VALUES ($dashId, 'Private Dashboard 2', $ownerId, now(), now(),
                         '{"background":"transparent","gridBackground":"transparent"}',
                         '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)"""
      ))
      val pipelineId    = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _)  = seedOutputPanelWithDropdownControl(dashId, pipelineId)

      Get(s"/dashboards/$dashId/panels/$panelId/filter-capabilities") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  /** HEL-1190 design.md D5 (task 2.2) — panel-scoped `distinct-values`, same gate as
   *  filter-capabilities above but per-request (`column` IS a param here). */
  "GET /dashboards/:dashboardId/panels/:panelId/distinct-values" should {
    "return distinct values for a column that is one of the panel's own configured controls" in {
      val dashId       = seedDashboardWithPublicGrant()
      val pipelineId   = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _) = seedOutputPanelWithDropdownControl(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(
        pipelineId.value, None,
        Seq(JsObject("region" -> JsString("east"), "amount" -> JsNumber(10)), JsObject("region" -> JsString("west"), "amount" -> JsNumber(20))),
        explicitRootId = None
      ))

      Get(s"/dashboards/$dashId/panels/$panelId/distinct-values?column=region") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val values = responseAs[JsObject].fields("values").convertTo[Vector[JsObject]].map(_.fields("value").convertTo[String])
        values.toSet shouldBe Set("east", "west")
      }
    }

    "reject a column that is Output-eligible but NOT configured as a control on this panel" in {
      val dashId       = seedDashboardWithPublicGrant()
      val pipelineId   = newPipelineWithLastRunAt(Instant.now())
      val (panelId, _) = seedOutputPanelWithDropdownControl(dashId, pipelineId)
      await(nodeSnapshotRepo.overwriteRows(
        pipelineId.value, None,
        Seq(JsObject("region" -> JsString("east"), "amount" -> JsNumber(10))),
        explicitRootId = None
      ))

      Get(s"/dashboards/$dashId/panels/$panelId/distinct-values?column=amount") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  /** HEL-1190 design.md D8 (task 2.4) — the public/anonymous-safe Output-metadata route
   *  `usePublicPanelData` needs to pick/configure a renderer. */
  "GET /dashboards/:dashboardId/panels/:panelId/output-meta" should {
    "return kind/config/schema, and nothing else (no ownerId, HEL-1197), for a shared dashboard's output panel" in {
      val dashId     = seedDashboardWithPublicGrant()
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      val panelId    = seedOutputPanel(dashId, pipelineId)

      Get(s"/dashboards/$dashId/panels/$panelId/output-meta") ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[JsObject]
        body.fields.keySet shouldBe Set("kind", "config", "schema")
        body.fields("kind") shouldBe JsString("table")
        body.toString should not include ownerId
      }
    }

    "return an authorization error for a non-shared dashboard, identically to rows" in {
      import PostgresProfile.api._
      val dashId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
                 VALUES ($dashId, 'Private Dashboard 3', $ownerId, now(), now(),
                         '{"background":"transparent","gridBackground":"transparent"}',
                         '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)"""
      ))
      val pipelineId = newPipelineWithLastRunAt(Instant.now())
      val panelId    = seedOutputPanel(dashId, pipelineId)

      Get(s"/dashboards/$dashId/panels/$panelId/output-meta") ~> routes() ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }
}
