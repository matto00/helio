/**
 * Typed wrappers over the Helio REST endpoints the read tools + context
 * serializer need. One function per capability; each is a thin call to an
 * existing endpoint (no business logic — see helio-mcp/README.md "Design").
 *
 * A few capabilities the Phase-2 brief named as single endpoints do not exist
 * as such on `main`; those are COMPOSED here from the endpoints that do exist,
 * and the composition is documented at each call site:
 *   - `getDashboard`      — no `GET /api/dashboards/:id`; compose the list
 *                           record with the `/:id/export` snapshot (which
 *                           carries the panels) or, for a `viewer` grantee (the
 *                           export refuses viewers), the `/:id/panels` list
 *                           (HEL-1785).
 *   - `getPipeline`       — `GET /api/pipelines/:id` returns a summary with no
 *                           steps; compose it with `/:id/steps`.
 *   - `listSourceObjects` — no `GET /api/data-sources/:id/sources`; surface the
 *                           real per-source inspection endpoint (`/preview`),
 *                           selecting CSV vs REST/SQL preview by source type
 *                           exactly as the frontend's usePanelData does.
 */

import type {
  AuthorizationCodeInput,
  ClientCredentialsInput,
  ConnectorMetadataResponse,
  ConnectorSummary,
  CreateConnectorResult,
  CreatePendingConnectorResult,
  CreateSourceResult,
  QueryParamsInput,
  RestPaginationInput,
  RestRateLimitInput,
} from "./types.js";
import type { RawCreateSourceResponse } from "./helioApi/types.js";
import { HelioApiGoogleSheets } from "./helioApi/googleSheets.js";

export type {
  StaticColumn,
  TruncatedRead,
  RunOutcome,
  DashboardWithPanels,
  ImageUploadOutcome,
  PipelineWithSteps,
  SourceObjects,
} from "./helioApi/types.js";

/** HEL-1945: `HelioApi` is the end of the class chain defined in `helioApi/*.ts` (base -> dashboards -> panels ->
 *  sources -> pipelines -> pipelineRuns -> outputs -> proposals -> googleSheets); this class keeps the connector methods and the
 *  REST-source creation and re-exports the public result types. */
export class HelioApi extends HelioApiGoogleSheets {
  /** List every registered connector kind with its capability metadata (HEL-484) — what an agent
   *  can connect to and what each kind needs (`requiredFields`), before calling a `create_*`
   *  tool. No credential/secret values are ever included, only field descriptors. */
  listConnectors(): Promise<ConnectorMetadataResponse[]> {
    return this.http.get<ConnectorMetadataResponse[]>("/api/connector-types");
  }

  /** HEL-828 design.md Decision 6: List the caller's real Connector INSTANCES
   *  (`GET /api/connectors`) — distinct from `listConnectors()` above, which lists connector
   *  KIND metadata. Maps the backend's `{items: ConnectorMeta[]}` wire shape into the slim,
   *  explicitly allow-listed `ConnectorSummary` — never the full `ConnectorMeta` shape (which
   *  carries `config`, structurally capable of holding a credential-shaped
   *  `defaultHeaders.Authorization` value even though it never carries the raw credential
   *  itself). Named/mapped by field, never by spreading `ConnectorMeta` and omitting keys. */
  listConnectorInstances(): Promise<ConnectorSummary[]> {
    return this.http
      .get<{
        items: Array<{
          id: string;
          name: string;
          kind: string;
          baseUrl: string;
          pending: boolean;
          signIn?: { state: string };
        }>;
      }>("/api/connectors")
      .then((res) =>
        res.items.map((c) => ({
          id: c.id,
          name: c.name,
          kind: c.kind,
          host: c.baseUrl,
          pending: c.pending,
          needsSignIn: c.signIn?.state === "needs_sign_in",
        })),
      );
  }

  /** HEL-886 design.md Decision 1: Create a credential-less Connector (`authType: "none"`
   *  ONLY -- `create_connector`'s handler refuses any other `authType` before this method is
   *  ever called, see `write.ts`). `credential: ""` is a hardcoded LITERAL here -- never a
   *  parameter, never defaulted from `input`, and no code path can populate it -- so "no
   *  secret passes through a model context" is a structural property of this call site, not a
   *  validation rule that could be bypassed upstream. Maps the backend's Connector response by
   *  field into `CreateConnectorResult` (id/name/kind/host only), never by spreading --
   *  the backend's full row carries `config`/`ownerId`/timestamps this surface never exposes. */
  createConnector(input: {
    name: string;
    kind: string;
    baseUrl: string;
  }): Promise<CreateConnectorResult> {
    return this.http
      .post<{ id: string; name: string; kind: string; baseUrl: string }>("/api/connectors", {
        name: input.name,
        kind: input.kind,
        baseUrl: input.baseUrl,
        config: { authType: "none" },
        credential: "",
      })
      .then((c) => ({ id: c.id, name: c.name, kind: c.kind, host: c.baseUrl }));
  }

  /** HEL-955 design.md D9/task 5.1: creates (or re-mints onto, per D9) a pending Connector for
   *  a CREDENTIALED host -- distinct from `createConnector` above, which only ever creates
   *  `authType: "none"` Connectors. Never carries a credential value; the completion secret
   *  returned here is the token itself, handed to a human out-of-band -- this call never
   *  decrypts or stores a credential. `completionUrl` is a relative path (`/connectors/
   *  complete#token=...`; HEL-1925: a fragment is never sent in a request) -- the caller has no
   *  reliable notion of the frontend's own origin, so
   *  the tool's result text (see `connectorHandlers.ts`) tells the human to open it at their
   *  Helio app URL rather than presenting it as a directly-clickable absolute link. */
  createPendingConnector(input: {
    name: string;
    kind: string;
    baseUrl: string;
    authType: string;
    apiKeyName?: string;
    apiKeyPlacement?: string;
    clientCredentials?: ClientCredentialsInput;
    authorizationCode?: AuthorizationCodeInput;
  }): Promise<CreatePendingConnectorResult> {
    return this.http
      .post<{ connectorId: string; token: string; expiresAt: string }>("/api/connectors/pending", {
        name: input.name,
        kind: input.kind,
        baseUrl: input.baseUrl,
        authType: input.authType,
        apiKeyName: input.apiKeyName,
        apiKeyPlacement: input.apiKeyPlacement,
        clientCredentials: input.clientCredentials,
        authorizationCode: input.authorizationCode,
      })
      .then((r) => ({
        connectorId: r.connectorId,
        completionUrl: `/connectors/complete#token=${encodeURIComponent(r.token)}`,
        expiresAt: r.expiresAt,
      }));
  }

  /** Create a `rest_api` data source against an existing Connector (HEL-828 design.md
   *  Decision 4/6 -- no `url`/`auth` field exists on this input at all, so an agent cannot
   *  supply a credential inline even if instructed to; the Connector's configured auth is
   *  resolved server-side, never passed through this call). The backend attempts an initial
   *  fetch at creation time; on success it returns the re-inferred `inferredSchema` (the ONLY
   *  wire-accurate signal of success/failure -- `dataType` doesn't exist on this response and
   *  never has, since HEL-904), on failure it returns `inferredSchema: null` + `fetchError`
   *  (not an opaque failure) so the agent can diagnose and retry. */
  async createRestDataSource(input: {
    name: string;
    connectorId: string;
    endpoint?: string;
    method?: string;
    queryParams?: QueryParamsInput;
    headers?: Record<string, string>;
    body?: string;
    bodyContentType?: string;
    rootSelector?: string;
    pagination?: RestPaginationInput;
    rateLimit?: RestRateLimitInput;
    rowCap?: number;
    maxResponseBytes?: number;
  }): Promise<CreateSourceResult> {
    const raw = await this.http.post<RawCreateSourceResponse>("/api/sources", {
      name: input.name,
      type: "rest_api",
      config: {
        connectorId: input.connectorId,
        endpoint: input.endpoint,
        method: input.method,
        queryParams: input.queryParams,
        headers: input.headers,
        body: input.body,
        bodyContentType: input.bodyContentType,
        rootSelector: input.rootSelector,
        pagination: input.pagination,
        rateLimit: input.rateLimit,
        rowCap: input.rowCap,
        maxResponseBytes: input.maxResponseBytes,
      },
    });
    return {
      source: raw.source,
      inferredSchema: raw.inferredSchema ?? null,
      rowCapNotice: raw.rowCapNotice ?? null,
      pagingNotice: raw.inferredSchema?.pagingNotice ?? null,
      fetchError: raw.fetchError ?? null,
    };
  }
}
