package com.helio.services.patchsets

import com.helio.api.JsonProtocols
import com.helio.api.protocols.dashboards.{DashboardAppearanceResponse, DashboardResponse}
import com.helio.domain.model._
import com.helio.services.dashboards.DashboardServiceValidation
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant

/** HEL-2029 D2: every backend path that rebuilds a dashboard appearance keeps the canvas exactly: patch-set undo inverse,
 *  apply rollback, the undo conflict check's equality, the target fingerprint and the preview projection's validation. */
class DashboardCanvasPathsSpec extends AnyWordSpec with Matchers with JsonProtocols {

  private val gradient = DashboardCanvas.Gradient(Vector("#112233", "#445566", "#778899"), "radial")
  private val texture  = DashboardCanvas.Texture("paper")
  private val image    = DashboardCanvas.Image("3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90", "contain")

  private def dashboard(appearance: DashboardAppearance): Dashboard = {
    val now = Instant.parse("2026-12-10T00:00:00Z")
    Dashboard(DashboardId("d"), "D", ResourceMeta("u", now, now), appearance, DashboardLayout.Default, UserId("u"))
  }

  private val cases: Seq[(String, Option[DashboardCanvas])] =
    Seq(
      "gradient" -> Some(gradient),
      "texture"  -> Some(texture),
      "image"    -> Some(image),
      "none"     -> None
    )

  cases.foreach { case (name, canvas) =>
    val appearance = DashboardAppearance("#20232f", "transparent", canvas)

    s"undo inverse ($name)" should {
      "restore the canvas the response carried, through the update validation" in {
        val response = DashboardResponse.fromDomain(dashboard(appearance))
        val inverse  = PatchSetUndoInverse.fullDashboardInverse(response)
        DashboardServiceValidation.validateDashboardUpdateRequest(inverse).map(_._2) shouldBe Right(Some(appearance))
      }
    }

    s"apply rollback inverse ($name)" should {
      "restore the prior canvas, through the update validation" in {
        val inverse = PatchSetApplyRollback.fullDashboardInverse(dashboard(appearance))
        DashboardServiceValidation.validateDashboardUpdateRequest(inverse).map(_._2) shouldBe Right(Some(appearance))
      }
    }

    s"preview projection validation ($name)" should {
      "keep the canvas of an appearance update" in {
        val request = PatchSetApplyRollback.fullDashboardInverse(dashboard(appearance))
        DashboardServiceValidation.validateDashboardUpdateRequest(request).map(_._2.flatMap(_.canvas)) shouldBe Right(canvas)
      }
    }

    s"undo conflict check equality ($name)" should {
      "match a journaled response read back from JSON" in {
        val live      = DashboardAppearanceResponse.fromDomain(appearance)
        val journaled = DashboardResponse.fromDomain(dashboard(appearance)).toJson.convertTo[DashboardResponse].appearance
        journaled shouldBe live
      }
    }
  }

  "an appearance with no canvas" should {
    "serialise with exactly its two pre-deploy keys, in the response and the stored column" in {
      val response = DashboardAppearanceResponse.fromDomain(DashboardAppearance("#20232f", "#263040"))
      response.toJson.asJsObject.fields.keySet shouldBe Set("background", "gridBackground")
      DashboardAppearance("#20232f", "#263040").toJson.asJsObject.fields.keySet shouldBe Set("background", "gridBackground")
    }

    "fingerprint identically to a state built before the field existed" in {
      val before = JsObject("name" -> JsString("D"), "appearance" -> JsObject("background" -> JsString("#20232f"), "gridBackground" -> JsString("#263040")), "layout" -> JsObject())
      val after = JsObject(
        "name"       -> JsString("D"),
        "appearance" -> DashboardAppearanceResponse.fromDomain(DashboardAppearance("#20232f", "#263040")).toJson,
        "layout"     -> JsObject()
      )
      PatchSetTargetFingerprint.of("dashboard", after) shouldBe PatchSetTargetFingerprint.of("dashboard", before)
    }
  }

  "a canvas" should {
    "change the dashboard fingerprint" in {
      def state(a: DashboardAppearance) = JsObject("name" -> JsString("D"), "appearance" -> DashboardAppearanceResponse.fromDomain(a).toJson, "layout" -> JsObject())
      PatchSetTargetFingerprint.of("dashboard", state(DashboardAppearance("#20232f", "#263040", Some(gradient)))) should not be
        PatchSetTargetFingerprint.of("dashboard", state(DashboardAppearance("#20232f", "#263040")))
    }
  }
}
