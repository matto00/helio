package com.helio.api.protocols.assistant

import com.helio.api.protocols.assistant.AssistantProposalPipelineSchemas.{InsightExistingPipelineReadsDoc, OutputShapeDoc, PipelineProposalSourceSchema}
import com.helio.api.protocols.assistant.AssistantProposalSchemaSupport.enumSchema
import com.helio.domain.patchsets.PatchSetTargetKinds
import com.helio.services.pipelines.OutputConfigValidation
import spray.json._

/** HEL-1983: the `propose_patch_set` schema fragments (edit target, edit, examples), moved verbatim out of
 *  `AssistantProposalToolSchemas`; only `PatchSetSchema` is shared. */
private[assistant] object AssistantProposalPatchSetSchemas {

  // ── PatchSet (schemas/patch-sets/patch-set.schema.json) ────────────────────────────────────────────────────

  private val EditTargetSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "kind" -> enumSchema(PatchSetTargetKinds.All: _*),
      "id"   -> JsObject("type" -> JsString("string"), "description" -> JsString("The existing resource's id. Required for update/delete; omit for create.")),
      "parentId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Names the existing parent of a CHILD resource being created. Required ONLY for a pipelineStep create (the " +
            "pipeline's id) and an output create (the pipeline's id). Omit it for every other create -- in particular a " +
            "panel create takes its dashboard from patch.dashboardId, NOT from here -- and for update/delete."
        )
      ),
      "ref" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Create edits only: a short name (a-z, 0-9, _ or -, starting with a letter, max 32) so a LATER panel create in " +
            "the same set can bind to what this creates, with patch.config.outputId = \"$ref:<ref>\". Only output " +
            "creates can be referenced; the ref must come before the panel that uses it."
        )
      ),
      "fingerprint" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Server-assigned. Omit; any value sent is discarded."
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("kind")))
  )

  private val EditSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "target" -> EditTargetSchema,
      "op"     -> enumSchema("update", "delete", "create"),
      "patch" -> JsObject(
        "type" -> JsString("object"),
        "description" -> JsString(
          "Partial update/create body matching target.kind's existing update-request/create-request shape. Absent for " +
            "delete edits. target.id is required for update/delete. " +
            "panel create: { dashboardId, title, type: \"output\", config: { outputId } } -- dashboardId is the EXISTING " +
            "dashboard's id (get_resource on the dashboard), outputId is an Output's id or \"$ref:<ref>\" of an earlier " +
            "output create; a panel NEVER carries fieldMapping/aggregation (they are rejected). " +
            "output create (target.parentId = the pipeline's id): { name, kind, nodeStepId, config } -- nodeStepId MUST be " +
            "a step id of that pipeline whose outputSchema (get_resource on the pipeline) has every column the " +
            "config.fieldMapping names. " + OutputShapeDoc + " " +
            "A pipelineStep create's patch must ALSO set attachAsTail: true to add a SIBLING lane off " +
            "patch.parentStepId -- omitting it instead SPLICES the new step in directly after " +
            "patch.parentStepId, reparenting that step's existing children onto the new step (a " +
            "trunk insertion, not a new lane). For target.kind \"output\" update, patch is " +
            "{ name?, config? } and patch.config is shallow-merged: " + OutputConfigValidation.KeysDoc + " " + InsightExistingPipelineReadsDoc
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("target"), JsString("op")))
  )

  // HEL-700 design.md D2/D3 — an update edit with `target.id` present (required for update/delete)
  // and `patch` matching that kind's existing update-request shape. Decode-pinned against
  // `patchSetFormat`. "panel_example_from_find" is an obviously-synthetic placeholder id.
  private val PatchSetExample: JsValue =
    """{
      "summary": "Rename the revenue panel",
      "edits": [
        {
          "target": { "kind": "panel", "id": "panel_example_from_find" },
          "op": "update",
          "patch": { "title": "Total Revenue (USD)" }
        }
      ]
    }""".parseJson

  // HEL-1639 D7: the worked case the whole change is about -- add chart Outputs to an EXISTING pipeline at the node that
  // has the columns, and bind new panels on the EXISTING dashboard, in ONE proposal. Decode-pinned like the others.
  private val PatchSetOutputAndPanelExample: JsValue =
    """{
      "summary": "Add a wins chart to the Standings dashboard",
      "edits": [
        {
          "target": { "kind": "output", "parentId": "pipeline_example_from_get_resource", "ref": "wins" },
          "op": "create",
          "patch": {
            "name": "Wins by team",
            "kind": "chart",
            "nodeStepId": "step_example_with_display_name",
            "config": { "chartType": "bar", "fieldMapping": { "xAxis": "display_name", "yAxis": "settings.wins" } }
          }
        },
        {
          "target": { "kind": "panel" },
          "op": "create",
          "patch": {
            "dashboardId": "dashboard_example_from_find",
            "title": "Wins by team",
            "type": "output",
            "config": { "outputId": "$ref:wins" }
          }
        }
      ]
    }""".parseJson

  private[assistant] val PatchSetSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "summary" -> JsObject("type" -> JsString("string")),
      "edits"   -> JsObject("type" -> JsString("array"), "items" -> EditSchema),
      "proposalId" -> JsObject("type" -> JsString("string"), "description" -> JsString("Server-assigned. Omit."))
    ),
    "required" -> JsArray(Vector(JsString("edits"))),
    "examples" -> JsArray(Vector(PatchSetOutputAndPanelExample, PatchSetExample))
  )
}
