/**
 * TypeScript mirrors of the Helio backend response shapes this server reads.
 *
 * These track the Scala `*Response` case classes under
 * `backend/.../api/protocols/`. Only the envelopes we assert on are typed
 * strongly; free-form payloads whose shape is determined by a `type`
 * discriminator (panel `config`, DataType rows, pipeline-step `config`) are
 * left as `unknown` / `Record<string, unknown>` and passed through verbatim —
 * the server is a thin wrapper and does not reinterpret them.
 *
 * HEL-1945: the interfaces now live in `apiTypes/*.ts` (grouped by wire area) and are re-exported here, so
 * every importer keeps `./types.js`. The connector shapes stay in this file.
 */

export * from "./apiTypes/agentContext.js";
export * from "./apiTypes/dashboards.js";
export * from "./apiTypes/outputs.js";
export * from "./apiTypes/panels.js";
export * from "./apiTypes/pipelineAnalyze.js";
export * from "./apiTypes/pipelines.js";
export * from "./apiTypes/proposals.js";
export * from "./apiTypes/sources.js";

/** `GET /api/connector-types` (HEL-484) — one required config field descriptor.
 *  Name/label/secret-flag only, never a value. Mirrors the backend's
 *  `ConnectorFieldDescriptorResponse` (`ConnectorProtocol.scala`). */
export interface ConnectorFieldDescriptorResponse {
  name: string;
  label: string;
  secret: boolean;
}

/** `GET /api/connector-types` — one connector kind's capability metadata. Mirrors
 *  the backend's `ConnectorMetadataResponse`. All fields are required on the
 *  wire (no `Option`), so no missing-key normalization is needed here. */
export interface ConnectorMetadataResponse {
  kind: string;
  displayName: string;
  supportsIncremental: boolean;
  authKind: string;
  /** The base layer the kind reads through (HEL-2181): `http`, `sql`, `file` or `manual`. */
  transport: "http" | "sql" | "file" | "manual";
  /** Each read of a source of this kind is billed to its owner (HEL-2288). */
  billedPerRead: boolean;
  requiredFields: ConnectorFieldDescriptorResponse[];
}

/** HEL-828 design.md Decision 6: `GET /api/connectors` (real Connector INSTANCES, distinct
 *  from `ConnectorMetadataResponse`'s connector-KIND metadata above) — a dedicated,
 *  explicitly allow-listed projection mirroring the backend's `ConnectorSummary`
 *  (`ConnectorEntityProtocol.scala`). Exactly `id`/`name`/`kind`/`host` — no `config`/
 *  `defaultHeaders`/`authType` field on this type at all, so there is nothing for a
 *  serialization bug to leak even if the backend response shape ever changed. Never the
 *  credential in any form. */
export interface ConnectorSummary {
  id: string;
  name: string;
  kind: string;
  host: string;
  // HEL-955 design.md D4a/D6: an agent must not mistake a pending Connector (no credential
  // bound yet) for a usable one. No field describing the auth shape a human is
  // mid-configuring, and never the completion token.
  pending: boolean;
  /** HEL-2275: true only while the Connector's owner has to sign in at a provider before it can be read. */
  needsSignIn: boolean;
}

/** HEL-955 task 5.1: `POST /api/connectors/pending`'s response -- a credentialed-host
 *  `create_connector` call mints a pending Connector and returns its completion URL/token in
 *  one call. The token is returned HERE ONLY, never re-readable afterwards (design.md D9). */
export interface CreatePendingConnectorResult {
  connectorId: string;
  completionUrl: string;
  expiresAt: string;
}

/** HEL-595: the sign-in settings `create_connector` may pass for an `oauth2_client_credentials` Connector. No secret field. */
export interface ClientCredentialsInput {
  tokenUrl: string;
  clientId: string;
  scope?: string;
  clientAuth?: "basic" | "body";
}

/** HEL-2275: the public settings of an `oauth2_authorization_code` Connector. No secret is among them. */
export interface AuthorizationCodeInput extends ClientCredentialsInput {
  authorizationUrl: string;
}

/** HEL-886 design.md Decision 1: `POST /api/connectors`' response, mapped into the same
 *  allow-listed shape as `ConnectorSummary` -- id/name/kind/host ONLY, never `config` or a
 *  credential field in any form. Distinct type (not a reuse of `ConnectorSummary`) so a
 *  future divergence between "list" and "create" projections doesn't have to fight a shared
 *  name. */
export interface CreateConnectorResult {
  id: string;
  name: string;
  kind: string;
  host: string;
}
