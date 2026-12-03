package com.helio.api.protocols.assistant

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{OutputKind, PipelineStepKind}
import com.helio.domain.panels.{ChartTypes, OutputBindingSpec}
import com.helio.domain.patchsets.PatchSetTargetKinds
import com.helio.services.pipelines.OutputConfigValidation
import com.helio.infrastructure.ai.ClaudeTool
import spray.json._

/** JSON-Schema `inputSchema`s for the 4 `propose_*` `ClaudeTool`s (HEL-662 tasks.md 2.4), plus
 *  `test_connection` (HEL-756 tasks.md 1.1) — each mirrors the matching JSON Schema file under
 *  `schemas/` closely enough for Claude's function-calling contract (property names/types/enums),
 *  reusing the SAME hand-rolled-`JsObject` style `WorkspaceAssistantTools` already established for
 *  `find`/`get_resource`. Not a byte-for-byte copy of the JSON Schema files: `$defs`/`$ref`/
 *  `additionalProperties: false` are 2020-12 machinery a tool-call `input_schema` doesn't need —
 *  nested fragments are inlined directly instead.
 *
 *  HEL-700 design.md D2: each schema below also carries a top-level `"examples"` array — one
 *  fully-formed input, authored as a compact parsed-string-literal (`"""...""".parseJson`), never a
 *  hand-rolled `JsObject` tree (unreadable for a whole dashboard/pipeline/patch-set payload). Every
 *  entry is pinned by a decode-round-trip test in `AssistantProposalToolSchemasSpec` through the SAME
 *  `convertTo[T]` path a real `tool_use.input` hits (`AssistantToolExecutor.decode`) — an example
 *  cannot silently drift from the protocol without a red test. Every id in an example is an
 *  obviously-synthetic placeholder (design.md D3) — never a real, dereferenceable resource id.
 *
 *  `private[protocols]`: only `AssistantProtocol` (same package, `object AssistantProtocol extends
 *  AssistantProposalToolSchemas`) needs these vals directly; split into this file purely to keep
 *  `AssistantProtocol.scala` inside CONTRIBUTING's ~250-line soft budget. */
private[protocols] trait AssistantProposalToolSchemas {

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

  private val DashboardProposalSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "dashboardName" -> JsObject("type" -> JsString("string")),
      "panels"        -> JsObject("type" -> JsString("array"), "items" -> ProposalPanelSchema)
    ),
    "required" -> JsArray(Vector(JsString("dashboardName"), JsString("panels"))),
    "examples" -> JsArray(Vector(DashboardProposalExample, DashboardProposalFormExample))
  )

  /** HEL-1639 D3/D7: how an Output's chart/table shape is written, generated from the binding specs so it cannot drift:
   *  `config.fieldMapping` maps each slot to a column name that exists AT the Output's node. */
  private val OutputShapeDoc: String = {
    val slots = OutputBindingSpec.All.map { spec =>
      val required = spec.requiredSlots
      val optional = spec.optionalSlots.map(_ + "?")
      val all      = required ++ optional
      s"${OutputKind.asString(spec.outputKind)}: ${if (all.isEmpty) "no slots" else all.mkString(", ")}"
    }
    "An Output's shape lives in its config: config.fieldMapping maps each slot to a column name that exists at the " +
      s"Output's node (slots -- ${slots.mkString("; ")}), and a chart also sets config.chartType. A panel never carries fieldMapping."
  }

  // ── PipelineProposal (schemas/pipelines/pipeline-proposal.schema.json) ───────────────────────────────────

  private val PipelineProposalSourceSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "description" -> JsString(
      "One pipeline root. EITHER an existing data source: {sourceId} alone (no `type`), OR a new inline source: " +
        "{type, name, config}. Never both. sourceId must be a DATA SOURCE id from find; an Output id is NOT a source " +
        "(to build on an Output's data, add steps/Outputs to its pipeline with propose_patch_set)."
    ),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "sourceId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString("Existing-source branch — id of a caller-owned DataSource to reuse as-is.")
      ),
      "type" -> JsObject(
        "type" -> JsString("string"),
        "enum" -> JsArray(Vector("csv", "rest_api", "sql", "static", "dataset").map(JsString(_))),
        "description" -> JsString(
          "Inline-source branch — mutually exclusive with sourceId. csv is not supported by " +
            "propose_pipeline/validate: it requires an uploaded file byte stream this tool has no channel for."
        )
      ),
      "name" -> JsObject("type" -> JsString("string"), "description" -> JsString("Inline-source branch — the new source's display name.")),
      "config" -> JsObject(
        "type" -> JsString("object"),
        "description" -> JsString(
          "Inline-source branch — the per-kind config payload selected by type: rest_api " +
            s"{connectorId, endpoint?, method?, queryParams?, headers?, pagination?, rateLimit?, rowCap?, maxResponseBytes?} (rowCap 1..${SourceReadLimits.RowCapCeiling} raises the default run row cap, maxResponseBytes up to ${SourceReadLimits.MaxResponseBytesCeiling} bytes raises the default body limit; pagination is the " +
            "REST source's paging config, e.g. {\"style\":\"page\",\"pageSize\":100}; omit it for an unpaged API; rateLimit is {maxRetries?, maxWaitSeconds?, retryOn503?, minIntervalMs?}, a 429 retry and optional request throttle, omit it for the defaults; " +
            "connectorId must reference an " +
            "already-created Connector; auth lives on the Connector, never here — a bare 'url' legacy " +
            "shape is dual-supported but resolved ephemerally, never persisting a Connector). " +
            "If list_connectors/find found no suitable existing Connector, use newConnector instead of " +
            "connectorId/url: {name, baseUrl, authType, apiKeyName?, apiKeyPlacement?, " +
            "retrievalInstructions} — exactly one of connectorId/url/newConnector must be set. " +
            "retrievalInstructions must describe WHERE a human obtains the key for this API (e.g. " +
            "'Generate an API key at https://dashboard.stripe.com/apikeys') and must NEVER contain an " +
            "actual key value — you are never given a key to leak, and the review UI renders this " +
            "string as display-only instructions, never as a value that can flow anywhere near the " +
            "credential itself; " +
            "sql {dialect, host, port, database, user, password, query, rowCap?}; " +
            "static {columns, rows}."
        )
      ),
      "clientId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "HEL-914: request-scoped id a parentless step's rootClientId binds to when roots has " +
            "more than one element. Not persisted."
        )
      )
    )
  )

  // HEL-1639 D3: strict step shape. `type` is the registry's authorable step types (never a hand list); the `oneOf`
  // narrows `config` to the chosen op's schema (see AssistantStepSchemas, pinned to the registry by its spec).
  private val PipelineProposalStepSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "description" -> JsString(
      "One pipeline step. type MUST be one of the listed step types (there is no passthrough); config MUST match " +
        "that type's shape. Reference columns that exist at the step's input (the previous step's outputSchema)."
    ),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "clientId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Request-scoped only, never persisted -- lets a LATER step's parentStepId, or an " +
            "output's nodeStepClientId, target this step within the SAME proposal."
        )
      ),
      "type"         -> enumSchema(PipelineStepKind.Authorable.toSeq.sorted: _*),
      "config"       -> JsObject("type" -> JsString("object")),
      "parentStepId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Optional -- an EARLIER step's clientId in this same proposal to branch off. Absent " +
            "extends the trunk (parented off the previous trunk step, or the source if this is the " +
            "first step)."
        )
      ),
      "enabled" -> JsObject(
        "type" -> JsArray(Vector(JsString("boolean"), JsString("null"))),
        "description" -> JsString(
          "Optional -- whether this step is active in the pipeline. Absent/null defaults to enabled."
        )
      ),
      "rootClientId" -> JsObject(
        "type" -> JsArray(Vector(JsString("string"), JsString("null"))),
        "description" -> JsString(
          "HEL-913: names WHICH root (by its OWN clientId) a PARENTLESS step attaches to -- " +
            "required (and validated) only when the proposal names more than one root; " +
            "meaningless alongside a non-absent parentStepId."
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("clientId"), JsString("type"), JsString("config"))),
    "oneOf" -> AssistantStepSchemas.stepVariants
  )

  /** HEL-1779 D3: the `reads.outputs` rule of an insight on a NEW pipeline (`PipelineCreatePreflight` refuses any named id,
   *  there being no stored Output yet), and what applying the proposal does to an `on_run` insight. */
  private[assistant] val InsightNewPipelineReadsDoc: String =
    "insight on a new pipeline: a non-empty reads.outputs is rejected with 400 (the pipeline has no stored Output to read yet), so omit reads " +
      "(the insight then reads the other Outputs on its node) and add reads later with a propose_patch_set output update. " +
      "Applying this proposal runs the pipeline, and that run renders an insight whose refresh is on_run (the default) and is charged to the pipeline owner; " +
      "set refresh: \"manual\" (or daily) unless the user asked for the narrative now."

  /** HEL-1779 D3: the `reads.outputs` rule of an insight on an EXISTING pipeline (output create/update in a patch set). */
  private[assistant] val InsightExistingPipelineReadsDoc: String =
    "insight on an existing pipeline (output create or update): reads.outputs names stored ids (from get_resource on the pipeline) of OTHER non-insight Outputs of the same pipeline, " +
      "never a $ref: and never an Output the same patch set deletes. Creating an insight writes no render and starts no run: it renders on its next trigger " +
      "(the next real run for on_run, the daily pass for daily, a refresh for manual)."

  // HEL-907 task 1.1: a proposal's Output(s) -- zero, one, or many, each optionally targeting a
  // specific step (by clientId) rather than always the pipeline's final trunk step.
  private val PipelineProposalOutputSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "nodeStepClientId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Optional -- a step's clientId in this same proposal's steps[] to attach this Output to. " +
            "Absent means the pipeline's raw source (before any step)."
        )
      ),
      "kind" -> JsObject(
        "type" -> JsString("string"),
        "enum" -> JsArray(OutputKind.all.map(k => JsString(OutputKind.asString(k))))
      ),
      "name"   -> JsObject("type" -> JsString("string")),
      "config" -> JsObject(
        "type"        -> JsString("object"),
        "description" -> JsString(OutputShapeDoc + " " + OutputConfigValidation.KeysDoc + " " + InsightNewPipelineReadsDoc)
      ),
      "rootClientId" -> JsObject(
        "type" -> JsArray(Vector(JsString("string"), JsString("null"))),
        "description" -> JsString(
          "HEL-913: names WHICH root a root-bound Output (nodeStepClientId absent) attaches to " +
            "-- required (and validated) only when the proposal names more than one root; " +
            "meaningless alongside a non-absent nodeStepClientId."
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("kind"), JsString("name")))
  )

  // HEL-700 design.md D2/D3 — inline-source branch (`type`/`name`/`config`, no `sourceId`),
  // demonstrating source-branch exclusivity. Decode-pinned against `pipelineProposalFormat`.
  private val PipelineProposalExample: JsValue =
    """{
      "pipelineName": "Weekly Signups",
      "roots": [
        {
          "type": "rest_api",
          "name": "Signups API",
          "config": { "connectorId": "conn_example_from_find", "endpoint": "/signups", "method": "GET" }
        }
      ],
      "steps": [
        { "clientId": "s1", "type": "cast", "config": { "casts": { "signups": "integer" } } }
      ],
      "outputs": [
        { "nodeStepClientId": "s1", "kind": "table", "name": "Weekly Signups" }
      ]
    }""".parseJson

  private val PipelineProposalSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "pipelineName" -> JsObject("type" -> JsString("string")),
      "roots"        -> JsObject(
        "type" -> JsString("array"),
        "items" -> PipelineProposalSourceSchema,
        "description" -> JsString(
          "HEL-914: non-empty. One root per proposed pipeline source, in request order -- a " +
            "parentless step on a multi-root proposal MUST name its root via rootClientId " +
            "(never a silent default to roots[0])."
        )
      ),
      "steps"        -> JsObject("type" -> JsString("array"), "items" -> PipelineProposalStepSchema),
      "outputs"      -> JsObject(
        "type" -> JsString("array"),
        "items" -> PipelineProposalOutputSchema,
        "description" -> JsString("Optional -- omit or leave empty to create the pipeline with zero Outputs.")
      )
    ),
    "required" -> JsArray(Vector("pipelineName", "roots", "steps").map(JsString(_))),
    "examples" -> JsArray(Vector(PipelineProposalExample))
  )

  // ── CombinedProposal (schemas/authoring/combined-proposal.schema.json) ───────────────────────────────────

  // HEL-700 design.md D2/D3 — the dashboard panel binds to THIS SAME call's pipeline via the literal
  // sentinel "$pipelineOutput" in place of a real outputId (the pipeline's output doesn't exist
  // yet). Decode-pinned against `combinedProposalFormat`; the sentinel must survive the round trip.
  private val CombinedProposalExample: JsValue =
    """{
      "pipeline": {
        "pipelineName": "Weekly Signups",
        "roots": [
          {
            "type": "rest_api",
            "name": "Signups API",
            "config": { "connectorId": "conn_example_from_find", "endpoint": "/signups", "method": "GET" }
          }
        ],
        "steps": [
          { "clientId": "s1", "type": "cast", "config": { "casts": { "signups": "integer" } } }
        ],
        "outputs": [
          {
            "nodeStepClientId": "s1",
            "kind": "metric",
            "name": "Weekly Signups",
            "config": { "fieldMapping": { "value": "signups" }, "aggregation": { "agg": "sum" } }
          }
        ]
      },
      "dashboard": {
        "dashboardName": "Signups Overview",
        "panels": [
          {
            "title": "Weekly Signups",
            "type": "output",
            "outputId": "$pipelineOutput"
          }
        ]
      }
    }""".parseJson

  private val CombinedProposalSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "pipeline"  -> PipelineProposalSchema,
      "dashboard" -> DashboardProposalSchema
    ),
    "required" -> JsArray(Vector(JsString("pipeline"), JsString("dashboard"))),
    "examples" -> JsArray(Vector(CombinedProposalExample))
  )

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

  private val PatchSetSchema: JsObject = JsObject(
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

  //
  // Reuses the same discriminated `type`/`config` shape `PipelineProposalSourceSchema` documents for
  // its inline branch, and the SAME dispatch convention `SourcePreviewRoutes`'s `POST /sources/test`
  // already uses (`type` selects `RestApiConfigPayload` vs. `SqlSourceConfigPayload`) — no new wire
  // shape invented (design.md D5). `config` is nested under a single `"config"` key (unlike
  // `SourcePreviewRoutes`'s flat request body) so Claude passes the EXACT SAME `config` object it
  // will later place at `propose_pipeline`/`propose_combined`'s `source.config` — the value
  // `AssistantToolExecutor.requireVerifiedInlineSource` (design.md D1) compares by equality.

  // HEL-756 tasks.md 2.1 — one rest_api and one sql example, each decode-pinned by
  // AssistantProposalToolSchemasSpec through the SAME `config` → RestApiConfigPayload/
  // SqlSourceConfigPayload conversion path `AssistantToolExecutor.executeTestConnection` applies to
  // a real `tool_use.input`.
  private val TestConnectionRestExample: JsValue =
    """{
      "type": "rest_api",
      "config": { "connectorId": "conn_example_from_find", "endpoint": "/signups", "method": "GET" }
    }""".parseJson

  private val TestConnectionSqlExample: JsValue =
    """{
      "type": "sql",
      "config": {
        "dialect": "postgresql",
        "host": "db.example.com",
        "port": 5432,
        "database": "app",
        "user": "readonly",
        "password": "",
        "query": "SELECT 1"
      }
    }""".parseJson

  private val TestConnectionSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "properties" -> JsObject(
      "type" -> JsObject(
        "type" -> JsString("string"),
        "enum" -> JsArray(Vector("rest_api", "sql").map(JsString(_))),
        "description" -> JsString("The kind of connector config to test.")
      ),
      "config" -> JsObject(
        "type" -> JsString("object"),
        "description" -> JsString(
          "The per-kind config payload selected by type: rest_api {connectorId, endpoint?, method?, " +
            "queryParams?, headers?, pagination?, rateLimit?, rowCap?, maxResponseBytes?} (connectorId must reference an already-created Connector; " +
            "auth lives on the Connector, never here); " +
            "sql {dialect, host, port, database, user, password, query, rowCap?}. Must be the EXACT config " +
            "you intend to pass to propose_pipeline/propose_combined's inline source, pagination " +
            "and rateLimit, rowCap and maxResponseBytes included — verification is by exact equality."
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("type"), JsString("config"))),
    "examples" -> JsArray(Vector(TestConnectionRestExample, TestConnectionSqlExample))
  )

  val testConnectionTool: ClaudeTool = ClaudeTool(
    name = "test_connection",
    description =
      "Test that an inline rest_api or sql data source config is actually reachable (DNS " +
        "resolves, connection succeeds). Returns {ok, error?}. REQUIRED, in its own hop, before " +
        "finalizing a propose_pipeline/propose_combined call whose source is an inline rest_api/sql " +
        "config — that call is rejected unless this tool already returned ok = true for the " +
        "IDENTICAL config earlier in the same turn. Not required for a sourceId-referenced source " +
        "or an inline csv/static source.",
    inputSchema = TestConnectionSchema
  )

  val proposeDashboardTool: ClaudeTool = ClaudeTool(
    name = "propose_dashboard",
    description =
      "Propose a NEW dashboard (name + panels) bound to EXISTING pipeline-output Outputs -- applying it ALWAYS creates a " +
        "new dashboard, even when one with that name exists; to change an existing dashboard use propose_patch_set. " +
        "Validated but NEVER created — the user reviews and applies it separately. Use when the " +
        "workspace already has data that answers the goal; check get_resource's panelCapabilities " +
        "for an Output before proposing a panel kind against it.",
    inputSchema = DashboardProposalSchema
  )

  val proposePipelineTool: ClaudeTool = ClaudeTool(
    name = "propose_pipeline",
    description =
      "Propose a NEW pipeline (source + ordered transform steps + Outputs). Several Outputs can hang off one pipeline: " +
        "prefer ONE pipeline with all the Outputs you need. roots[].sourceId must be a DATA SOURCE id, never an Output id. " +
        "Validated but NEVER created. To add Outputs to a pipeline that already exists, use propose_patch_set instead. " +
        "At most one propose_* call per response is evaluated: put everything in one call.",
    inputSchema = PipelineProposalSchema
  )

  val proposeCombinedTool: ClaudeTool = ClaudeTool(
    name = "propose_combined",
    description =
      "Propose a new pipeline AND a dashboard bound to its not-yet-created output, in one atomic " +
        "proposal. A dashboard panel binds to this call's own pipeline by setting its outputId " +
        "(or, for a non-data panel, config.outputId) to the literal sentinel string " +
        "\"$pipelineOutput\". Validated but NEVER created. Use instead of propose_pipeline alone " +
        "when the user also wants a dashboard built from the new pipeline's output in the same turn.",
    inputSchema = CombinedProposalSchema
  )

  val proposePatchSetTool: ClaudeTool = ClaudeTool(
    name = "propose_patch_set",
    description =
      "Propose an ordered list of targeted edits (update/delete/create) against one or more " +
        s"EXISTING resources (${PatchSetTargetKinds.AllSlashed}). Previewed but NEVER applied. This is THE tool to add " +
        "Outputs to an existing pipeline (output create) and panels to an existing dashboard (panel create, bound to an " +
        "Output by id or by \"$ref:<ref>\" of an output create earlier in the same set), and to refine anything that " +
        "already exists. Put every edit of the change in ONE call; if it fails, fix and re-propose the whole set.",
    inputSchema = PatchSetSchema
  )

  private def enumSchema(values: String*): JsObject =
    JsObject("type" -> JsString("string"), "enum" -> JsArray(values.map(JsString(_)).toVector))
}
