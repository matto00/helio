# MCP surface enumeration: backend routes vs MCP tools (HEL-1312 / HEL-883, task 4.1)

Date derived: 2026-12-02, at the branch tip of `feature/mcp-placement-appearance-forms/HEL-1312` (based on main aa05383c4).

## Method (re-derivable)

1. Route inventory: for every `*Routes.scala` under `backend/src/main/scala/com/helio/api/routes/**`, extracted the
   `path`/`pathPrefix`/method directives, `entity(as[...])` and `parameter(s)(...)` lines (skeleton kept in the scratch dir:
   `routes-skeleton.txt`, 679 lines), then read the request case classes in `backend/.../api/protocols/**` for the body
   fields (`final case class *Request|*Payload`). Mount order and the authenticated/unauthenticated split were taken from
   `ApiRoutes.scala`.
2. MCP surface: listed the live tool set by connecting an in-memory MCP client to `createServer(...)`
   (`listTools`, 80 tools, each with its input keys; `mcp-tools.txt`), and the `/api/...` URLs the `HelioApi` class
   chain calls (`helio-mcp/src/helioApi/*.ts`, `mcp-endpoints.txt`).
3. A route is "exposed" when a tool calls it; a field is "exposed" when it is a key of that tool's input schema
   (or is set by the tool as a fixed value, noted). Tool input keys were compared against the request case class fields.
4. Reading depth: the dashboard, panel, output, pipeline, data-source and schedule groups were compared field by field.
   The remaining user-callable groups (alerts, sharing, folders, assistant, agents, tokens, telemetry, ...) were
   compared at route level with the body keys from the case classes; those are deferred as groups. A re-derivation
   should re-run steps 1-2 and diff; the evaluator can spot-check any row against the cited file.

## Excluded groups (named, with reason)

| Group | Routes | Reason |
| --- | --- | --- |
| Admin / owner-tier | `GET /api/admin/usage` | owner-tier only, not a non-admin user route |
| Unauthenticated auth | `POST /api/auth/register`, `/login`, `/mfa/verify`, `GET /api/auth/google`, `/google/callback` | session establishment, not callable with a PAT; no agent use |
| Session-only account security | `POST /api/auth/logout`, `/api/mfa/*` (status, enroll, confirm, backup-codes, disable) | a PAT has no session or MFA state; irrelevant to an agent |
| Token management | `/api/tokens` (POST/GET/DELETE), `/api/mcp-refresh-families/*` | credential minting is deliberately never an agent tool (an agent minting its own credentials); the hosted connector's own OAuth plumbing |
| Connector completion | `/api/connectors/completion`, `/completion/lookup`, `/:id/completion-token`, `POST /api/connectors/pending` (the last one IS used by `create_connector`) | one-time human completion flow for secrets |
| Public / share-token reads | `GET /api/dashboards/:id/panels[/...]` (rows, history, insight, form-schema, provenance, output-meta, filter-capabilities, distinct-values), `GET /api/uploads/image/:id` | public/optional-auth viewer surface; an agent reads through the authenticated routes |
| Health | `GET /health` | not an `/api` capability |
| Beta onboarding | `POST /api/beta-access/request`, `/redeem` | human onboarding |
| Product telemetry | `POST /api/events` | first-party UI telemetry, write-only |
| Frontend-only streaming | `GET /api/pipelines/:id/run-events` (SSE), `POST /api/pipelines/:id/draft-preview` (NDJSON), `POST /api/pipelines/:id/draft/save`, `GET /api/pipeline-step-catalog` | UI draft-editing wire; agents use the write tools directly (see deferred notes where a field is still reachable only here) |

## 1. Dashboards (`DashboardRoutes`, `DashboardContentsRoutes`, `DashboardSnapshotRoutes`, `AutoLayoutRoutes`)

| Route | Fields | MCP | Status |
| --- | --- | --- | --- |
| `GET /api/dashboards` | `offset`, `limit`, `include` | `list_dashboards` (`limit`, `offset`; always `include=shared`) | exposed |
| `POST /api/dashboards` | `name`, `ifExists`, `tag` | `create_dashboard` | exposed |
| `PATCH /api/dashboards/:id` | `name` | `update_dashboard.name` | exposed |
| | `appearance.{background,gridBackground}` | `update_dashboard.appearance` | **ADDRESSED in this PR** (HEL-883); read back via `get_dashboard.appearance` |
| | `layout.{lg,md,sm,xs}`, `expectedLayoutVersion` | `update_dashboard_layout`, `auto_layout_dashboard` | exposed (dedicated tools: version precondition) |
| `PATCH /api/dashboards/:id/update` | `fields`, `dashboard` (batch form of the above, used by the UI's multi-field save) | none | deferred: UI wire for one logical save; every field it carries is reachable through `PATCH /:id` |
| `DELETE /api/dashboards/:id` | | `delete_dashboard` | exposed |
| `POST /api/dashboards/:id/duplicate` | | none (`get_dashboard` + `create_dashboard` + `replace_dashboard_contents` compose it, lossy for grants/folder) | deferred: DEFER-1 |
| `POST /api/dashboards/:id/layout/repair` | `lg,md,sm,xs` | none | deferred: owner-only one-time UI repair of stored-bad layout (HEL-1233); `update_dashboard_layout` covers writing a valid layout |
| `GET /api/dashboards/:id/export` | | `get_dashboard` (composed) | exposed |
| `POST /api/dashboards/import` | `version`, `dashboard`, `panels` | none (`replace_dashboard_contents`/`propose_dashboard` build dashboards) | deferred: DEFER-2 |
| `PUT /api/dashboards/:id/contents` | `panels` | `replace_dashboard_contents` | exposed |
| `POST /api/dashboards/:id/auto-layout` | `items[]` (+ `cols`, `breakpoint`) | `auto_layout_dashboard` | exposed |
| `POST /api/dashboards/validate-proposal`, `apply-proposal` | proposal | `propose_dashboard`, `apply_proposal` | exposed |
| `GET /api/dashboards/:id/panel-status` | | none (`get_output_assertion_status`/`get_output` cover per-Output status) | deferred: DEFER-3 (UI polling for freshness/"Invalid data" badge) |
| `GET /api/dashboard-changes?ids=` | | none | deferred: UI changed-dot/warm-cache (HEL-1575); not an agent need |
| `GET /api/home-summary` | `dashboardIds` | none | deferred: UI home screen aggregate |
| `POST /api/dashboards/:id/ask` | `question` | `ask_dashboard` | exposed |

## 2. Panels (`PanelRoutes`)

| Route | Fields | MCP | Status |
| --- | --- | --- | --- |
| `POST /api/panels` | `dashboardId`, `title`, `type`, `config`, `appearance` | `create_content_panel` | exposed; **`type: "form"` ADDRESSED in this PR** (HEL-1312) |
| `POST /api/panels/batch` | `dashboardId`, `panels[].{title,type,config,appearance}` | `place_outputs` (`type`/`config` fixed to output placement) | exposed; **per-item `appearance` ADDRESSED in this PR** (HEL-1312) |
| `PATCH /api/panels/:id` | `title`, `type`, `config`, `appearance` | `update_panel`, `update_panel_appearance` | exposed |
| `DELETE /api/panels/:id` | | `delete_panel` | exposed |
| `POST /api/panels/updateBatch` | `fields`, `panels[]` (batched PATCH, UI layout/appearance save) | none | deferred: UI batching of `PATCH /:id`; each field reachable one panel at a time |
| `POST /api/panels/:id/duplicate` | | none | deferred: DEFER-1 |
| `POST /api/panels/:id/submit` | `values`, `submitKey` (JSON) / multipart | none | deferred: DEFER-4 (form data entry as a human submitter; agents append via `append_dataset_rows`) |
| `GET /api/panels/:id/form-schema` | | none | deferred: DEFER-4 |

## 3. Outputs (`OutputRoutes`, `ProvenanceRoutes`)

| Route | Fields | MCP | Status |
| --- | --- | --- | --- |
| `POST /api/pipelines/:id/outputs` | `nodeStepId`, `kind`, `name`, `config`, `rootId` | `add_output` | exposed |
| `GET /api/pipelines/:id/outputs` | `nodeStepId` | `list_outputs` | exposed |
| `GET /api/outputs` | `offset`, `limit` | `list_outputs` | exposed |
| `GET /api/outputs/:id` | | `get_output` | exposed |
| `PATCH /api/outputs/:id` | `name`, `config` | `update_output` | exposed |
| `DELETE /api/outputs/:id` | | `delete_output` | exposed |
| `GET /api/outputs/:id/panels` | | `get_output_panels` | exposed |
| `GET /api/outputs/:id/history` | `limit`, `since` | `get_output_history` | exposed |
| `GET /api/outputs/:id/history/:point/rows` | | none | deferred: DEFER-5 (stored history payload rows) |
| `GET /api/outputs/:id/insight`, `/insight/history`, `POST /insight/refresh` | `limit`, `since`, body `trigger` | `get_output_insight`, `refresh_insight` | `insight/history` deferred (DEFER-5); the other two exposed; refresh's `{"trigger":"pin"}` is set by the ask flow, not exposed |
| `GET /api/outputs/:id/assertion-status` | | `get_output_assertion_status` | exposed |
| `GET /api/outputs/:id/filter-capabilities` | | `get_output_filter_capabilities` | exposed |
| `GET /api/outputs/:id/distinct-values` | `column` | none | deferred: DEFER-5 |
| `GET /api/outputs/:id/rows` | `offset`, `limit`, `sort`, `filter` | `get_output_rows` (`limit`, `offset`) | `sort`, `filter` deferred: DEFER-5 |
| `GET /api/outputs/:id/provenance` | | `get_output_provenance` | exposed |
| `POST /api/outputs/:id/ask` | `question` | `ask_dashboard` takes a dashboardId only | Output-scoped ask deferred: DEFER-5 |

## 4. Pipelines, steps, runs, schedules

| Route | Fields | MCP | Status |
| --- | --- | --- | --- |
| `GET /api/pipelines` | `tag` | `list_pipelines` | exposed |
| `POST /api/pipelines` | `name`, `roots`, `tag`, `steps`, `outputs` | `create_pipeline` | exposed |
| `GET /api/pipelines/:id` | `definition` | `get_pipeline` | exposed (`definition` flag not a tool input) |
| `PATCH /api/pipelines/:id` | `name` | `update_pipeline` | exposed |
| `DELETE /api/pipelines/:id` | | `delete_pipeline` | exposed |
| `GET /api/pipelines/:id/analyze` | `concise` | `analyze_pipeline` | exposed |
| `GET /api/pipelines/:id/capabilities` | `stepId` | `get_output_capabilities` | exposed |
| `POST /api/pipelines/:id/validate-expression` | `stepId`, `expression` | none | deferred: DEFER-6 |
| `POST /api/pipelines/:id/roots`, `DELETE .../roots/:rootId` | root spec | `add_root`, `remove_root` | exposed |
| `POST /api/pipelines/:id/steps` | `type`, `config`, `parentStepId`, `attachAsTail`, `rootId` | `add_pipeline_step` | exposed |
| | `position`, `enabled`, `rejectIfReparents` | the `HelioApi` method accepts them, the tool input does not | deferred: DEFER-7 |
| `GET /api/pipelines/:id/steps` | | none directly (`get_pipeline` carries steps) | exposed via composition |
| `PUT /api/pipelines/:id/steps/order` | `stepIds` | none | deferred: DEFER-7 |
| `PATCH /api/pipeline-steps/:id` | `config`, `position` | `update_pipeline_step` | exposed |
| | `enabled` (disable/enable a step), `type` | not in the tool input (`type` deliberately: design D2) | `enabled` deferred: DEFER-7 |
| `DELETE /api/pipeline-steps/:id` | | `delete_pipeline_step` | exposed |
| `POST /api/pipeline-steps/:id/duplicate` | | none | deferred: DEFER-7 |
| `POST /api/pipelines/:id/run` | `dry` | `run_pipeline` | exposed |
| `GET /api/pipelines/:id/run-history[/:runId]` | | read inside `run_pipeline` for `pagingStops` | partially exposed |
| `GET /api/pipelines/:id/runs/:runId`, `/runs/latest` | | none | deferred: DEFER-6 (run polling for the UI) |
| `GET /api/pipelines/:id/preview`, `/steps/:id/preview` | `outputId` | `preview_outputs` | exposed (per-step preview deferred: DEFER-6) |
| `GET/PUT/DELETE /api/pipelines/:id/schedule` | `kind`, `expression`, `timezone`, `enabled` | `get_/set_/delete_pipeline_schedule` | exposed |
| `GET /api/pipeline-schedules` | | none | deferred: DEFER-6 (cross-pipeline list; per-pipeline get exists) |
| `GET /api/pipeline-shapes`, `POST .../:id/expand` | `params` | `list_pipeline_shapes`, `add_outputs_from_shape` | exposed |
| `GET /api/pipelines/context-analyze`, `/context-details` | | `get_workspace_context` | exposed |
| `POST /api/pipelines/validate-proposal`, `apply-proposal`, `analyze-proposal` | proposal | `propose_pipeline`, `apply_pipeline_proposal`, `analyze_pipeline_proposal` | exposed |
| `POST /api/hooks/run` | `pipelineId` | none | by design: external scheduler trigger, not MCP (docs/agent-native.md) |
| `POST /api/proposals/validate`, `apply` | combined proposal | `apply_combined_proposal` | exposed |

## 5. Data sources and connectors

| Route | Fields | MCP | Status |
| --- | --- | --- | --- |
| `GET /api/data-sources` | `offset`, `limit`, `tag` | `list_data_sources` | exposed |
| `POST /api/data-sources` (dataset JSON / csv multipart / csv url / rest / sql) | per type | `create_data_source`, `create_csv_data_source`, `create_rest_data_source`, `create_sql_data_source` | exposed (PDF/image/text source creation: not in tool set, DEFER-8) |
| `PATCH /api/data-sources/:id` | `name` | `update_data_source` | exposed |
| `DELETE /api/data-sources/:id` | | `delete_data_source` | exposed |
| `GET/PATCH /api/data-sources/:id/schema` | `fields`, `confirmDrop` | `get_dataset_schema`, `update_dataset_schema` | exposed |
| `GET/POST/PUT /api/data-sources/:id/rows` | `cursor`, `limit`, `rows` | `get_dataset_rows`, `append_dataset_rows`, `replace_dataset_rows` | exposed |
| `PATCH/DELETE /api/data-sources/:id/rows/:rowId` | `data`, `updatedAt` | `update_dataset_row`, `delete_dataset_row` | exposed |
| `GET /api/data-sources/:id/rows/aggregate` | `field`, `op` | none | deferred: DEFER-8 |
| `POST /api/data-sources/:id/refresh`, `GET /:id/preview`, `/sample`, `POST /infer`, `/csv-limits`, `/references` | | `GET /:id/preview` is read by `list_source_objects`; the rest none | deferred: DEFER-8 (UI source-editing helpers) |
| `POST /api/sources`, `/infer`, `/test`, `/:id/refresh`, `/:id/preview` | | create via `create_*_data_source`; `/api/sources/:id/preview` also via `list_source_objects` | infer/test deferred: DEFER-8 |
| `POST /api/uploads/image` | multipart | `upload_image` | exposed |
| `GET/POST /api/connectors`, `PATCH /:id`, `PUT /:id/credential`, `DELETE`, `GET /api/connector-types` | `name`, `baseUrl`, `config`, `credential` | `create_connector`, `list_connectors`, `list_connector_types` | create/list exposed; update, credential rotation, delete deferred: DEFER-9 (credential rotation arguably should stay human) |

## 6. Panel-adjacent and workspace

| Route | Fields | MCP | Status |
| --- | --- | --- | --- |
| `POST /api/workspace/teardown` | `tag`, `dryRun` | `teardown_resources` | exposed |
| `GET /api/workspace/context` | `budgetBytes` | `get_workspace_context` | `budgetBytes` deferred: DEFER-6 |
| `POST /api/patch-sets/apply`, `/preview`, `/:id/undo`; `POST /api/refinements` | patch set / `target` | `apply_patch_set`, `undo_patch_set`, `propose_patch_set` | `/preview` deferred: DEFER-6 |
| `POST /api/authoring/dashboard`, `/authoring/conversations`, `/requests/:id/outcome` | `goal`, ... | none | deferred: DEFER-10 (server-side NL authoring is superseded for agents: the agent IS the author) |
| `POST /api/first-run/dashboard`, `/template` | `sourceId`, template | none | deferred: DEFER-10 (UI onboarding) |

## 7. Groups with no MCP tool at all (deferred as groups)

| Group | Routes | Deferred as |
| --- | --- | --- |
| Alerts | `/api/alert-rules` CRUD (`targetOutputId`, `metric`, `condition`, `severity`, `enabled`, `name`), `/api/alerts` list/get/acknowledge/snooze/resolve | DEFER-11: HEL-481 owns it (stated out of scope in the ticket) |
| Sharing | `/api/dashboards/:id/permissions` (+ `/public`, `/:userId`), `/api/pipelines/:id/permissions`, `/api/dashboards/:id/share-tokens` | DEFER-12: an agent granting access or minting share links is a security decision for the owner to take |
| Dashboard folders | `/api/dashboard-folders` CRUD (`name`, `collapsed`), `PUT /api/dashboards/:id/folder` | DEFER-13: organisation only, no data effect |
| Assistant | `/api/assistant-conversations` (create, list, get, patch `title`/`pinned`/`model`, messages, converse), `/api/assistant-models` | DEFER-14: the in-app assistant; an MCP agent is its own assistant |
| Agent preferences/memory | `PUT /api/preferences`, `PUT /api/preferences/memory-enabled`, `POST/DELETE /api/agent/memory` | DEFER-15: only the reads (`GET /api/preferences`, `GET /api/agent/memory`) are used (via `get_workspace_context`); writes would let an agent edit its own standing instructions |
| User preferences | `PATCH /api/users/me/preferences` (`zoomLevel`, `accentColor`, `dashboardId`, `assistantModel`, tabs) | DEFER-16: UI presentation state |
| Audit | `GET /api/audit-events` (`resourceType`, `resourceId`, `action`, `source`, `from`, `to`) | DEFER-17: read-only history; candidate for an agent-debugging tool |

## Addressed in this PR

- `POST /api/panels/batch` item `appearance` -> `place_outputs.items[].appearance` (HEL-1312).
- `POST /api/panels` `type: "form"` -> `create_content_panel` (HEL-1312; invalid config is a typed `HelioApiError` with the backend status).
- `PATCH /api/dashboards/:id` `appearance` -> `update_dashboard.appearance`, readable via `get_dashboard.appearance` (HEL-883).

## Deferred with reason (inputs to the one follow-up triage escalation)

DEFER-1 duplicate dashboard/panel; DEFER-2 dashboard import; DEFER-3 dashboard `panel-status`; DEFER-4 form submit / form-schema;
DEFER-5 Output rows `sort`/`filter`, `distinct-values`, history payload rows, `insight/history`, Output-scoped ask;
DEFER-6 `validate-expression`, per-step preview, run polling, `pipeline-schedules` list, `budgetBytes`, patch-set preview;
DEFER-7 pipeline-step `enabled` (create and update), `position` and `rejectIfReparents` on create, steps reorder, step duplicate
(the `HelioApi` client already accepts these on create, only the tool input omits them);
DEFER-8 source helpers (aggregate, refresh, infer, test, preview/sample, PDF/image/text source creation);
DEFER-9 connector update / credential rotation / delete; DEFER-10 NL authoring and first-run;
DEFER-11..17 the unexposed groups in section 7. Highest agent value, in this author's judgement: DEFER-7 (`enabled`), DEFER-5
(`sort`/`filter`), DEFER-1, DEFER-11 (HEL-481), DEFER-17.
