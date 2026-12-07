package com.helio.api.protocols.assistant

import com.helio.api.protocols.assistant.AssistantProposalDashboardSchemas.DashboardProposalSchema
import com.helio.api.protocols.assistant.AssistantProposalPatchSetSchemas.PatchSetSchema
import com.helio.api.protocols.assistant.AssistantProposalPipelineSchemas.PipelineProposalSchema
import com.helio.domain.patchsets.PatchSetTargetKinds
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
 *  `AssistantProtocol.scala` inside CONTRIBUTING's ~250-line soft budget.
 *
 *  HEL-1983: the dashboard, pipeline and patch-set schema fragments moved verbatim into the package-private
 *  `AssistantProposal{Dashboard,Pipeline,PatchSet}Schemas` objects (shared helper: `AssistantProposalSchemaSupport`);
 *  this trait keeps the combined and `test_connection` schemas and the five public tools. */
private[protocols] trait AssistantProposalToolSchemas {

  // HEL-1983: the two Insight reads docs live with the pipeline schemas that embed them; forwarded here so
  // `AssistantProtocol.InsightNewPipelineReadsDoc` (read by the golden spec) keeps its path.
  private[assistant] val InsightNewPipelineReadsDoc: String = AssistantProposalPipelineSchemas.InsightNewPipelineReadsDoc
  private[assistant] val InsightExistingPipelineReadsDoc: String = AssistantProposalPipelineSchemas.InsightExistingPipelineReadsDoc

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
            s"sql {dialect, host, port, database, user, password, query, rowCap?, ${AssistantProposalPipelineSchemas.SqlTlsModeDoc}}. Must be the EXACT config " +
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
        "or an inline csv/static source. Only reaches hosts of the user's saved sources or connectors, or hosts the " +
        "user typed in this conversation; if a host is refused, do not retry, ask the user to paste or confirm the URL.",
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
}
