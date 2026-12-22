# helio-mcp

A [Model Context Protocol](https://modelcontextprotocol.io) server that exposes
Helio's REST API as agent tools: **read tools, write/composition tools, and a
workspace-context resource**, all authenticated with a Personal Access Token.
For the bigger picture (auth model, the canonical path, the shell-script twin, and the
proposal→review→apply flow) see [`docs/agent-native.md`](https://github.com/matto00/helio/blob/main/docs/agent-native.md).

The server is a **thin wrapper**: every tool is a typed call to an existing
Helio endpoint. It adds no business logic — where a capability the brief named
did not exist as a single endpoint, the gap is documented (see
[Endpoint reality](#endpoint-reality-vs-the-brief)) rather than papered over.

This package is **standalone** — its own `package.json`/`tsconfig.json`, not part
of the root Helio npm workspace.

## Prerequisites

- Node.js ≥ 20 (uses the built-in `fetch`).
- A Helio account: the default API is production (`https://api.helioapp.dev`).
- A Personal Access Token (PAT), the durable agent credential (HEL-148 Phase 1).

## Creating a PAT

In the Helio web app, open **Settings** and create a token under **Personal access tokens**; copy it (it is shown **once**).
Creating or revoking a token takes a signed-in **session** (a PAT cannot mint or revoke tokens, HEL-1858), and a token
expires after 90 days unless you pick another lifetime (at most 365 days). For a local development backend you can
mint one with the API using a session cookie instead:

```bash
# Sign in (the session is a cookie); the CSRF header is required on every cookie-authenticated write
curl -s -c cookies.txt -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"you@example.com","password":"…"}' > /dev/null

# Mint a PAT
curl -s -b cookies.txt -X POST http://localhost:8080/api/tokens \
  -H 'X-Helio-Requested-With: 1' -H 'Content-Type: application/json' \
  -d '{"name":"fable-mcp","expiresInDays":90}' | jq -r .token
# → helio_pat_xxxxxxxx…  (copy this now; it is never shown again)
```

## Configuration

| Env var                                  | Required | Default                    | Notes                                                                                                                 |
| ---------------------------------------- | -------- | -------------------------- | --------------------------------------------------------------------------------------------------------------------- |
| `HELIO_PAT`                              | yes      | —                          | `helio_pat_…`; server fails fast if unset or malformed                                                                |
| `HELIO_API_BASE_URL`                     | no       | `https://api.helioapp.dev` | Base URL of the backend; set `http://localhost:8080` for a local one                                                  |
| `HELIO_API_TIMEOUT_SECONDS`              | no       | `30`                       | Per-request time limit, integer 1 to 300; six long calls use at least 120 (see [Request timeouts](#request-timeouts)) |
| `HELIO_MCP_READ_RESPONSE_CAP_CHARS`      | no       | `25000`                    | Cap on a bounded read tool's text, positive integer (see "Bounded reads")                                             |
| `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` | no       | context's own limit        | Overrides the workspace context's default size budget                                                                 |

`HELIO_API_BASE_URL` must be an absolute `http(s)` URL with no query, no fragment and no userinfo (a user name or password before `@`, not even an empty `@`); otherwise the server refuses to start, naming the variable and never its value. Put the secret in `HELIO_PAT`, not in the URL.

## Request timeouts

Every request to the Helio backend is abandoned after a time limit. The limit is `HELIO_API_TIMEOUT_SECONDS` (integer 1 to 300, default 30), except for six calls that can legitimately run longer. Those get a floor of 120 seconds, and the limit is the larger of the configured value and 120: with the default they wait 120 s, with `HELIO_API_TIMEOUT_SECONDS=200` they wait 200 s.

| Tool (route)                                                                                              | Time limit                              |
| --------------------------------------------------------------------------------------------------------- | --------------------------------------- |
| `ask_dashboard` (`POST /api/dashboards/:id/ask`)                                                          | max(`HELIO_API_TIMEOUT_SECONDS`, 120 s) |
| `propose_patch_set` (`POST /api/refinements`)                                                             | max(`HELIO_API_TIMEOUT_SECONDS`, 120 s) |
| `run_pipeline`, dry or real (`POST /api/pipelines/:id/run`)                                               | max(`HELIO_API_TIMEOUT_SECONDS`, 120 s) |
| `create_csv_data_source` with `content` (multipart `POST /api/data-sources`)                              | max(`HELIO_API_TIMEOUT_SECONDS`, 120 s) |
| `apply_pipeline_proposal` (`POST /api/pipelines/apply-proposal`)                                          | max(`HELIO_API_TIMEOUT_SECONDS`, 120 s) |
| `apply_combined_proposal` (`POST /api/proposals/apply`)                                                   | max(`HELIO_API_TIMEOUT_SECONDS`, 120 s) |
| Everything else, including `create_csv_data_source` with `sourceUrl`, `upload_image` and `apply_proposal` | `HELIO_API_TIMEOUT_SECONDS`             |

Notes:

- Time spent sleeping before a retry after a `429` does not count against the limit.
- A client timeout does not cancel work the backend already started. A timed-out `run_pipeline` may still finish and write its rows and update the pipeline's last run. A timed-out CSV upload may still create the source, so list data sources before retrying to avoid a duplicate. A timed-out `apply_pipeline_proposal` or `apply_combined_proposal` may still create the pipeline (and its sources and dashboard) and run it, so list pipelines before retrying to avoid a duplicate.
- Your MCP client has its own per-request timeout (the MCP SDK default is 60 s), which may be shorter than either limit above and cancel the call first.

## Run

```bash
HELIO_PAT=helio_pat_… npx -y helio-mcp   # MCP over stdio, against production
```

From a clone: `npm install && npm run build`, then `HELIO_API_BASE_URL=http://localhost:8080 npm start`
(without it, production). Versioning and the hosted connector: [docs/helio-mcp-npm.md](https://github.com/matto00/helio/blob/main/docs/helio-mcp-npm.md).

### Wiring into an MCP client

The server speaks MCP over **stdio**. Example client config:

```json
{
  "mcpServers": {
    "helio": {
      "command": "npx",
      "args": ["-y", "helio-mcp"],
      "env": { "HELIO_PAT": "helio_pat_…" }
    }
  }
}
```

Local backend from a clone: `command: node`, `args: [/absolute/path/to/helio-mcp/dist/index.js]` and
`HELIO_API_BASE_URL=http://localhost:8080` in `env`. Diagnostics go to **stderr**; stdout is JSON-RPC only.

## HTTP mode: a claude.ai custom connector (HEL-1709)

`dist/http.js` serves the same tools over MCP Streamable HTTP at `/mcp`, with OAuth sign-in, so Helio can be added
as a remote connector. The stdio entry point above is unchanged. Connector URL: **`https://mcp.helioapp.dev/mcp`**.

How it works: helio-mcp is the OAuth authorization server (SDK `mcpAuthRouter`: registration, authorize, token;
its own handler serves `/.well-known/oauth-authorization-server`, with `grant_types_supported` stated as exactly
`["authorization_code","refresh_token"]`). PKCE `S256` is required. `/authorize` sends the browser to the Helio web
app's `/connect/mcp` consent page; Allow mints a named 90-day PAT through the existing `POST /api/tokens` (with the signed-in session) and
form-POSTs it back to `/oauth/callback`; the access token is that PAT sealed (AES-256-GCM) with
`HELIO_MCP_TOKEN_KEY`. Any instance can serve any request, and every `/mcp` call acts as the PAT's user.

**Tokens and lifetimes (HEL-1713).**

- The access token lives **1 hour** (`expires_in: 3600`). Access tokens issued before this change keep working until
  their own 90-day expiry.
- A client that registered the `refresh_token` grant also gets a **refresh token**: sealed like the rest, valid 30
  days from each issue and never past the PAT's own 90 days. It **rotates on every use** (MCP requires this for
  public clients, and every helio-mcp client is public): the response carries a new refresh token and the old one
  stops working. A client that registered no `grant_types`, or without `refresh_token`, gets an access token only
  and re-authorizes each hour.
- Reuse detection cannot live in helio-mcp (Cloud Run scales to zero and runs up to two instances sharing no
  memory), so each refresh family keeps a **hash** of its current token id in the Helio backend
  (`mcp_refresh_families`, `POST /api/mcp-refresh-families` and `.../:id/rotate`, authenticated with the PAT). The
  refresh token itself is never stored.
- **Reuse revokes everything:** presenting a refresh token that was already rotated deletes the PAT behind the
  family. That ends every refresh token of every family of that PAT, and every access token sealing it stops
  working within `HELIO_MCP_LIVENESS_TTL_SECONDS` (300 s by default), not instantly. There is no grace window: a
  client that retries after a lost response, or two workers refreshing at once, loses the connection and must sign in
  again.
- **Revoking in Settings** ends the connection the same way: its refresh tokens are refused (`invalid_grant`) and
  its access tokens are refused within the liveness TTL.
- Refresh errors are RFC 6749 section 5.2: `invalid_grant` (invalid, expired, rotated, foreign-client or revoked
  token), `invalid_target` (a `resource` other than this server), and `500 server_error` when the backend cannot be
  reached. After a connection failure the same refresh token still works on retry; after a timeout the outcome is
  indeterminate and a retry may count as reuse.
- If the backend refuses to create a family when the code is exchanged (anything but a `401`), sign-in still
  succeeds with an access token and no refresh token; a `401` there means the PAT was already revoked and the
  exchange answers `invalid_grant`.

**`/mcp` and the methods.** Bearer verification comes before the method check, so an **unauthenticated** `GET` or
`DELETE /mcp` answers **`401`** with `WWW-Authenticate` (that challenge is how a client discovers the authorization
server). An **authenticated** `GET` or `DELETE` answers **`405`** with `Allow: POST` (the server offers no
server-initiated stream, which the MCP specification permits).

### Environment variables

| Variable                           | Required | Meaning                                                                                                                                    |
| ---------------------------------- | -------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| `HELIO_MCP_PUBLIC_URL`             | yes      | This service's public origin, no path (`https://mcp.helioapp.dev`).                                                                        |
| `HELIO_APP_URL`                    | yes      | Helio web app origin (consent page; the only CORS origin).                                                                                 |
| `HELIO_API_BASE_URL`               | yes      | Helio backend the tools call.                                                                                                              |
| `HELIO_API_TIMEOUT_SECONDS`        | no       | Per-request time limit in seconds, integer 1 to 300 (default 30); six long calls use at least 120 ([Request timeouts](#request-timeouts)). |
| `HELIO_MCP_TOKEN_KEY`              | yes      | base64 of exactly 32 bytes. From Secret Manager; never logged.                                                                             |
| `HELIO_MCP_TOKEN_KEY_PREVIOUS`     | no       | Prior key, rotation window only (open-only).                                                                                               |
| `PORT`                             | no       | Default 8080.                                                                                                                              |
| `HELIO_MCP_LIVENESS_TTL_SECONDS`   | no       | 1..3600, default 300: how often a token's PAT is re-checked against the backend.                                                           |
| `HELIO_MCP_LARGE_BODY_SLOTS`       | no       | 1..16, default 2 (deploy pins the measured 1): concurrent requests over 8 MiB, chunked or content-encoded.                                 |
| `HELIO_MCP_ALLOWED_REDIRECT_HOSTS` | no       | Comma list; unset = any https host. The deploy script defaults to `claude.ai,claude.com`.                                                  |

Bad or missing values exit non-zero naming the variable, never its value. Local run: `npm run dev:http`.

`HELIO_API_BASE_URL` must be an absolute `http(s)` URL with no query, no fragment and no userinfo (a user name or password before `@`, not even an empty `@`); otherwise the server refuses to start, naming the variable and never its value. The same rule applies here.

### Deploying (owner runs every step)

1. Service account: `gcloud iam service-accounts create helio-mcp-sa --project=helio-493120`.
2. Key: `openssl rand -base64 32 | gcloud secrets create helio-mcp-token-key --data-file=- --project=helio-493120`,
   then grant `roles/secretmanager.secretAccessor` on it to the `helio-mcp-sa` service account.
3. Image: `docker build -t <registry>/helio-mcp:<tag> helio-mcp && docker push ...`.
4. `HELIO_API_BASE_URL=<backend url> bash infra/deploy-mcp.sh --image=<registry>/helio-mcp:<tag>`
   (request-based billing, min 0 / max 2 instances, 1 GiB, concurrency 5; sizing in the change's `measurements.md`).
5. Domain: map `mcp.helioapp.dev` to the `helio-mcp` service (Cloud Run domain mapping) and add the DNS records it prints.
6. Build the frontend with `VITE_MCP_ORIGIN=https://mcp.helioapp.dev` (set in `cd-frontend.yml`).
7. In claude.ai: Settings, Connectors, Add custom connector, URL `https://mcp.helioapp.dev/mcp`, sign in to Helio, Allow.

Post-deploy checks: (a) `req.ip` is the real client behind Cloud Run (trust proxy is 1): two different clients must
not share a rate-limit bucket; (b) small requests are not re-framed as chunked by the platform (they would contend
for large-body slots): a normal `tools/list` must never return `429`.

### Operating notes

- **Revoking:** each connector authorization (and every reconnect) mints a new PAT named `MCP connector: ...` in
  Helio Settings, API tokens. Revoke it there; within `HELIO_MCP_LIVENESS_TTL_SECONDS` per instance the connector gets a 401 and re-authorizes,
  and its refresh tokens are refused at once.
- **Release order:** deploy the backend first (migration V147 and the two family routes), then helio-mcp. An MCP
  deployed first still signs users in but issues no refresh token until the backend has the routes.
- **Rate limits:** `/register` 60/h, `/token` and `/authorize` 300/15 min, `/oauth/*` 60/min, per IP per instance;
  with `--max-instances=2` the effective limit is double.
- **Logs:** one line per request (method, path, status). The Cloud Run request log holds only sealed query strings
  (a pending request, no PAT; the PAT travels in a POST body only).
- **Size:** Cloud Run caps HTTP/1 requests AND responses at 32 MiB (a tool result is buffered into one JSON response, so a result over 32 MiB cannot be returned), so `/mcp` answers `413` above that. A CSV whose JSON-escaped
  body exceeds it (control-byte-heavy CSVs near the 15 MiB cap expand 6x as `\uXXXX`; quotes/newlines at most 2x)
  must be created through stdio.
- **Key rotation:** deploy with `USE_PREVIOUS_KEY=1` and the old key in `helio-mcp-token-key-previous` so existing
  tokens keep opening. Dropping the previous key invalidates every issued access and refresh token AND every registered client id
  (client ids are sealed too); connectors then re-register on their own.

## Tool catalog

| Tool                    | Endpoint(s) used                                                  | Purpose                                                                                                                                                                                                                                  |
| ----------------------- | ----------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `list_dashboards`       | `GET /api/dashboards`                                             | Paginated dashboard list                                                                                                                                                                                                                 |
| `get_dashboard`         | `GET /api/dashboards` + `GET /api/dashboards/:id/export`          | One dashboard **with its panels** (composed — see below)                                                                                                                                                                                 |
| `list_data_sources`     | `GET /api/data-sources`                                           | Data sources (csv/rest_api/sql/static); paged (default 7) and capped, `lean` mode (**HEL-1765**)                                                                                                                                         |
| `list_source_objects`   | `GET /api/data-sources/:id/preview` or `/api/sources/:id/preview` | Inspect a source's shape (composed — see below)                                                                                                                                                                                          |
| `list_pipelines`        | `GET /api/pipelines`                                              | Pipeline summaries in a paged envelope (default 12), `lean` mode (**HEL-1765**)                                                                                                                                                          |
| `get_pipeline`          | `GET /api/pipelines/:id` + `GET /api/pipelines/:id/steps`         | One pipeline **with its steps** (composed)                                                                                                                                                                                               |
| `analyze_pipeline`      | `GET /api/pipelines/:id/analyze`                                  | Source schema + per-step input/output schema                                                                                                                                                                                             |
| `list_pipeline_shapes`  | `GET /api/pipeline-shapes`                                        | Smart pipeline shape catalog (id/label/description/paramsSchema/outputContract, **HEL-400**)                                                                                                                                             |
| `describe_step_type`    | _(none; read-only lookup)_                                        | One step type's full config contract (keys, allowed values, example), pinned to the backend's authorable types and the filter engine's operators (**HEL-1766**)                                                                          |
| `get_workspace_context` | fan-out (see below)                                               | One compact snapshot of the whole workspace (**HEL-222**), now including `pipelineShapes` (**HEL-400**), source `inferredSchema`, and pipeline `outputs[]` (kind/schema/placements) instead of an implicit output DataType (**HEL-907**) |

The Output/pipeline/placement tool families (`add_output`/`update_output`/`delete_output`/`list_outputs`/`get_output_rows`/`preview_outputs`/`get_output_capabilities`, `add_outputs_from_shape`, `place_outputs`/`create_content_panel`) added by HEL-906/HEL-907 are not yet documented in this catalog table — a known gap, flagged rather than silently left stale; see `src/tools/outputs.ts`/`src/tools/pipelines.ts`/`src/tools/placements.ts` for their descriptions in the meantime.

### Output provenance (HEL-1206)

`get_output_provenance(outputId)` reads `GET /api/outputs/:id/provenance`: the source(s) feeding an
Output (name + kind), its pipeline, the step path to its node, the last non-dry run (status,
completedAt, row count of the Output's own node snapshot) and assertion counts, in one call. It
never carries `errorLog` or assertion `observed` values. Status codes, probed live: `200`; `404`
for an unknown/malformed/unreadable Output id; `401` for a missing or invalid token. A separate
tool rather than a field on `get_output`, so ordinary Output reads do not pay its query budget.

### Insight Outputs and ask-your-data (HEL-1747)

`insight` is an Output kind on `add_output`, `add_outputs_from_shape`, `create_pipeline`,
`propose_pipeline` and the apply/analyze proposal tools; the tool descriptions document its config
keys (`preset`, `prompt`, `reads`, `refresh`, `maxSentences`, `maxChars`, `model`). Three tools wrap
the existing routes and return the backend body unchanged:

- `get_output_insight(outputId)` reads `GET /api/outputs/:id/insight` (never renders; role-shaped).
- `refresh_insight(outputId)` posts `POST /api/outputs/:id/insight/refresh` (202, asynchronous).
- `ask_dashboard(dashboardId, question)` posts `POST /api/dashboards/:id/ask` (server model, cited
  answer, optional `pin` to keep the question as an insight Output through `add_output`).

The agent exit criterion is scripted in `src/insightExitCriterion.test.ts` against bodies recorded
from the real routes (`shared-test-fixtures/insight/exit-criterion.json`).

### Output history (HEL-1274)

`get_output_history(outputId, limit?, since?, includeSummaries?)` reads
`GET /api/outputs/:id/history`: the last N recorded values (`limit` 1..100, default 30) of an Output in
one call, as `sparkline` (oldest first) and `points` (newest first), plus the Output's
`config.compare` resolved to `current`/`baseline`/`delta`/`pct`/`availableFrom`. Values are non-null
only for **metric** Outputs. History is thinned as it ages, so a `previous_run` baseline is the
second-newest _retained_ point, not necessarily the last run. `points[].summary` is dropped unless
`includeSummaries: true`. `add_output`, `update_output`, `create_pipeline` and `propose_pipeline`
document the optional `config.compare` (`previous_run | 1d | 7d | 30d | custom:<ISO-8601 duration>`);
the backend validates it (400 otherwise), and `place_outputs` does not take it.

### Output-panel controls (HEL-1193)

`get_output_filter_capabilities(outputId)` reads `GET /api/outputs/:id/filter-capabilities`
(per column: `operators` and `controlKinds`; not to be confused with `get_output_capabilities`,
the pipeline node's field-mapping menu). `add_output_control` / `update_output_control` /
`remove_output_control` (`dashboardId` + `panelId`) read-modify-write the panel's
`config.controls`; `add_output_control` mints the id and, when `column` is omitted, binds the
first column in schema order whose `controlKinds` includes the kind. An ineligible control is
the backend's HTTP 400 `control not eligible: column '<c>', kind '<k>'`, surfaced unchanged.
Proposals (`propose_dashboard`, `apply_proposal`, `apply_combined_proposal`,
`replace_dashboard_contents`) take a first-class `controls` array on output panels;
`get_workspace_context` lists each output placement's `controls`. Patch sets are not checked
at propose time: `apply_patch_set` answers HTTP 200 with `failure: "control not eligible: ..."`.

### Write / composition tools

| Tool                      | Endpoint                                  | Purpose                                                                                                                                                                                                                                                                                                         |
| ------------------------- | ----------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `create_data_source`      | `POST /api/data-sources` (static)         | Create a static source from inline columns + rows                                                                                                                                                                                                                                                               |
| `create_csv_data_source`  | `POST /api/data-sources` (multipart, csv) | Create a CSV source from inline text content — no filesystem access needed                                                                                                                                                                                                                                      |
| `create_connector`        | `POST /api/connectors`                    | Create a **credential-less** Connector only (`authType: none`, **HEL-886**) — accepts no credential under any key; a credentialed host (`authType: bearer/api_key`) is refused with a next step naming the in-app `/connectors` page, no Connector created                                                      |
| `create_rest_data_source` | `POST /api/sources` (`type: rest_api`)    | Create a REST API source against an existing `connectorId` (from `list_connectors`/`create_connector`); returns the companion DataType or a `fetchError`                                                                                                                                                        |
| `create_sql_data_source`  | `POST /api/sources` (`type: sql`)         | Create a SQL source; returns the companion DataType or a `fetchError`                                                                                                                                                                                                                                           |
| `create_pipeline`         | `POST /api/pipelines`                     | Create a pipeline (sourceId or inline source, `steps[]`, optional `outputs[]`) in one agent-facing call (**HEL-907**)                                                                                                                                                                                           |
| `add_pipeline_step`       | `POST /api/pipelines/:id/steps`           | Append a transform step (config keyed by step type; `parentStepId` for tree shape, **HEL-907**). **HEL-1069:** `attachAsTail:true` = new sibling lane (needs `parentStepId`), `false` = deliberate splice, omitted = errors instead of silently re-parenting existing steps; result carries `reparentedStepIds` |
| `run_pipeline`            | `POST /api/pipelines/:id/run`             | Run to completion (synchronous — rows exist on return, no polling). **HEL-1069:** returns `runId`, `stepRowCounts`, and `warnings[]` for zero-row steps with a non-empty input                                                                                                                                  |
| `create_dashboard`        | `POST /api/dashboards`                    | Create an empty dashboard                                                                                                                                                                                                                                                                                       |
| `update_panel_appearance` | `PATCH /api/panels/:id`                   | Update panel appearance (partial)                                                                                                                                                                                                                                                                               |
| `update_panel`            | `PATCH /api/panels/:id`                   | Update a panel's title/type/config in place (**HEL-627**) — placement fields only (**HEL-907**); `config`/`appearance` are genuine per-field partial merges; `type` is validated against the panel's stored kind (no-op on match, 400 on mismatch)                                                              |
| `update_data_source`      | `PATCH /api/data-sources/:id`             | Rename a data source and/or edit a REST/SQL source's settings in place (**HEL-328**, **HEL-1907**)                                                                                                                                                                                                              |
| `update_pipeline`         | `PATCH /api/pipelines/:id`                | Rename a pipeline (**HEL-328**) — rename-only, no other field is patchable                                                                                                                                                                                                                                      |
| `update_pipeline_step`    | `PATCH /api/pipeline-steps/:id`           | Edit a step's config and/or position in place (**HEL-328**) — no `type` field (immutable at the backend)                                                                                                                                                                                                        |
| `teardown_resources`      | `POST /api/workspace/teardown`            | Bulk-delete every owned data source/pipeline/dashboard carrying a `tag` (**HEL-366**; dashboards added **HEL-907**); refuses the whole call on any out-of-batch dependent; `dryRun: true` previews without deleting                                                                                             |

Each write tool (`create_google_sheets_data_source`, off in production for now: [docs/google-sheets-tool.md](docs/google-sheets-tool.md)) returns the created resource's id so an agent can chain the
canonical path without re-listing. A panel now binds to an Output via
`place_outputs` (see the Output tool families noted above), not `bind_panel`
(removed, **HEL-907** — the DataType-bound field-mapping panel-creation path
no longer exists). `create_csv_data_source` does not return a companion
DataType inline (same as `create_data_source`) — inspect it via
`list_source_objects`.
`create_rest_data_source`/`create_sql_data_source` return `dataType: null` +
`fetchError` when the initial fetch/query fails at creation time, rather than
an opaque error, so the agent can diagnose and retry. Credentials (SQL
password, REST bearer token/api-key value) are redacted server-side and never
appear in any of these tools' results.

### Refinement tools (conversational, over live state — HEL-411)

| Tool                | Endpoint                                              | Purpose                                                                                                                                                                                                                                                                                                                                  |
| ------------------- | ----------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `propose_patch_set` | `POST /api/refinements`                               | Turn a natural-language message into a reviewable `PatchSet`, grounded in a target dashboard/pipeline's REAL current live state + workspace-wide context — writes NOTHING. `conversationId` (optional) continues the same conversation across turns.                                                                                     |
| `apply_patch_set`   | `POST /api/patch-sets/apply` (**HEL-406**, unchanged) | Apply an accepted `PatchSet` atomically — every edit applies in order, and a mid-set failure rolls back everything already applied. Does NOT decompose into individual `update_panel`/`update_pipeline`/etc. calls — the atomic primitive, not a loop. Returns `applicationId` (**HEL-413**) when the apply succeeded and was journaled. |
| `undo_patch_set`    | `POST /api/patch-sets/:id/undo` (**HEL-413**)         | Undo a previously-applied `PatchSet`, using the `applicationId` a successful `apply_patch_set` call returned. Restores every edit to its pre-apply state, or restores NONE of them — a resource changed since the apply, or a delete edit with no restoring create API, refuses the whole undo rather than partially reverting.          |

`propose_patch_set` + `apply_patch_set` are the conversational-refinement analogue of
`propose_dashboard`/`apply_proposal` above, but target an EXISTING dashboard/pipeline instead of
creating a new one, and produce N targeted edits (a `PatchSet`) instead of a whole-dashboard
`DashboardProposal`. Typical flow: `propose_patch_set({target: {kind: "dashboard", id}, message:
"make that a bar chart, group by month"})` → inspect/edit the returned `patchSet` → `apply_patch_set
({patchSet})` → optionally `undo_patch_set({applicationId})` to revert it.

### Layout version precondition (HEL-1524)

Every dashboard an agent reads (`list_dashboards`, `get_dashboard`) and every layout write returns the server's
`layoutVersion`. It bumps on every layout change (a browser tab, another agent, a panel create or delete).

- `update_dashboard_layout` **requires** `expectedLayoutVersion`: the `layoutVersion` of the dashboard as you last
  read it. This is a breaking change to the tool's input: a call without it is rejected by the tool schema before
  any request is sent. Callers written before HEL-1524 that omit it now get a validation error; read the
  dashboard first and pass its `layoutVersion` (**contract change**: no fallback, not optional).
- `auto_layout_dashboard` accepts an optional `expectedLayoutVersion`, sent when given. Without it the server packs
  against the live layout and keeps every panel you did not name.
- `place_outputs` sends no precondition on its internal pack (its own creates already made any held version stale);
  its result carries the new `layoutVersion` when a pack ran.
- If the layout changed since your read, nothing is saved and the tool returns an error result (`isError`) whose JSON
  is `{error: "layout_conflict", message, expectedLayoutVersion, currentLayoutVersion, dashboard, nextStep}`.
  `dashboard` is the server's current dashboard: recompute against `dashboard.layout` and call again with
  `expectedLayoutVersion: dashboard.layoutVersion`. The tool never retries for you, with or without the
  precondition. A `place_outputs` pack conflict also carries `createdPanelIds` (created but **not positioned**).
- `apply_patch_set`: put `expectedLayoutVersion` in the `patch` of any dashboard `update` edit that sets `layout`.
  A stale version rolls the whole set back and answers HTTP 200 with `edits: []`, no `applicationId` (omitted), and
  `failure: "This dashboard's layout was changed elsewhere; the layout was not saved."` (no dashboard in the body).
  Match on that `failure`, re-read with `get_dashboard`, rebuild the layout patch, and resubmit with the new version.

### Moving panels without the full layout (HEL-1768)

- `move_panels` changes only the `x`/`y`/`w`/`h` you name for the panels you name, for one breakpoint (`items`,
  default `lg`) or several (`layouts`). Every other panel keeps its stored placement and unnamed breakpoints are not
  sent (the backend may still strip placements of panels that no longer exist). No `layoutVersion` or panel list is
  needed: the tool reads the live layout and writes against its version. A panel absent from a named breakpoint needs
  all four fields; every named id must be a live panel of the dashboard (else an error, nothing written).
- If another writer changes the layout meanwhile, the tool re-applies only your named changes to the new layout and
  retries, at most 3 writes. If a panel you named was changed by someone else, or the attempts run out, it returns
  an `{error: "layout_conflict"}` result with `reason` (`named_panel_changed`, `attempts_exhausted` or
  `version_mismatch`), `attempts`, `currentLayoutVersion`, `dashboard` and `nextStep`; re-plan and call `move_panels` again. An optional
  `expectedLayoutVersion` makes the call strict: one attempt, no retry.
- The server validates geometry. Because the whole named breakpoint is rewritten, an existing overlap between other
  panels in it also fails (400) and names them. `get_dashboard` finds the dashboard in the first 200 listed, as
  elsewhere.
- `create_content_panel` accepts optional `w`/`h` (12-column units; the other defaults to 4) and sizes the new panel
  through `auto_layout_dashboard`; the result carries the resulting `layoutVersion`. Without them the panel lands at
  the bottom at the default size. Use `auto_layout_dashboard` to arrange several panels at once.

Plus one **resource**: `helio://workspace/context` — the same payload as
`get_workspace_context`, so an MCP client can attach it as ambient context.

Tool descriptions encode the canonical `Source → Pipeline → Output →
Dashboard` path (HEL-904/HEL-907): a Panel binds to an Output (`nodeStepId: null`
means the Output is attached directly to the pipeline's source; otherwise it
targets a specific step's projected schema). Binding a fieldMapping against a
column that isn't actually in the targeted node's grounded schema is rejected —
the error is surfaced verbatim, never worked around.

### End-to-end composition

`e2e/sleeper-rebuild.ts` (with `HELIO_PAT` + `HELIO_API_BASE_URL`) drives the
write tools through a real MCP client to build several full dashboards from
scratch — source → pipeline (single-call `create_pipeline` with `steps[]`/
`outputs[]`) → run → dashboard → `place_outputs` — then reads them back to
assert the chain, plus a daily schedule set+read-back. This is the
composition verified rendering real data in the running app (see
`docs/agent-native.md` → "End-to-end proof"). `scripts/verify.ts`
(`npm run verify`) is the companion verification harness — every read tool plus
a small `create_pipeline`/`add_outputs_from_shape` write check; it does not
compose a dashboard.

## Context serializer

`get_workspace_context` (and the resource) return one snapshot (HEL-907
design.md Decision 6 — retargeted onto Outputs, types/metrics dropped
entirely):

```
{ generatedAt, counts,
  dataSources: [{id,name,type,tag,inferredSchema:[{name,type}]}],
  pipelines:   [{…summary, steps:[{position,type,outputColumns[],validationError}],
                 lastRunAssertions, outputs:[{id,name,kind,nodeStepId,schema[],placements[{dashboardId,panelId,controls[]}]}]}],
  dashboards:  [{id,name,panelCount}],
  pipelineShapes, truncation, agentContext, connectors, outputsError? }
```

`outputsError` (**HEL-1617**) appears only when the Outputs fetch failed (e.g. a 429 past the retry budget): every
pipeline's `outputs` is then `[]` and `outputsError` carries the failure message, so an agent can tell "fetch failed"
from "no Outputs". A failure of the core fetches (sources, dashboards, pipelines, shapes) still fails the call with
an `isError` rate-limit result.

### Bounded reads (HEL-1765)

`get_workspace_context`, the `helio://workspace/context` resource, `list_data_sources`, `list_pipelines` and
`get_dataset_rows` never return text longer than **25,000 characters** (`HELIO_MCP_READ_RESPONSE_CAP_CHARS`, a positive
integer; `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` still overrides the context's own limit). A page that would exceed it
is shortened by whole entities, never by cutting text, and says so in a `page` marker: `returned`, `total`,
`stoppedBy` (`end` | `limit` | `cap`) and, while more remain, `next` holding the exact arguments of the next call. Only
two cases exceed the cap, both flagged: one entity that alone is larger (`oversizedEntity: true`), and a context whose
non-paged sections (agent context, dashboards, shapes, connectors) alone exceed it
(`truncation.structuralFloorExceedsBudget`).

| Tool                               | Default page              | Paging arguments                                                                   | `lean` item                       |
| ---------------------------------- | ------------------------- | ---------------------------------------------------------------------------------- | --------------------------------- |
| `list_data_sources`                | 7 (was the server's 200)  | `limit`, `offset`, `tag`                                                           | `{id, name, type, tag?}`          |
| `list_pipelines`                   | 12 (was every pipeline)   | `limit`, `offset`, `tag`                                                           | `{id, name, tag?, lastRunStatus}` |
| `get_dataset_rows`                 | 50 (was the server's 200) | `limit`, `cursor` (a cap-shortened page's `nextCursor` resumes after its last row) | n/a                               |
| `get_workspace_context` / resource | cap-fitted                | `dataSourceOffset`, `pipelineOffset`, `concise`                                    | n/a                               |

`list_pipelines` now returns an envelope `{items, total, offset, limit, page}` instead of a bare array. The context
adds data sources first, then pipelines, so a full-mode first page of a large workspace may hold no pipelines: follow
`truncation.page.next` or pass `concise: true`. Sources beyond the context's own 200-source fetch are reported in
`paginationTruncatedResources` and read with `list_data_sources` at `offset: 200`.

It is a **client-side fan-out** over existing endpoints, bounded (**HEL-1619**, **HEL-1625**). Call budget, for `P` pipelines,
`Op` Outputs that have at least one panel and `D` distinct dashboards hosting those panels:

- **8 fixed** requests: data sources, dashboards, pipelines, pipeline shapes, preferences, agent memory, connectors,
  and one page of `GET /api/outputs`.
- **+ 1** `GET /api/pipelines/context-details`: every pipeline's steps (for `laneTree`) and its latest run's
  assertion summary (`lastRunAssertions`) in one response.
- **+ 1** `GET /api/pipelines/context-analyze` (HEL-1625): every pipeline's analyze `steps` and `warnings` (steps'
  output columns, `validationError`, warnings) in one response.
- **+ A** `GET /api/pipelines/:id/analyze` for each pipeline the analyze batch omits (a pipeline whose analysis failed
  on the server, or every pipeline when the batch is unavailable); normally 0 or a handful.
- **+ Op** `GET /api/outputs/:id/panels`: an Output whose `GET /api/outputs` item reports `panelCount: 0` is not
  asked (its `placements` is `[]`); an item with no `panelCount` (older server) is asked.
- **+ D** `GET /api/dashboards/:id/export` for each dashboard that hosts a placement (panel controls).

Total `8 + 2 + Op + D + A`, **constant in P**. Measured on the 55-pipeline / 110-Output / 19-placed / 1-dashboard
fixture (`contextBudgetFixture.ts`, through the real `HelioHttpClient`): **31 requests, at most 6 in flight**
(A = 1: the fixture's one pipeline whose analysis fails), and the same 31 on a 200-pipeline fixture with the same
placements. Before HEL-1625 it was 84 (`8 + 1 + P + Op + D`), and before HEL-1619 **339 requests with 220 in
flight**, past the default `RATE_LIMIT_REQUESTS_PER_WINDOW` of 120 per 60 s. Every request goes through one per-call limiter (`MAX_IN_FLIGHT = 6`), fixed fetches included.

The payload is byte-identical to the unbatched code's (`__golden__/` is the pre-change output on that fixture,
asserted on every path below). If `GET /api/pipelines/context-details` is missing (an older server answers 404)
or fails, each pipeline is read as before (`run-history` and `GET /api/pipelines/:id/steps`, i.e. `8 + 1 + 3P + Op + D`
= 194 on the fixture, still fewer than the 339 it replaces); a pipeline the response omits is read the same way. Any
fallback other than a 404 writes one `helio-mcp: GET /api/pipelines/context-details unusable (...)` line to stderr,
so a client/server shape mismatch is visible instead of silently costing about 3.5x the requests.

`GET /api/pipelines/context-analyze` follows the same rules: a 404 (an older server) is silent and every pipeline is
analyzed as before (`8 + 2 + P + Op + D`, 85 on the fixture); a failure, a body without an `items` array, or omitted
pipelines write one `helio-mcp: GET /api/pipelines/context-analyze unusable (...)` line, and exactly the omitted
pipelines are analyzed per pipeline. The payload is the same on every path. The hosted MCP keeps the per-pipeline
analyze until `deploy-mcp.sh` is run; the consumer must also rebuild `helio-mcp/dist` (gitignored, not rebuilt by a
merge) to get any of this.

For workspace-sized data (handfuls of each) this is comfortably fast. There is no more per-column sample-row/statistics fetch —
that was the DataType/Metric enumeration (HEL-857's 220k-char overflow) that
no longer exists in this model; a 25-source/43-pipeline fixture
(`context.test.ts`) verifies the result stays comfortably under the byte
budget without a separate truncation strategy.

**When to add a backend `/api/context`:** only if the remaining fixed and per-placement requests become the bottleneck.

> **spray-json gotcha (load-bearing):** the backend omits `Option` fields that
> are `None` from the JSON entirely. An Output attached directly to a
> pipeline's source has `nodeStepId = None`, so the wire has **no
> `nodeStepId` field at all**. The serializer normalizes a missing
> `nodeStepId` to `null` — reading `nodeStepId === null` without that
> normalization would fail to distinguish it from a step-targeted Output on
> the wire.

## Endpoint reality vs. the brief

The Phase-2 brief's endpoint→tool map named three endpoints that **do not exist
on `main`**. Each is composed from endpoints that do, with the composition
documented at the call site in `src/helioApi.ts`:

1. **`GET /api/dashboards/:id`** — no single-dashboard GET exists. `get_dashboard`
   finds the record in the dashboard list and pulls panels from `/:id/export`.
2. **`GET /api/dashboards/:id/panels`** — no per-dashboard panel list exists;
   panels come from the export snapshot (above).
3. **`GET /api/data-sources/:id/sources`** — documented in `openspec/config.yaml`
   but never implemented. `list_source_objects` surfaces the real per-source
   `/preview` instead (CSV/static → headers+rows; REST/SQL → row objects),
   selecting the endpoint by source type exactly as the frontend's `usePanelData`
   does.

These are wrappers over real endpoints — no backend logic is duplicated. If a
future tool needs behavior the API genuinely lacks, that is a signal to add a
backend endpoint deliberately, not to thicken this server.

## Verifying

`scripts/verify.ts` spawns the built server with the real MCP SDK **client** over
stdio and exercises every read tool, the resource, and the `create_pipeline` /
`add_outputs_from_shape` write tools:

```bash
npm run build
HELIO_API_BASE_URL=http://localhost:8080 HELIO_PAT=helio_pat_… npm run verify
```

The run drives the server under `HELIO_PAT` itself and mints and revokes no token (creating or revoking a PAT takes a
session, HEL-1858; create `HELIO_PAT` in Settings first). At the end it deletes every pipeline and inline data source
it created, each by exact id and each confirmed (404). A failed teardown prints the id and exits non-zero.

The write payloads are built by `scripts/verifyPayloads.ts`.
`scripts/verifyPayloads.test.ts` (collected by the root Jest run) sends each one
through the real registered tool in-process, so a payload the tool's input
schema rejects fails the suite without a backend.

### Isolated verify run (HEL-1297)

The harness's last section proves `get_output_history` with 30 real pipeline runs and reads all 30
points back in one call. Against the shared dev database that read can come back short: every worktree
backend shares one DB and each runs the hourly Output-history retention pass (HEL-1272), whose thin
`DELETE` covers **every** Output in the table using the **purging** backend's own policy. A sibling
backend at defaults collapses the fixture to about one point per five minutes, whatever
`OUTPUT_HISTORY_*` the verify backend itself runs with. (HEL-1343's lock-busy retry makes contending
backends purge _more_ often, not less.) The harness fails loudly rather than passing falsely, but it
fails intermittently. Plain `npm run verify` against a shared DB is therefore a smoke run only.

For the deterministic check use the isolated mode:

```bash
npm run build                                 # helio-mcp/dist
(cd ../backend && sbt assembly)               # backend/target/scala-2.13/helio-backend.jar
npm run verify:isolated
```

It needs `psql`, `createdb`, `dropdb`, `java` and `backend/.env` (its `DATABASE_URL` supplies the
Postgres host and credentials; the role needs `CREATEDB`). No other lane's DB or server is touched. It:

1. creates a uniquely named database `helio_verify_<random hex>`;
2. starts the backend jar as the JVM itself (the recorded PID is the server) on an OS-chosen
   ephemeral port, against that database, with `OUTPUT_HISTORY_PURGE_INTERVAL_MINUTES=1440` and
   `OUTPUT_HISTORY_LOCK_RETRY_SECONDS=86400` (capped at the interval by the backend), so after its
   startup pass no retention pass can fall inside the run, a busy or failed one included;
3. waits for the startup pass to finish (a second scheduler tick is observed in `pg_stat_user_tables`);
4. checks the port's listener is the recorded JVM, registers a throwaway user, confirms that user's row
   is in the dedicated database, and mints a bootstrap PAT;
5. runs the unchanged `scripts/verify.ts`, then revokes the PAT, stops the JVM by its recorded PID and
   drops the database by its recorded name, whether the run passed, failed or was interrupted
   (Ctrl-C); any removal it cannot confirm is named on stderr and makes the exit non-zero.

**Why it holds when other backends purge.** A purge can only delete rows in the database its backend
connects to. Nothing else connects to the dedicated database, so no other backend's pass, at any
interval, can reach the fixture. The lock-retry interaction (HEL-1343) is closed the same way: sibling
backends cannot take the purge advisory lock on a database they never open, and the isolated backend's own
overlap with a pipeline run (a write-time payload trim takes the same key shared) would re-arm a pass
only after the retry window, which is pinned to the 1440-minute interval.

Every identifier it creates (database, uploads directory, JVM PID, user id, PAT id, harness PID) is
printed as a `LEDGER` line and appended to a ledger file under the OS temp dir (path printed first), so
an interrupted or crashed run leaves exact names for manual removal. The cost is one JVM and Flyway
migration on a fresh database, roughly 20 seconds. The isolated backend also lifts the per-user API and
pipeline-run rate limits, since it has one user and a 429 whose `Retry-After` outlasts the MCP client's
60 second request timeout would otherwise fail the run.

## Project layout

```
src/
  index.ts       MCP server entry (stdio); registers tools + the context resource
  config.ts      env → { baseUrl, pat }, fail-fast on missing/malformed PAT
  httpClient.ts  thin typed fetch wrapper (mirrors frontend httpClient conventions)
  helioApi.ts    one typed function per capability (incl. the composed ones)
  context.ts     workspace-context serializer (HEL-222)
  types.ts       TS mirrors of the backend response shapes
  tools/read.ts  registers the read tools + get_workspace_context
  tools/write.ts registers the write/composition tools
scripts/
  verify.ts          end-to-end harness (real MCP client over stdio)
  verifyPayloads.ts  pure builders for verify's write-tool payloads
  verifyFixtures.ts  verify's exact-id fixture ledger + teardown (mints no PAT)
  verifyIsolated.ts  `npm run verify:isolated` entry (HEL-1297)
  isolatedRun.ts     isolated run lifecycle: dedicated DB, backend JVM, harness, teardown
  isolatedDb.ts      psql/createdb/dropdb helpers and backend/.env parsing
  isolatedBackend.ts backend JVM launch, identity check, stop by exact PID
  isolatedAuth.ts    throwaway user + bootstrap PAT
```
