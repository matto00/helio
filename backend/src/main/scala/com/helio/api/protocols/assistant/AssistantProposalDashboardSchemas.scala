package com.helio.api.protocols.assistant

import com.helio.api.protocols.assistant.AssistantProposalSchemaSupport.enumSchema
import com.helio.domain.panels.ChartTypes
import spray.json._

/** HEL-1983: the `propose_dashboard` schema fragments (ProposalPanel / DashboardProposal), moved verbatim out of
 *  `AssistantProposalToolSchemas`; only `DashboardProposalSchema` is shared (`propose_combined` embeds it). */
private[assistant] object AssistantProposalDashboardSchemas {

  // ── ProposalPanel / DashboardProposal (schemas/dashboards/dashboard-proposal.schema.json) ─────────────────

  private val ProposalPanelLayoutSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "x" -> JsObject("type" -> JsString("integer")),
      "y" -> JsObject("type" -> JsString("integer")),
      "w" -> JsObject("type" -> JsString("integer")),
      "h" -> JsObject("type" -> JsString("integer"))
    ),
    "required" -> JsArray(Vector("x", "y", "w", "h").map(JsString(_)))
  )

  /** HEL-1440: the four panel-level fields below are decoded but never applied (an `output` panel's data config is
   *  only `{outputId}`); the settings live on the Output's `config`. Kept accepted so existing callers do not break. */
  private val DeprecatedPanelFieldDescription: String =
    "Deprecated and ignored: this panel-level field has no effect on the applied panel; set it on the Output's " +
      "`config` instead. Still accepted so existing callers keep working."

  private def deprecatedPanelField(jsonType: String): JsObject =
    JsObject("type" -> JsString(jsonType), "deprecated" -> JsTrue, "description" -> JsString(DeprecatedPanelFieldDescription))

  private val ProposalPanelSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "title" -> JsObject("type" -> JsString("string")),
      // HEL-904 follow-on ruling (final-skeptic-wire-contract-diff-3.md item 5): the retired
      // metric/chart/table/collection/timeline visualization types are gone (Types/Metrics/Panel
      // visualization kinds deleted wholesale, no deprecation -- see the pipelines/outputs remodel
      // design doc); "output" is the sole data-bindable placement kind now. Matches
      // schemas/dashboards/dashboard-proposal.schema.json's own `type` enum exactly (no `divider`
      // here either -- excluded from the proposal flow's agent-facing type set as purely
      // presentational chrome, per the AGENT_SURFACE_EXCLUSIONS table in
      // scripts/lib/agentFacingPanelTypes.mjs). `form` joins
      // this set (HEL-1083 design.md D7) with no carve-out beside `divider` --
      // compared set-equal in BOTH directions against the proposal JSON schema
      // by check-schema-drift.mjs, so omitting it here fails check:schemas.
      "type" -> enumSchema("text", "markdown", "image", "output", "form"),
      "outputId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Required for output panels; must be an existing pipeline-output Output id returned by " +
            "find/get_resource (or, inside propose_combined only, the literal sentinel " +
            "\"$pipelineOutput\"). Omitted for text/markdown/image."
        )
      ),
      // HEL-1148: the source-binding twin of `outputId`. Matches dashboard-proposal.schema.json.
      "dataSourceId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Required for form panels (and only form panels): the id of a caller-owned DATASET source the form " +
            "appends rows to, returned by find/get_resource. Set it as this top-level field, never as " +
            "config.dataSourceId. A form with none, a non-dataset source, or another tenant's source is rejected."
        )
      ),
      "fieldMapping" -> deprecatedPanelField("object"),
      "aggregation"  -> deprecatedPanelField("object"),
      "content"      -> JsObject("type" -> JsString("string")),
      "url"          -> JsObject("type" -> JsString("string")),
      "orientation"  -> enumSchema("horizontal", "vertical"),
      "chartType"    -> enumSchema(ChartTypes.All: _*),
      "xAxisLabel"   -> JsObject("type" -> JsString("string")),
      "yAxisLabel"   -> JsObject("type" -> JsString("string")),
      "seriesColors" -> JsObject("type" -> JsString("array"), "items" -> JsObject("type" -> JsString("string"))),
      "label"        -> deprecatedPanelField("string"),
      "unit"         -> deprecatedPanelField("string"),
      "sort"         -> enumSchema("asc", "desc"),
      "layout"       -> ProposalPanelLayoutSchema,
      "config"       -> JsObject("type" -> JsString("object")),
      "controls" -> JsObject(
        "type" -> JsString("array"),
        "description" -> JsString(
          "Output panels only: [{kind, column, label?, id?, defaultValue?}]. A control is eligible only for a " +
            "kind its column's controlKinds lists in the Output's filter capabilities; an ineligible one is rejected."
        ),
        "items" -> JsObject(
          "type" -> JsString("object"),
          "properties" -> JsObject(
            "id"           -> JsObject("type" -> JsString("string")),
            "kind"         -> enumSchema("date-range", "dropdown", "numeric-range", "text"),
            "column"       -> JsObject("type" -> JsString("string")),
            "label"        -> JsObject("type" -> JsString("string")),
            "defaultValue" -> JsObject()
          ),
          "required" -> JsArray(Vector(JsString("kind"), JsString("column")))
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("title"), JsString("type")))
  )

  // HEL-700 design.md D2/D3 — one fully-formed propose_dashboard call, decode-pinned by
  // AssistantProposalToolSchemasSpec against `dashboardProposalFormat`. "dt_example_from_find" is an
  // obviously-synthetic placeholder id, never a real Output id.
  private val DashboardProposalExample: JsValue =
    """{
      "dashboardName": "Q1 Revenue",
      "panels": [
        {
          "title": "Total Revenue",
          "type": "output",
          "outputId": "dt_example_from_find"
        }
      ]
    }""".parseJson

  // HEL-1148: a worked form example (the flat `dataSourceId` binding), decode-pinned alongside the
  // output example above. "ds_example_from_find" is an obviously-synthetic placeholder id.
  private val DashboardProposalFormExample: JsValue =
    """{
      "dashboardName": "Order intake",
      "panels": [
        {
          "title": "Order form",
          "type": "form",
          "dataSourceId": "ds_example_from_find",
          "config": {
            "fields": [ { "sourceField": "quantity", "control": "number" } ],
            "submit": { "writeMode": "append" }
          }
        }
      ]
    }""".parseJson

  private[assistant] val DashboardProposalSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "dashboardName" -> JsObject("type" -> JsString("string")),
      "panels"        -> JsObject("type" -> JsString("array"), "items" -> ProposalPanelSchema),
      // HEL-2084: written out in full in AssistantProposalAppearanceSchema (no `$ref` in a Claude tool schema).
      "appearance"    -> AssistantProposalAppearanceSchema.AppearanceSchema
    ),
    "required" -> JsArray(Vector(JsString("dashboardName"), JsString("panels"))),
    "examples" -> JsArray(Vector(DashboardProposalExample, DashboardProposalFormExample))
  )
}
