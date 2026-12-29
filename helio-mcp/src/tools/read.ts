/**
 * Registers the Phase-2 read tools + the workspace-context tool on an
 * `McpServer`. Every tool is a thin pass-through: it calls one `HelioApi`
 * method and returns the JSON verbatim as text content. Tool descriptions
 * encode the canonical `DataSource → Pipeline → DataType → Panel` path and the
 * pipeline-only binding rule (V41) so an agent reads/reasons along the grain
 * of the API rather than fighting it.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { CallToolResult } from "@modelcontextprotocol/sdk/types.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { jsonResult, guarded, errorResult } from "./toolResult.js";
import {
  registerListDataSources,
  registerListPipelines,
  registerGetDatasetRows,
} from "./readLists.js";
import { buildWorkspaceContext, DEFAULT_BUDGET_BYTES } from "../context.js";
import type { ConnectorSummary } from "../types.js";
import {
  CANONICAL_COLUMN_TYPES_LIST,
  INFERRED_SCHEMA_TYPES_NOTE,
  INFERRED_SCHEMA_TYPES_NOTE_SELF,
} from "./canonicalColumnTypes.js";

/** HEL-886 design.md Decision 5: builds `list_connectors`' result -- the JSON payload stays a
 *  bare `ConnectorSummary[]` array (unchanged, so the existing "empty list" spec scenario and
 *  every consumer of the shape are unaffected); when the list is empty a SECOND text content
 *  block is appended naming `create_connector`, never merged into the JSON block. Exported and
 *  pure (no `guarded`/HTTP concern) so a unit test can exercise it directly. */
export function buildListConnectorsResult(items: ConnectorSummary[]): CallToolResult {
  const result = jsonResult(items);
  if (items.length !== 0) return result;
  return {
    ...result,
    content: [
      ...result.content,
      {
        type: "text",
        // HEL-955 skeptic-final-1.md non-blocking note: this hint predates the pending-Connector
        // handoff -- a credentialed host no longer requires a human to start from scratch at the
        // in-app /connectors page. It now goes through create_connector too (which mints a
        // pending Connector and returns a completion URL for the human to finish out-of-band).
        text:
          "No Connectors exist yet. Call create_connector to create one — for an unauthenticated " +
          "host use authType: none (or omit it); for a credentialed host, supply the intended " +
          "authType (plus apiKeyName/apiKeyPlacement for api_key, clientCredentials for " +
          "oauth2_client_credentials, or authorizationCode for oauth2_authorization_code) to mint a PENDING Connector and a completion URL a human " +
          "must open to supply the actual credential.",
      },
    ],
  };
}

export function registerReadTools(server: McpServer, api: HelioApi): void {
  server.registerTool(
    "list_dashboards",
    {
      title: "List dashboards",
      description:
        "List the dashboards the authenticated user owns plus those shared with them by a named grant (paginated " +
        "envelope: items, total, offset, limit). Every item carries `accessRole`: `owner`, `editor` or `viewer`. A " +
        "`viewer` dashboard is read-only (a write tool on it fails with the server's 403 and view-only message) and an " +
        "`editor` cannot delete, share or duplicate it; check `accessRole` before any write by name. The list is one " +
        "page of owned and shared dashboards together, newest first, so page with `offset` when `total` exceeds it.",
      inputSchema: {
        limit: z.number().int().positive().max(500).optional(),
        offset: z.number().int().nonnegative().optional(),
      },
    },
    ({ limit, offset }) => guarded(() => api.listDashboards(limit, offset)),
  );

  server.registerTool(
    "get_dashboard",
    {
      title: "Get dashboard (with panels)",
      description:
        "Get one dashboard with its panels and the caller's `accessRole`. Composed from the dashboard list " +
        "record and the /export snapshot (a `viewer` grantee's export is refused, so a viewer's panels come from " +
        "GET /api/dashboards/:id/panels instead, in the same shape), because the backend exposes no " +
        "GET /api/dashboards/:id. A shared dashboard shows its panels and the Output ids they bind, never that " +
        "Output's rows. Each panel includes its title, type, typed config " +
        "(the config carries the bound DataType id + field mapping for data panels), and a stable " +
        "`id` (the panel's real, non-remapped id) — use `id` for programmatic identification.",
      inputSchema: { dashboardId: z.string().min(1) },
    },
    ({ dashboardId }) => guarded(() => api.getDashboard(dashboardId)),
  );

  registerListDataSources(server, api);

  server.registerTool(
    "list_source_objects",
    {
      title: "Inspect a data source (preview)",
      description:
        "Inspect what a data source contains. NOTE: the brief's GET /api/data-sources/:id/sources " +
        "endpoint does not exist on `main`; this surfaces the real per-source preview instead " +
        "(headers+rows for CSV/static, row objects for REST/SQL), selected by source type. Use it " +
        "to see a source's shape before building a pipeline over it. For a source billed per read " +
        "(billedPerRead: true on the source, e.g. BigQuery or Snowflake) every call reads it and its owner is billed, " +
        "so call it only when the user needs the rows; its stored schema is already on list_data_sources.",
      inputSchema: { sourceId: z.string().min(1) },
    },
    ({ sourceId }) => guarded(() => api.listSourceObjects(sourceId)),
  );

  // HEL-907 task 3.7/3.9: get_panel_capabilities REMOVED outright (no alias) -- it called
  // GET /api/types/:id/panel-capabilities, a route HEL-904 deleted alongside DataTypeRoutes;
  // every call has 404'd since then. Replaced by get_output_capabilities(pipelineId, stepId?)
  // in tools/outputs.ts, which calls the route that actually exists
  // (GET /api/pipelines/:id/capabilities?stepId=, HEL-906 task 3.4).

  registerListPipelines(server, api);

  server.registerTool(
    "get_pipeline",
    {
      title: "Get pipeline (with steps)",
      description:
        "Get one pipeline's summary plus its ordered steps. Composed from GET /api/pipelines/:id " +
        "(summary; carries no steps) and GET /api/pipelines/:id/steps.",
      inputSchema: { pipelineId: z.string().min(1) },
    },
    ({ pipelineId }) => guarded(() => api.getPipeline(pipelineId)),
  );

  server.registerTool(
    "analyze_pipeline",
    {
      title: "Analyze pipeline",
      description:
        "Analyze a pipeline: returns the source schema and, per step, its input/output schema and any " +
        "validation error. This is how you learn the exact columns an Output attached to a given " +
        "step (or the source, for nodeStepId: null) will have " +
        "before running it. costVerdict.canRun is false when the caller may not run the pipeline " +
        "or a step has a validationError (reason code step-config-invalid in costVerdict.reasons) — " +
        "do not submit a run when it is false. The top-level `warnings` array ({stepId, code, message}) " +
        "holds schema-only, NON-BLOCKING pre-run findings computed from the inferred schemas (no row " +
        "reads): code field-not-in-input-schema (a step references a field its input schema does not " +
        "carry — e.g. count(amount) over a step that outputs (category,total) would silently count 0), " +
        "join-key-type-mismatch (the join key has different types on the two inputs, e.g. a CSV " +
        "string key vs an integer key, so the join may return no rows; the same code also covers lookup keys, " +
        "sourceKey vs lookupKey, with a message starting `lookup:`), join-column-renamed (a " +
        "right-side column collides with an input column and will appear as right_<name>), numeric-op-on-text-field " +
        "(a compute expression uses a text/boolean field, e.g. an uncast CSV column, where a number is required — add a cast step first), " +
        "text-function-on-numeric-field (a trusted integer/float field is passed to length/lower/upper/substring, which need text), " +
        "literal-type-mismatch (a string literal where a number is required, or a number literal given to a text function), " +
        "invalid-filter-config (a filter step whose operator is not one the engine evaluates, or whose config is not " +
        "{combinator, conditions} — such a filter matches nothing or keeps every row; the message names the field path; call " +
        'describe_step_type({type: "filter"}) for the contract). They do ' +
        "NOT affect canRun, autoRunnable or costVerdict.reasons and never set a validationError; " +
        "the stored inferred schema can be stale, so treat each as a hint to check, not proof. " +
        "These are distinct from propose_pipeline's warnings (strings that drive applyReady) and " +
        "from run_pipeline's run warnings. Optional concise: true (HEL-865) returns a bounded, per-node " +
        "projection instead — a DIFFERENT shape ({ nodes: [{path, op, validationError?, " +
        "warnings?: string[]}] }) that omits the per-step schema column lists — though a warning message may " +
        "name up to 20 available columns — for a large/deep pipeline where the full " +
        "response is unwieldy. Full response is the default and is unchanged.",
      inputSchema: { pipelineId: z.string().min(1), concise: z.boolean().optional() },
    },
    ({ pipelineId, concise }) =>
      guarded(() =>
        concise ? api.analyzePipeline(pipelineId, true) : api.analyzePipeline(pipelineId),
      ),
  );

  server.registerTool(
    "list_connector_types",
    {
      title: "List connector types",
      description:
        "List every registered connector kind (csv/rest_api/sql/static/text/pdf/image) with its " +
        "capability metadata: displayName, whether it supports incremental refresh, its auth model, " +
        "its transport (http/sql/file/manual, the base layer it reads through), " +
        "and requiredFields (name/label/secret descriptors, no values). Call this before a " +
        "create_*_data_source tool to learn what a connector kind needs.",
      inputSchema: {},
    },
    () => guarded(() => api.listConnectors()),
  );

  server.registerTool(
    "list_connectors",
    {
      title: "List connectors",
      description:
        "List the caller's real Connectors: id, name, kind, and host (base host/origin) only. " +
        "Distinct from list_connector_types, which lists connector KIND capability metadata, not " +
        "instances. Credentials are NEVER returned by this or any tool, in any form, including " +
        "partially masked — do not waste turns trying to retrieve one. Call this before " +
        "create_rest_data_source to obtain a connectorId to author against. A Connector with " +
        "`needsSignIn: true` cannot be read until its owner signs in on the Connectors page. If this returns " +
        "empty, call create_connector to create one.",
      inputSchema: {},
    },
    async () => {
      try {
        return buildListConnectorsResult(await api.listConnectorInstances());
      } catch (err) {
        return errorResult(err);
      }
    },
  );

  server.registerTool(
    "list_pipeline_shapes",
    {
      title: "List pipeline shapes",
      description:
        "List every registered smart pipeline shape (GET /api/pipeline-shapes; thin pass-through). " +
        "A shape is a named, parameterized pipeline template that expands into an ordered list of " +
        "ordinary pipeline steps via add_outputs_from_shape, instead of hand-assembling them " +
        "with add_pipeline_step. Each catalog entry carries id/label/description/paramsSchema " +
        "(descriptive only — NOT a validating JSON Schema; real validation happens inside " +
        "add_outputs_from_shape's expand call, whose message is returned verbatim on failure) " +
        "and outputContract (rowCount + description; the rowCount/description text carries the " +
        "real signal about the shape's output). Registered shape ids on `main`: " +
        "`passthrough` (params: fields: string[] — selects those fields, one `select` step), " +
        '`single-row` (params: mode: "aggregate"|"filter", plus measures: {fn,field,alias}[] ' +
        "for aggregate mode or conditions: {field,operator,value}[] + optional combinator for " +
        "filter mode — reduces to exactly one row), " +
        '`top-n` (params: measure: string, direction: "asc"|"desc", n: integer, optional ' +
        "ties — sorts by measure and keeps the top/bottom N rows via sort + limit), " +
        '`time-series` (params: timeField: string, granularity: "day"|"week"|"month"|' +
        '"quarter"|"year", measures: {fn,field,alias}[] — buckets timeField and aggregates ' +
        "measures per bucket via datebucket + aggregate + sort), " +
        "`pivot-matrix` (params: index: string[], column: string, values: string, agg: " +
        '"sum"|"count"|"avg"|"min"|"max"|"first" — reshapes into a crosstab via an ' +
        "optional pre-aggregate then pivot). Call " +
        "add_outputs_from_shape(pipelineId, stepId?, shape, params) with one of these ids to " +
        "instantiate it onto an existing pipeline.",
      inputSchema: {},
    },
    () => guarded(() => api.listPipelineShapes()),
  );

  registerGetDatasetRows(server, api);

  server.registerTool(
    "get_dataset_schema",
    {
      title: "Get a dataset's declared schema",
      description:
        "Get a `dataset` source's declared schema (GET /api/data-sources/:id/schema): each field's " +
        `name/type/required/default, in the exact order every row's positional data array must ` +
        `follow. \`type\` is one of the ${CANONICAL_COLUMN_TYPES_LIST} canonical types. ` +
        "`default` is OMITTED when the field has no declared default (never `null`) — an " +
        "absent `default` and an explicit `null` default are different things. Call this before " +
        "append_dataset_rows/replace_dataset_rows/update_dataset_row if the column order isn't " +
        "already known." +
        INFERRED_SCHEMA_TYPES_NOTE_SELF,
      inputSchema: { dataSourceId: z.string().min(1) },
    },
    ({ dataSourceId }) => guarded(() => api.getDatasetSchema(dataSourceId)),
  );

  server.registerTool(
    "get_workspace_context",
    {
      title: "Get workspace context",
      description:
        "One compact snapshot of the whole workspace: data sources (with their inferredSchema, " +
        "name/type pairs; a REST source also carries `pagingWarning` when its last paged read stopped " +
        "early, so its rows are incomplete), pipelines (with steps, per-step output columns, and their Outputs — " +
        "id/name/kind/nodeStepId/schema/placements — the panel-bindable surface a create_content_panel " +
        "or place_outputs call targets), dashboards, and the pipelineShapes catalog " +
        "(id/label/description/paramsSchema/outputRowCount/outputDescription for every registered " +
        "smart pipeline shape — see list_pipeline_shapes / add_outputs_from_shape). There is no " +
        "DataType/Metric catalog here (HEL-904 retired that model) — an Output's own schema is the " +
        "grounding source for a fieldMapping. Each pipeline entry's lastRunAssertions (HEL-581) is " +
        "the trustworthiness signal for whether that pipeline's MOST RECENT run's data can be " +
        "trusted: passed/warnFailed/errorFailed counts plus a failures list " +
        "(kind/field/severity/message) naming which assert rules failed. Reason about a dashboard's " +
        "data quality by checking a bound Output's producing pipeline's lastRunAssertions.errorFailed " +
        "before treating its last run's rows as reliable — always present and zero-valued (not " +
        "omitted) for a pipeline with no assert step or no runs yet. Also includes agentContext: the " +
        "authenticated token owner's stored agent-authoring preferences plus up to 20 of their " +
        "most-recently-useful memory entries (facts/goals/preference-notes), most-recently-useful " +
        "first — read this to reason about how the user generally likes dashboards built, without a " +
        "separate call. Fetching it never updates any memory entry's lastUsedAt (a pure read). " +
        "Read this first to reason about what exists (e.g. which Output is single-row, which shape " +
        "ids are available, or which pipeline already produces a needed field) instead of fanning " +
        "out many calls yourself. Same payload as the helio://workspace/context resource (its first page). " +
        "PAGED and CAPPED: a response is never longer than " +
        DEFAULT_BUDGET_BYTES.toLocaleString("en-US") +
        " characters (two flagged exceptions: one source or pipeline alone larger than that, `truncation.page.oversizedEntity`, and the always-returned sections alone over it, `truncation.structuralFloorExceedsBudget`). The dashboards, pipelineShapes, " +
        "connectors and agentContext sections are always returned; data sources (from `dataSourceOffset`, default 0) are " +
        "added first, then pipelines (from `pipelineOffset`, default 0), whole entries only. `truncation.page` reports " +
        "the slice ({dataSources, pipelines: {offset, returned, total, nextOffset?}}) and, when entries remain, " +
        "`next: {dataSourceOffset, pipelineOffset}`: call again with exactly those values until `next` is absent to " +
        "read everything. On a large workspace the first page of a full response may hold sources only (zero " +
        "pipelines); pass concise: true to fit more entries per page. Optional concise: true " +
        "omits per-step output-column lists and per-source inferredSchema listings, replacing each with its " +
        "element count — Output schemas are always returned in full either way. Each pipeline step " +
        "carries `warnings` ({code, message}, omitted when none; kept in concise mode too): schema-only " +
        "NON-BLOCKING analyze hints that do not affect whether the pipeline can run — see analyze_pipeline. The omitted " +
        "per-step columns remain obtainable per-pipeline via analyze_pipeline. truncation.applied " +
        "and truncation.omittedDetailKinds report whether/what was omitted." +
        INFERRED_SCHEMA_TYPES_NOTE,
      inputSchema: {
        concise: z.boolean().optional(),
        dataSourceOffset: z.number().int().nonnegative().optional(),
        pipelineOffset: z.number().int().nonnegative().optional(),
      },
    },
    ({ concise, dataSourceOffset, pipelineOffset }) =>
      guarded(() =>
        buildWorkspaceContext(api, undefined, concise, {
          ...(dataSourceOffset !== undefined ? { dataSourceOffset } : {}),
          ...(pipelineOffset !== undefined ? { pipelineOffset } : {}),
        }),
      ),
  );
}
