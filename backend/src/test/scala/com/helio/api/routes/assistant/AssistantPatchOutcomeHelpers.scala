package com.helio.api.routes.assistant

import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.util.UUID

/** HEL-2043: request builders and seeders shared by the patch-set proposal-outcome specs (apply, links, failures). Everything goes
 *  through the real routes, so what a spec seeds is what a user would have. */
trait AssistantPatchOutcomeHelpers { self: AssistantProposalOutcomeSpecBase =>

  protected def idOf(r: String): String = r.parseJson.asJsObject.fields("id").convertTo[String]

  protected def newDashboard(name: String): String = {
    var id = ""
    authed(Post("/api/dashboards", json(s"""{"name":"$name"}"""))) ~> routes ~> check { id = idOf(responseAs[String]) }
    id
  }

  protected def newPanel(dashboardId: String, title: String): String = {
    var id = ""
    authed(Post("/api/panels", json(s"""{"dashboardId":"$dashboardId","title":"$title","type":"text"}"""))) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      id = idOf(responseAs[String])
    }
    id
  }

  /** A pipeline over a seeded dataset root with one `limit` step and one table Output bound to that step: `(pipeline, step, output)`. */
  protected def newPipelineWithStepAndOutput(name: String): (String, String, String) = {
    val source = seedDatasetSource()
    var pipeline, step, output = ""
    authed(Post("/api/pipelines", json(s"""{"name":"$name","roots":[{"sourceId":"$source"}]}"""))) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      pipeline = idOf(responseAs[String])
    }
    authed(Post(s"/api/pipelines/$pipeline/steps", json("""{"type":"limit","config":{"count":10}}"""))) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      step = idOf(responseAs[String])
    }
    authed(Post(s"/api/pipelines/$pipeline/outputs", json(s"""{"name":"$name Output","kind":"table","nodeStepId":"$step"}"""))) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      output = idOf(responseAs[String])
    }
    (pipeline, step, output)
  }

  protected def renameEdit(id: String, name: String, fingerprint: Option[String] = None): String = {
    val fp = fingerprint.fold("")(f => s""","fingerprint":"$f"""")
    s"""{"target":{"kind":"dashboard","id":"$id"$fp},"op":"update","patch":{"name":"$name"}}"""
  }
  protected def patchSet(edits: String*): String = s"""{"edits":[${edits.mkString(",")}]}"""
  protected def seedPatch(conv: String, toolUseId: String, proposalId: String, edits: String): Unit =
    seedProposal(conv, toolUseId, "propose_patch_set", edits, s"""{"proposalId":"$proposalId","edits":[]}""")
  protected def seedPatch(conv: String, toolUseId: String, edits: String): Unit = seedPatch(conv, toolUseId, UUID.randomUUID().toString, edits)
  protected def patchBody(ps: String) = s"""{"patchSet":$ps}"""
  protected def outcome(r: String): JsObject = r.parseJson.asJsObject.fields("outcome").asJsObject

  protected def linksOf(o: JsObject): Vector[(String, String)] =
    o.fields("links").convertTo[Vector[JsObject]].map(l => l.fields("kind").convertTo[String] -> l.fields("id").convertTo[String])
  protected def notesOf(o: JsObject): Vector[String] = o.fields("notes").convertTo[Vector[String]]

  /** Applies a patch set through the assistant route and returns the recorded outcome (status 200 asserted). */
  protected def applyPatchOutcome(conv: String, toolUseId: String, edits: String): JsObject = {
    seedPatch(conv, toolUseId, edits)
    var o = JsObject.empty
    applyReq(conv, toolUseId, patchBody(edits)) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      o = outcome(responseAs[String])
    }
    o
  }
}
