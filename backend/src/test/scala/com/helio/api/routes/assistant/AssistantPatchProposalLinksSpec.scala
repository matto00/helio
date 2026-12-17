package com.helio.api.routes.assistant

import spray.json._

/** HEL-2043 design D4: one case per row of the patch-set links mapping, applied through the assistant route against the REAL
 *  services. A mapping that resolved the wrong id (or none) fails here: each case names the link it expects by kind and id.
 *  The rows already covered in `AssistantPatchProposalOutcomeSpec` (panel create, dashboard create and delete, pipeline create)
 *  stay there. */
class AssistantPatchProposalLinksSpec extends AssistantProposalOutcomeSpecBase with AssistantPatchOutcomeHelpers {

  private def stepEdit(op: String, target: String, patch: String = "") =
    s"""{"target":{"kind":"pipelineStep",$target},"op":"$op"${if (patch.isEmpty) "" else s""","patch":$patch"""}}"""
  private def outputEdit(op: String, target: String, patch: String = "") =
    s"""{"target":{"kind":"output",$target},"op":"$op"${if (patch.isEmpty) "" else s""","patch":$patch"""}}"""
  private def extraStep(pipeline: String): String = {
    var id = ""
    authed(Post(s"/api/pipelines/$pipeline/steps", json("""{"type":"limit","config":{"count":3}}"""))) ~> routes ~> check { id = idOf(responseAs[String]) }
    id
  }

  private def appliedWith(conv: String, tu: String, edits: String): JsObject = {
    val o = applyPatchOutcome(conv, tu, edits)
    withClue(o.compactPrint)(o.fields("status") shouldBe JsString("applied"))
    o
  }

  "the links of a patch-set outcome (D4), remaining rows" should {
    "link a panel update to the dashboard that holds the panel" in {
      val dash  = newDashboard("Panel Update Parent")
      val panel = newPanel(dash, "Before")
      val o = appliedWith(newConversation(), "tu_l1", patchSet(s"""{"target":{"kind":"panel","id":"$panel"},"op":"update","patch":{"title":"After"}}"""))
      linksOf(o) shouldBe Vector("dashboard" -> dash)
    }

    "link a panel delete to the dashboard that held the panel" in {
      val dash  = newDashboard("Panel Delete Parent")
      val panel = newPanel(dash, "Doomed")
      val o = appliedWith(newConversation(), "tu_l2", patchSet(s"""{"target":{"kind":"panel","id":"$panel"},"op":"delete"}"""))
      linksOf(o) shouldBe Vector("dashboard" -> dash)
    }

    "link a dashboard update to the dashboard" in {
      val dash = newDashboard("Dashboard Update")
      val o = appliedWith(newConversation(), "tu_l3", patchSet(renameEdit(dash, "Dashboard Updated")))
      linksOf(o) shouldBe Vector("dashboard" -> dash)
      o.fields("links").convertTo[Vector[JsObject]].head.fields("name") shouldBe JsString("Dashboard Updated")
    }

    "link a pipeline step create to its pipeline (the target's parent)" in {
      val (pipeline, _, _) = newPipelineWithStepAndOutput("Step Create Pipe")
      val o = appliedWith(newConversation(), "tu_l4", patchSet(stepEdit("create", s""""parentId":"$pipeline"""", """{"type":"limit","config":{"count":5}}""")))
      linksOf(o) shouldBe Vector("pipeline" -> pipeline)
    }

    "link a pipeline step update to the pipeline that owns the step" in {
      val (pipeline, step, _) = newPipelineWithStepAndOutput("Step Update Pipe")
      val o = appliedWith(newConversation(), "tu_l5", patchSet(stepEdit("update", s""""id":"$step"""", """{"config":{"count":5}}""")))
      linksOf(o) shouldBe Vector("pipeline" -> pipeline)
    }

    "link a pipeline step delete to the pipeline that owned the step" in {
      val (pipeline, _, _) = newPipelineWithStepAndOutput("Step Delete Pipe")
      val spare = extraStep(pipeline)
      val o = appliedWith(newConversation(), "tu_l6", patchSet(stepEdit("delete", s""""id":"$spare"""")))
      linksOf(o) shouldBe Vector("pipeline" -> pipeline)
    }

    "link an Output create to its pipeline (the target's parent)" in {
      val (pipeline, step, _) = newPipelineWithStepAndOutput("Output Create Pipe")
      val o = appliedWith(newConversation(), "tu_l7", patchSet(outputEdit("create", s""""parentId":"$pipeline"""", s"""{"name":"Another","kind":"table","nodeStepId":"$step"}""")))
      linksOf(o) shouldBe Vector("pipeline" -> pipeline)
    }

    "link an Output update to the pipeline that owns the Output" in {
      val (pipeline, _, output) = newPipelineWithStepAndOutput("Output Update Pipe")
      val o = appliedWith(newConversation(), "tu_l8", patchSet(outputEdit("update", s""""id":"$output"""", """{"name":"Renamed Output"}""")))
      linksOf(o) shouldBe Vector("pipeline" -> pipeline)
    }

    "link an Output delete to the pipeline that owned the Output" in {
      val (pipeline, _, output) = newPipelineWithStepAndOutput("Output Delete Pipe")
      val o = appliedWith(newConversation(), "tu_l9", patchSet(outputEdit("delete", s""""id":"$output"""")))
      linksOf(o) shouldBe Vector("pipeline" -> pipeline)
    }

    "link a data source create to the created source, by its new id" in {
      val create = """{"target":{"kind":"dataSource"},"op":"create","patch":{"name":"Created Source","type":"dataset","columns":[{"name":"value","type":"integer"}],"rows":[[1]]}}"""
      val o = appliedWith(newConversation(), "tu_l10", patchSet(create))
      val links = o.fields("links").convertTo[Vector[JsObject]]
      links.map(_.fields("kind")) shouldBe Vector(JsString("dataSource"))
      links.head.fields("name") shouldBe JsString("Created Source")
      links.head.fields("id").convertTo[String] should not be empty
    }

    "link a data source update to the source" in {
      val source = seedDatasetSource()
      val o = appliedWith(newConversation(), "tu_l11", patchSet(s"""{"target":{"kind":"dataSource","id":"$source"},"op":"update","patch":{"name":"Renamed Source"}}"""))
      linksOf(o) shouldBe Vector("dataSource" -> source)
      o.fields("links").convertTo[Vector[JsObject]].head.fields("name") shouldBe JsString("Renamed Source")
    }

    "note a data source delete without a link" in {
      val source = seedDatasetSource()
      val o = appliedWith(newConversation(), "tu_l12", patchSet(s"""{"target":{"kind":"dataSource","id":"$source"},"op":"delete"}"""))
      linksOf(o) shouldBe Vector.empty
      notesOf(o).map(_.startsWith("Deleted data source")) shouldBe Vector(true)
    }

    "note a pipeline delete without a link" in {
      val (pipeline, _, _) = newPipelineWithStepAndOutput("Pipeline To Delete")
      val o = appliedWith(newConversation(), "tu_l13", patchSet(s"""{"target":{"kind":"pipeline","id":"$pipeline"},"op":"delete"}"""))
      linksOf(o) shouldBe Vector.empty
      notesOf(o) shouldBe Vector("Deleted pipeline Pipeline To Delete")
    }

    "link each pipeline once when several edits touch it, in edit order" in {
      val (pipeline, step, output) = newPipelineWithStepAndOutput("Dedup Pipe")
      val dash = newDashboard("Dedup Board")
      val o = appliedWith(newConversation(), "tu_l14", patchSet(
        stepEdit("update", s""""id":"$step"""", """{"config":{"count":4}}"""),
        renameEdit(dash, "Dedup Board Renamed"),
        outputEdit("update", s""""id":"$output"""", """{"name":"Dedup Output Renamed"}""")
      ))
      linksOf(o) shouldBe Vector("pipeline" -> pipeline, "dashboard" -> dash)
    }
  }
}
