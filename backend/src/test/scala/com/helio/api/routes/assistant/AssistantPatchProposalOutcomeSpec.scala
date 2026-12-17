package com.helio.api.routes.assistant

import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.util.UUID

/** HEL-2043: patch-set proposals through the apply route. A patch set is the one kind with a stale check, a
 *  server-minted `proposalId` and links per edit (D4), so it gets its own spec. */
class AssistantPatchProposalOutcomeSpec extends AssistantProposalOutcomeSpecBase with AssistantPatchOutcomeHelpers {

  private def previewFingerprint(edits: String): String = {
    var fp = ""
    authed(Post("/api/patch-sets/preview", json(edits))) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      fp = responseAs[String].parseJson.asJsObject.fields("edits").convertTo[Vector[JsObject]].head.fields("fingerprint").convertTo[String]
    }
    fp
  }
  private def body(ps: String) = patchBody(ps)

  "a patch-set proposal" should {
    "apply with fresh fingerprints, record `applied`, link the dashboard and carry the application id" in {
      val dash = newDashboard("Patch Target")
      val conv = newConversation()
      val stamped = renameEdit(dash, "Patched Name", Some(previewFingerprint(patchSet(renameEdit(dash, "Patched Name")))))
      seedPatch(conv, "tu_p1", UUID.randomUUID().toString, patchSet(renameEdit(dash, "Patched Name")))
      applyReq(conv, "tu_p1", body(patchSet(stamped))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("applied")
        linksOf(o) shouldBe Vector("dashboard" -> dash)
        o.fields.get("applicationId") should not be empty
      }
    }

    "answer 409 `applied` (not PATCH_SET_STALE) for a second apply carrying the OLD fingerprints" in {
      val dash = newDashboard("Old Prints")
      val conv = newConversation()
      val stamped = renameEdit(dash, "Old Prints Renamed", Some(previewFingerprint(patchSet(renameEdit(dash, "Old Prints Renamed")))))
      seedPatch(conv, "tu_p2", UUID.randomUUID().toString, patchSet(renameEdit(dash, "Old Prints Renamed")))
      applyReq(conv, "tu_p2", body(patchSet(stamped))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      applyReq(conv, "tu_p2", body(patchSet(stamped))) ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[String].parseJson.asJsObject.fields.get("code") should not be Some(JsString("PATCH_SET_STALE"))
        outcome(responseAs[String]).fields("status") shouldBe JsString("applied")
      }
    }

    "answer 409 PATCH_SET_STALE with the stale targets and record nothing when the target changed after the preview" in {
      val dash = newDashboard("Stale Target")
      val conv = newConversation()
      val stamped = renameEdit(dash, "Stale Renamed", Some(previewFingerprint(patchSet(renameEdit(dash, "Stale Renamed")))))
      seedPatch(conv, "tu_p3", UUID.randomUUID().toString, patchSet(renameEdit(dash, "Stale Renamed")))
      authed(Patch(s"/api/dashboards/$dash", json("""{"name":"Changed elsewhere"}"""))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      applyReq(conv, "tu_p3", body(patchSet(stamped))) ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        val j = responseAs[String].parseJson.asJsObject
        j.fields("code") shouldBe JsString("PATCH_SET_STALE")
        j.fields("staleTargets").convertTo[Vector[JsValue]] should have size 1
      }
      outcomeRows(conv) shouldBe 0
    }

    "record a terminal `failed` when the proposal id was already applied elsewhere, ignoring any body proposalId" in {
      val dash = newDashboard("Already Applied")
      val conv = newConversation()
      val minted = UUID.randomUUID().toString
      seedPatch(conv, "tu_p4", minted, patchSet(renameEdit(dash, "Claimed First")))
      authed(Post("/api/patch-sets/apply", json(s"""{"proposalId":"$minted","edits":[${renameEdit(dash, "Claimed First")}]}"""))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
      val withOtherId = s"""{"proposalId":"${UUID.randomUUID()}","edits":[${renameEdit(dash, "Claimed Again")}]}"""
      applyReq(conv, "tu_p4", body(withOtherId)) ~> routes ~> check {
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsFalse
        o.fields("reason").convertTo[String] should include("already applied")
      }
    }
  }

  "the links of a patch-set outcome (D4)" should {
    "link a created dashboard by its new id, and note a deleted one without a link" in {
      val doomed = newDashboard("Doomed Board")
      val conv   = newConversation()
      val create = """{"target":{"kind":"dashboard"},"op":"create","patch":{"name":"Created By Patch"}}"""
      val delete = s"""{"target":{"kind":"dashboard","id":"$doomed"},"op":"delete"}"""
      seedPatch(conv, "tu_p5", UUID.randomUUID().toString, patchSet(create, delete))
      applyReq(conv, "tu_p5", body(patchSet(create, delete))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("applied")
        val links = o.fields("links").convertTo[Vector[JsObject]]
        links.map(_.fields("kind")) shouldBe Vector(JsString("dashboard"))
        links.head.fields("name") shouldBe JsString("Created By Patch")
        o.fields("notes").convertTo[Vector[String]] shouldBe Vector("Deleted dashboard Doomed Board")
      }
    }

    "link the dashboard of a created panel" in {
      val dash = newDashboard("Panel Parent")
      val conv = newConversation()
      val panel = s"""{"target":{"kind":"panel"},"op":"create","patch":{"dashboardId":"$dash","title":"Added","type":"text"}}"""
      seedPatch(conv, "tu_p6", UUID.randomUUID().toString, patchSet(panel))
      applyReq(conv, "tu_p6", body(patchSet(panel))) ~> routes ~> check {
        val o = outcome(responseAs[String])
        linksOf(o) shouldBe Vector("dashboard" -> dash)
      }
    }

    "link the pipeline of a created pipeline" in {
      val conv = newConversation()
      val source = seedDatasetSource()
      val create =
        s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"Patch Pipe","roots":[{"sourceId":"$source"}],"steps":[],"outputs":[]}}"""
      seedPatch(conv, "tu_p7", UUID.randomUUID().toString, patchSet(create))
      applyReq(conv, "tu_p7", body(patchSet(create))) ~> routes ~> check {
        val o = outcome(responseAs[String])
        o.fields("links").convertTo[Vector[JsObject]].map(_.fields("kind")) shouldBe Vector(JsString("pipeline"))
      }
    }
  }
}
