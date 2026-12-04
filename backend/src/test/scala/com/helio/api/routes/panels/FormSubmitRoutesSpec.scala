package com.helio.api.routes.panels

import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.services.sources.StoredObjectDeletionService
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.PanelRepository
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
import scala.concurrent.duration.DurationInt

/** HEL-1087 tasks.md 3.2 — route-level coverage for `POST /api/panels/:id/submit`. Seeds two
 *  users (owner + a cross-tenant grantee) directly against a single non-RLS pool, mirroring
 *  `DashboardPanelAclSpec`'s precedent for ACL/business-logic coverage that does not itself need
 *  to re-prove RLS (that is `project_rls_testing_parity_gap`'s own concern, covered elsewhere).
 *  Panels and data sources are seeded directly via SQL (never through the create-panel API) so
 *  the "undeclared field" scenarios (design.md D3(iii)) can be constructed directly, without
 *  needing to simulate schema drift after a config-time consistency check. */
class FormSubmitRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with FormSubmitRoutesSupport {

  "POST /api/panels/:id/submit — success paths" should {
    "append exactly one row to the bound source and leave a second source unchanged" in {
      val srcA = seedDataset(ownerId, "src-a")
      val srcB = seedDataset(ownerId, "src-b")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", srcA))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      rowCount(srcA) shouldBe 1
      rowCount(srcB) shouldBe 0
    }

    "apply the declared default for a field the form never configures" in {
      val src = seedDataset(ownerId, "src-default")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      val row = await(ctx.withSystemContext(
        sql"""SELECT data FROM dataset_rows WHERE data_source_id = $src""".as[String].head
      )).parseJson.convertTo[Vector[JsValue]]
      row(3) shouldBe JsString("def-value")
    }

    "ignore an unsupplied optional field the dataset no longer declares" in {
      val src = seedDataset(ownerId, "src-orphan")
      val dashboardId = seedDashboard(ownerId)
      val fieldsWithOrphan =
        """[{"sourceField":"quantity","control":"number","required":true},
          | {"sourceField":"note","control":"text","required":true},
          | {"sourceField":"status","control":"select","options":["a","b"]},
          | {"sourceField":"ghost","control":"text"}]""".stripMargin
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fieldsWithOrphan).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      rowCount(src) shouldBe 1
    }

    "apply an empty `values`, taking required-or-default outcomes" in {
      // Every field is optional (none declared/form-required) — an empty submit takes every
      // declared default/null.
      val src = seedDataset(ownerId, "src-empty", schemaJson =
        """[{"name":"note","type":"string","required":false}]""")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId,
        formConfig("""[{"sourceField":"note","control":"text"}]""").replace("__DS__", src))

      submit(panelId, """{"values":{}}""") ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      rowCount(src) shouldBe 1
    }
  }

  "POST /api/panels/:id/submit — client-bypass rejections (D3/C8)" should {
    "reject an omitted form-tightened-required field with fieldErrors and no write" in {
      val src = seedDataset(ownerId, "src-req-omit")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val body = responseAs[String].parseJson.asJsObject
        val fieldErrors = body.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("note") && e.fields("reason") == JsString("required")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }

    "reject a whitespace-only form-tightened-required field with fieldErrors and no write" in {
      val src = seedDataset(ownerId, "src-req-blank")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"   ","status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("note") && e.fields("reason") == JsString("required")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }

    // evaluation-1.md CR2 — the case that distinguishes `FormSubmission.buildRow`'s own per-field
    // `required` check (layer 1) from `DatasetRowValidator`'s required check on the effective
    // declaration (layer 2): a field the DATASET declares `required: true` WITH a declared
    // default, left unsupplied. Layer 2 alone would fill the default and return `201` (the field
    // is not form-required, so it never enters `effectiveDeclaration`'s required-copy); only
    // layer 1's own check — evaluated before any row is built — rejects it.
    "reject a declared-required field with a declared default, left unsupplied — layer 1's own check" in {
      val src = seedDataset(
        ownerId,
        "src-declared-required-default",
        schemaJson = """[{"name":"quantity","type":"integer","required":true},
          | {"name":"note","type":"string","required":false},
          | {"name":"status","type":"string","required":true,"default":"open"}]""".stripMargin.replaceAll("\n", "")
      )
      val dashboardId = seedDashboard(ownerId)
      // `status` IS configured by the form (control "text", no form-level `required` override —
      // the dataset's own `required: true` already applies via `declared.required`) — CR2's
      // point is that layer 1 catches this for a CONFIGURED field even though it never enters
      // `formRequiredNames` (only a FORM-tightened field does).
      val fields = """[{"sourceField":"quantity","control":"number","required":true},
        | {"sourceField":"note","control":"text"},
        | {"sourceField":"status","control":"text"}]""".stripMargin.replaceAll("\n", "")
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fields).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("status") && e.fields("reason") == JsString("required")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }

    "reject a select value outside its configured options" in {
      val src = seedDataset(ownerId, "src-select")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"c"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(_.fields("field") == JsString("status")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }

    "reject a string sent for an integer-typed field" in {
      val src = seedDataset(ownerId, "src-type")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":"5","note":"hello","status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("quantity") && e.fields("reason").convertTo[String].startsWith("expected integer")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }

    "reject an unknown key not part of the form" in {
      val src = seedDataset(ownerId, "src-unknown")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a","bogus":1}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("bogus") && e.fields("reason") == JsString("not part of this form")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }

    "reject a body carrying dataSourceId as a top-level key" in {
      val src = seedDataset(ownerId, "src-redirect")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, s"""{"values":{"quantity":3,"note":"hello","status":"a"},"dataSourceId":"$src"}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      rowCount(src) shouldBe 0
    }

    "report an undeclared configured required field as undeclared, not required" in {
      val src = seedDataset(ownerId, "src-undeclared-required")
      val dashboardId = seedDashboard(ownerId)
      val fieldsWithUndeclaredRequired =
        """[{"sourceField":"quantity","control":"number","required":true},
          | {"sourceField":"note","control":"text"},
          | {"sourceField":"status","control":"select","options":["a","b"]},
          | {"sourceField":"ghost","control":"text","required":true}]""".stripMargin
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(fieldsWithUndeclaredRequired).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val fieldErrors = responseAs[String].parseJson.asJsObject.fields("fieldErrors").convertTo[Vector[JsValue]].map(_.asJsObject)
        fieldErrors.exists(e => e.fields("field") == JsString("ghost") && e.fields("reason") == JsString("not declared by the bound dataset")) shouldBe true
      }
      rowCount(src) shouldBe 0
    }
  }

  "POST /api/panels/:id/submit — visibility and ownership (D4)" should {
    "admit an editor grantee of the dashboard (HEL-1784), writing onto the form owner's source" in {
      val src = seedDataset(ownerId, "src-grantee")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))
      await(ctx.withSystemContext(
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('dashboard', $dashboardId, ${granteeId}::uuid, 'editor', now())"""
      ))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a"}}""", granteeToken) ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      rowCount(src) shouldBe 1
    }

    "reject an owner whose bound source has since been deleted with 404, nothing written" in {
      val src = seedDataset(ownerId, "src-deleted")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))
      await(ctx.withSystemContext(sqlu"""DELETE FROM data_sources WHERE id = $src"""))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a"}}""") ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "reject a stranger's request against another user's panel with 404" in {
      val src = seedDataset(ownerId, "src-stranger")
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedFormPanel(dashboardId, ownerId, formConfig(validFieldsJson).replace("__DS__", src))

      submit(panelId, """{"values":{"quantity":3,"note":"hello","status":"a"}}""", strangerToken) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
      rowCount(src) shouldBe 0
    }

    "reject a non-form panel with 400" in {
      val dashboardId = seedDashboard(ownerId)
      val panelId = seedTextPanel(dashboardId, ownerId)

      submit(panelId, """{"values":{}}""") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }
}
