/**
 * Registers the Phase-3 write/composition tools. Each tool is a thin call to an
 * existing Helio endpoint and returns the created resource (with its id) so an
 * agent can chain the canonical path Source → Pipeline → Output → Dashboard
 * (HEL-903/904/907; DataType/Metric retired outright, no wire trace remains)
 * without re-listing. No business logic lives here — the backend owns
 * validation.
 */

import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { HelioApi } from "../helioApi.js";
import { createConnectorSchema } from "./connectorSchema.js";
import {
  augmentFetchErrorWithConnectorsHint,
  createConnectorHandler,
} from "./connectorHandlers.js";
import { assertExactlyOneCsvInput } from "./csvDataSourceSchema.js";
import {
  createRestDataSourceSchema,
  REST_RATE_LIMIT_DESCRIPTION,
  REST_READ_LIMITS_DESCRIPTION,
} from "./restDataSourceSchema.js";
import { guarded } from "./writeResult.js";
import { registerWriteSourceTools } from "./writeSources.js";
import { registerWritePipelineStepTools } from "./writePipelineSteps.js";
import { registerBigQuerySourceTools } from "./bigQuerySource.js";
import { registerGoogleSheetsSourceTool } from "./googleSheetsSource.js";
import { registerWriteDashboardTools } from "./writeDashboards.js";
import { registerWriteEditTools } from "./writeEdits.js";
import { registerWriteLayoutTools } from "./writeDeletesLayout.js";

// HEL-907 task 3.6: `boundPipelineStepSchema` REMOVED outright -- its only real caller,
// create_bound_panel, is retired (see below); pipelineProposal.ts owns its own separate,
// clientId/parentStepId-bearing step schema now.

export function registerWriteTools(server: McpServer, api: HelioApi): void {
  registerWriteSourceTools(server, api);

  server.registerTool(
    "create_csv_data_source",
    {
      title: "Create data source (CSV)",
      description:
        "Create a `csv` data source from EITHER inline CSV text content OR an HTTPS `sourceUrl` — " +
        "exactly one of `content`/`sourceUrl` is required; supplying neither or both fails before " +
        "any HTTP call, naming both arguments. `content` — no filesystem access from the MCP " +
        "process required — posts as a multipart upload to the same endpoint the UI's file-upload " +
        "flow uses; that source's refresh always re-reads the originally-uploaded content, and it " +
        "cannot refresh on a schedule. `sourceUrl` MUST be `https` (an internal/link-local address " +
        "is also rejected); the backend fetches it at create time, and — unlike `content` — a " +
        "URL-backed source RE-FETCHES the URL on every manual refresh AND on every scheduled " +
        "pipeline run, so it is the only variant that reflects upstream changes automatically. This " +
        "tool accepts NO caller-supplied filesystem `path` of any kind — only `content` or " +
        "`sourceUrl`. Returns the created source id ONLY -- creates no pipeline and no Output; " +
        "build a pipeline over the returned source id (create_pipeline) with an `outputs[]` entry " +
        "if a panel-bindable projection is needed, or add_output onto an existing pipeline " +
        "afterward. Optional `tag` (HEL-366, free-form grouping key, max 200 chars) lets a whole " +
        "workflow run's resources be torn down together later with teardown_resources.",
      inputSchema: {
        name: z.string().min(1),
        content: z.string().min(1).optional(),
        sourceUrl: z.string().min(1).optional(),
        tag: z.string().min(1).max(200).optional(),
      },
    },
    ({ name, content, sourceUrl, tag }) =>
      guarded(() => {
        assertExactlyOneCsvInput(content, sourceUrl);
        return api.createCsvDataSource({ name, content, sourceUrl, tag });
      }),
  );

  server.registerTool(
    "create_connector",
    {
      title: "Create connector",
      description:
        "Create a Connector (a saved API host), e.g. to author a REST source from a clean workspace. " +
        "This tool accepts NO secret under any key: `auth`/`apiKey`/`token`/`password`/`credential` " +
        "are all REJECTED with a validation error, and no tool returns a stored secret. " +
        "`authType` omitted or `none` creates a ready Connector for an unauthenticated host: use the " +
        "returned `id` as `connectorId` for create_rest_data_source. If that host does require " +
        "authentication, requests fail with 401/403. " +
        "Any other `authType` creates a PENDING Connector and returns `connectorId`, `completionUrl` " +
        "and `expiresAt` (no `id`): give the URL to a human, who types the secret on that page; the " +
        "Connector cannot be used until then. `bearer`: a token. `api_key`: also pass `apiKeyName` " +
        "and `apiKeyPlacement` (header|query). `oauth2_client_credentials` (the API signs in with " +
        "OAuth 2.0 client credentials): also pass `clientCredentials` {tokenUrl, clientId, scope?, " +
        "clientAuth?: basic|body}, with `https` for both tokenUrl and baseUrl; the human types the " +
        "client secret. `oauth2_authorization_code` (a person signs in at a provider): also pass " +
        "`authorizationCode` {authorizationUrl, tokenUrl, clientId, scope?, clientAuth?}, all " +
        "`https`; after the human types the client secret, the Connector's owner still has to sign " +
        "in on the Connectors page, and `list_connectors` shows `needsSignIn` until then. " +
        "`kind` defaults to `rest_api`.",
      inputSchema: createConnectorSchema,
    },
    (input) => createConnectorHandler(api, input),
  );

  server.registerTool(
    "create_rest_data_source",
    {
      title: "Create data source (REST API)",
      description:
        "Create a `rest_api` data source against an existing Connector — call list_connectors first " +
        "to obtain a connectorId, or create_connector if none exist yet. " +
        "This tool accepts NO url or auth/credential field of any kind — " +
        "the Connector's configured auth is resolved and applied server-side, never passed through " +
        "this call, and credentials are never returned by this or any tool. An `auth`/`apiKey`/`token`/" +
        "`password`/`credential` field is REJECTED with a validation error naming connectorId, not " +
        "silently dropped. The backend attempts an " +
        "initial fetch at creation time: on success the response includes the re-inferred " +
        "`inferredSchema`; on failure it returns `inferredSchema: null` and a fetchError message " +
        "instead of an opaque error (a 401/403 fetchError additionally names the /connectors " +
        "out-of-band path, since it means the Connector needs a credential a human must supply), " +
        "so a bad endpoint can be diagnosed and retried. Build a " +
        "pipeline over the returned source id (create_pipeline, with an `outputs[]` entry) to " +
        "produce a panel-bindable Output. `queryParams` (HEL-982) accepts EITHER a JSON object " +
        "(unique keys only) OR an ordered `[{name, value}]` array — use the array form to " +
        "express a repeated key (e.g. `?tag=a&tag=b`) or to control the order query params are " +
        "sent in; the object form cannot express either. `pagination` (HEL-1013) declares how the API pages so a " +
        "pipeline run follows pages up to the row cap: `{style: 'link'}` (RFC 8288 `Link: rel=\"next\"`), " +
        "`{style: 'next_url', nextUrlPath}`, `{style: 'cursor', cursorPath, cursorParam}`, `{style: 'page', " +
        "pageParam?, startPage?, pageSizeParam?, pageSize?}` or `{style: 'offset', limit, offsetParam?, limitParam?}`, " +
        "each with an optional `maxRequests` (1..100, default 20; breaching it fails the fetch loudly). Without it a " +
        "source reads ONE request: when the response looks paged the result carries a non-blocking `pagingNotice`. " +
        "A run that stopped at the row cap after following pages reports `pagesFetched` on its `truncatedReads` entry. " +
        "A run whose paged read stopped after page 1 reports `pagingStops` (run_pipeline), and list_data_sources / get_workspace_context show `pagingWarning` on the source. " +
        REST_RATE_LIMIT_DESCRIPTION +
        " " +
        REST_READ_LIMITS_DESCRIPTION,
      inputSchema: createRestDataSourceSchema,
    },
    ({
      name,
      connectorId,
      endpoint,
      method,
      queryParams,
      headers,
      body,
      bodyContentType,
      rootSelector,
      pagination,
      rateLimit,
      rowCap,
      maxResponseBytes,
    }) =>
      guarded(async () => {
        const result = await api.createRestDataSource({
          name,
          connectorId,
          endpoint,
          method,
          queryParams,
          headers,
          body,
          bodyContentType,
          rootSelector,
          pagination,
          rateLimit,
          rowCap,
          maxResponseBytes,
        });
        return { ...result, fetchError: augmentFetchErrorWithConnectorsHint(result.fetchError) };
      }),
  );

  registerWritePipelineStepTools(server, api);
  registerBigQuerySourceTools(server, api);
  registerGoogleSheetsSourceTool(server, api);
  registerWriteDashboardTools(server, api);

  server.registerTool(
    "update_panel_appearance",
    {
      title: "Update panel appearance",
      description:
        "Update a panel's appearance (background, color, transparency 0–1, and chart appearance). " +
        "True partial merge (HEL-362): any field you omit keeps its currently-stored value — you " +
        "never need to resend the whole object. This applies inside `chart` too, at its own field " +
        'level: {chart: {chartType: "bar"}} changes only chartType and leaves the panel\'s stored ' +
        "seriesColors/legend/tooltip/axisLabels untouched (previously a partial chart object was " +
        "rejected with 400; it is now accepted). To clear a field back to its default, send it as " +
        "`null` explicitly (e.g. {background: null}); {chart: null} clears the whole chart " +
        "sub-object. The one exception: {chart: {chartType: null}} clears just chartType (the panel " +
        "then renders its Output's config.chartType, else line) rather than resetting the rest " +
        "of chart. {chart: {legend: null}} returns the panel to the automatic legend (no legend " +
        "on a single series). A panel's chartType, when set, overrides the Output's config.chartType.",
      inputSchema: {
        panelId: z.string().min(1),
        appearance: z.record(z.string(), z.unknown()),
      },
    },
    ({ panelId, appearance }) => guarded(() => api.updatePanelAppearance(panelId, appearance)),
  );

  // update_panel (HEL-627) is the general edit-in-place sibling of
  // update_panel_appearance above (same resource, same PATCH endpoint) — the
  // missing fifth resource in the HEL-328 edit-in-place parity set (data
  // source/DataType/pipeline/pipeline step), registered here rather than in
  // the `## Edit-in-place (HEL-328)` block below, whose section comment names
  // that ticket's own fixed four-tool set.
  registerWriteEditTools(server, api);
  registerWriteLayoutTools(server, api);
}
