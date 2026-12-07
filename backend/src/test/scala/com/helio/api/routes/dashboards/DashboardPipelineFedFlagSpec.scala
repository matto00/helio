package com.helio.api.routes.dashboards

import com.helio.testsupport.{OutputHistoryFixtures, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-1646: `GET /api/dashboards` carries `hasPipelineFedPanels` (list route only), on the NOBYPASSRLS app pool. */
class DashboardPipelineFedFlagSpec extends TwoUserRlsApiFixture with OutputHistoryFixtures {

  override protected def seedDb: JdbcBackend.Database = privilegedDb

  private def seedPanel(dashboardId: String, owner: String, kind: String, outputId: Option[String]): Unit = {
    val id = UUID.randomUUID().toString
    await(privilegedDb.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, owner_id)
             VALUES ($id, $dashboardId, 'P', $owner, now(), now(),
                     '{"background":"transparent","color":"inherit","transparency":0.0}', $kind, $outputId, $owner::uuid)"""
    ))
  }

  private def reset(): Unit =
    await(privilegedDb.run(sqlu"TRUNCATE dashboards, pipelines, data_sources, resource_permissions CASCADE"))

  private def grant(resourceType: String, resourceId: String, grantee: String, role: String): Unit =
    await(privilegedDb.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ($resourceType, $resourceId, $grantee::uuid, $role, now())"""
    ))

  /** HEL-2014: an Output created by `creator` on someone else's `pipelineId` (the shared fixture always makes the
   *  creator the pipeline owner). Root id equals the pipeline id, as in `seedPipelineWithOutput`. */
  private def seedOutputOnPipeline(pipelineId: String, creator: String): String = {
    val oid = UUID.randomUUID().toString
    await(privilegedDb.run(
      sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, root_id)
             VALUES ($oid, $pipelineId, NULL, $creator::uuid, 'creator out', 'metric', '{}'::jsonb, $pipelineId)"""
    ))
    oid
  }

  /** A dashboard owned by A whose only output panel is bound to B's Output on A's pipeline; B holds the dashboard `editor`
   *  grant, so only the pipeline half of the standing predicate can remove the panel. Returns (dashboard id, pipeline id): the pipeline id lets a case add a grant on it. */
  private def dashboardWithCreatorOutputOnForeignPipeline(): (String, String) = {
    reset()
    val (pipelineId, _) = seedPipelineWithOutput(userA)
    val creatorOutput   = seedOutputOnPipeline(pipelineId, userB)
    val dash            = seedDashboard(userA, "Creator standing")
    seedPanel(dash, userA, "output", Some(creatorOutput))
    grant("dashboard", dash, userB, "editor")
    (dash, pipelineId)
  }

  private def panelOutputAccess(user: String, dashboardId: String): Vector[Option[String]] =
    req(HttpMethods.GET, s"/api/dashboards/$dashboardId/panels", user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("items").asInstanceOf[JsArray].elements.map { e =>
        e.asJsObject.fields.get("outputAccess").map(_.convertTo[String])
      }
    }

  private def listFlags(user: String, query: String = ""): Map[String, Option[JsValue]] =
    req(HttpMethods.GET, s"/api/dashboards$query", user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("items").asInstanceOf[JsArray].elements.map { e =>
        val o = e.asJsObject
        o.fields("name").convertTo[String] -> o.fields.get("hasPipelineFedPanels")
      }.toMap
    }

  "GET /api/dashboards" should {

    "flag exactly the dashboards with a bound output panel" in {
      reset()
      val (_, o1) = seedPipelineWithOutput(userA)
      val fed       = seedDashboard(userA, "Fed")
      val markdown  = seedDashboard(userA, "Markdown")
      val form      = seedDashboard(userA, "Form")
      seedDashboard(userA, "Empty")
      val mixed     = seedDashboard(userA, "Mixed")
      seedPanel(fed, userA, "output", Some(o1))
      seedPanel(markdown, userA, "text", None)
      seedPanel(form, userA, "form", None)
      seedPanel(mixed, userA, "text", None)
      seedPanel(mixed, userA, "output", Some(o1))

      listFlags(userA) shouldBe Map(
        "Fed"      -> Some(JsTrue),
        "Markdown" -> Some(JsFalse),
        "Form"     -> Some(JsFalse),
        "Empty"    -> Some(JsFalse),
        "Mixed"    -> Some(JsTrue)
      )
    }

    "not report another user's panels" in {
      reset()
      val (_, o1) = seedPipelineWithOutput(userA)
      val a = seedDashboard(userA, "A")
      seedDashboard(userB, "B")
      seedPanel(a, userA, "output", Some(o1))
      listFlags(userB) shouldBe Map("B" -> Some(JsFalse))
    }

    // HEL-2002: the flag counts only panels whose Output is live (the HEL-1863 creator-standing predicate).
    // Roles: A owns the dashboard, B created a foreign Output on B's own pipeline and holds no grant on A's
    // dashboard (so the panel is removed), C is a named viewer of the dashboard.
    "be false for the owner when every output panel's Output is removed" in {
      reset()
      val (_, foreign) = seedPipelineWithOutput(userB)
      val dash = seedDashboard(userA, "Removed only")
      seedPanel(dash, userA, "output", Some(foreign))
      listFlags(userA) shouldBe Map("Removed only" -> Some(JsFalse))
      // parity with the panel list: every output panel of this dashboard reports removed
      panelOutputAccess(userA, dash) shouldBe Vector(Some("removed"))
    }

    "be false for a named grantee listing a dashboard whose every Output panel is removed" in {
      reset()
      val (_, foreign) = seedPipelineWithOutput(userB)
      val dash = seedDashboard(userA, "Removed shared")
      seedPanel(dash, userA, "output", Some(foreign))
      grant("dashboard", dash, userC, "viewer")
      listFlags(userC, "?include=shared") shouldBe Map("Removed shared" -> Some(JsFalse))
      panelOutputAccess(userC, dash) shouldBe Vector(Some("removed"))
    }

    "be false when the creator's editor grant on the dashboard was revoked (viewer only)" in {
      reset()
      val (_, foreign) = seedPipelineWithOutput(userB)
      val dash = seedDashboard(userA, "Viewer creator")
      seedPanel(dash, userA, "output", Some(foreign))
      grant("dashboard", dash, userB, "viewer")
      listFlags(userA) shouldBe Map("Viewer creator" -> Some(JsFalse))
    }

    "be true when one live Output panel sits beside a removed one" in {
      reset()
      val (_, live)    = seedPipelineWithOutput(userA)
      val (_, foreign) = seedPipelineWithOutput(userB)
      val dash = seedDashboard(userA, "Live and removed")
      seedPanel(dash, userA, "output", Some(foreign))
      seedPanel(dash, userA, "output", Some(live))
      listFlags(userA) shouldBe Map("Live and removed" -> Some(JsTrue))
      panelOutputAccess(userA, dash).toSet shouldBe Set(Some("removed"), None)
    }

    "be true for a named grantee listing a dashboard whose Output is live" in {
      reset()
      val (_, live) = seedPipelineWithOutput(userA)
      val dash = seedDashboard(userA, "Live shared")
      seedPanel(dash, userA, "output", Some(live))
      grant("dashboard", dash, userC, "viewer")
      grant("dashboard", dash, userB, "editor")
      listFlags(userC, "?include=shared") shouldBe Map("Live shared" -> Some(JsTrue))
      listFlags(userB, "?include=shared") shouldBe Map("Live shared" -> Some(JsTrue))
    }

    // HEL-2014: the pipeline half of the standing predicate. Listed as owner A (A's own list), so the dashboard half
    // passes for B's Output (B is a dashboard editor) and only B's missing pipeline editor standing can remove it.
    "be false when the creator holds the dashboard editor grant but no grant on the Output's pipeline" in {
      val (dash, _) = dashboardWithCreatorOutputOnForeignPipeline()
      listFlags(userA) shouldBe Map("Creator standing" -> Some(JsFalse))
      panelOutputAccess(userA, dash) shouldBe Vector(Some("removed"))
    }

    "be false when the creator holds only a viewer grant on the Output's pipeline" in {
      val (dash, pipelineId) = dashboardWithCreatorOutputOnForeignPipeline()
      grant("pipeline", pipelineId, userB, "viewer")
      listFlags(userA) shouldBe Map("Creator standing" -> Some(JsFalse))
      panelOutputAccess(userA, dash) shouldBe Vector(Some("removed"))
    }

    // Positive control: same fixture with a pipeline editor grant is live, so the two cases above are red only for the
    // missing pipeline half, not for a broken dashboard half or join.
    "be true when the creator holds an editor grant on the Output's pipeline" in {
      val (dash, pipelineId) = dashboardWithCreatorOutputOnForeignPipeline()
      grant("pipeline", pipelineId, userB, "editor")
      listFlags(userA) shouldBe Map("Creator standing" -> Some(JsTrue))
      panelOutputAccess(userA, dash) shouldBe Vector(None)
    }

    "omit the flag on create and rename responses" in {
      reset()
      val created = req(HttpMethods.POST, "/api/dashboards", userA, Some("""{"name":"Fresh"}""")) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject
      }
      created.fields.contains("hasPipelineFedPanels") shouldBe false
      val id = created.fields("id").convertTo[String]
      req(HttpMethods.PATCH, s"/api/dashboards/$id", userA, Some("""{"name":"Renamed"}""")) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields.contains("hasPipelineFedPanels") shouldBe false
      }
    }
  }
}
