// The configs of a REST and a SQL source. Split from `dataSource.ts` (HEL-564, which had no room left for another kind);
// `dataSource.ts` re-exports every name here, so no import site changes.

export type RestApiMethod = "GET" | "POST" | "PUT" | "DELETE" | "PATCH";

export interface RestApiAuth {
  type: "none" | "bearer" | "api_key";
  token?: string;
  name?: string;
  value?: string;
  in?: "header" | "query";
}

/**
 * Exactly one of `url` (bare-URL branch) or `connectorId` (saved-Connector
 * branch) is present — the backend's own `RestApiConfigPayload` invariant
 * (HEL-824 Decision 1, enforced in `SourceService.createRest`).
 *
 * `url` was previously typed as a required `string`, which was wrong for
 * every connector-backed source: those serialize as
 * `{ connectorId, endpoint, method }` with no `url` at all, so the field
 * arrived `undefined` while TypeScript insisted it was a `string`. Nothing
 * dereferenced it unguarded, so the mistake stayed latent — the `/sources`
 * overview's Location column was the first consumer to read it and get blank
 * cells for real, connector-backed sources.
 */
export interface RestApiSourceConfig {
  url?: string;
  /** Saved-Connector branch; mutually exclusive with `url`. */
  connectorId?: string;
  /** Request path, read INSTEAD of `url` on the `connectorId` branch. */
  endpoint?: string;
  method?: RestApiMethod;
  auth?: RestApiAuth;
  headers?: Record<string, string>;
}

/** HEL-1864: `verify` (the default when absent) requires verified TLS; `insecure` is the owner-only opt-out. */
export type SqlTlsMode = "verify" | "insecure";

export interface SqlSourceConfig {
  dialect: "postgresql" | "mysql";
  host: string;
  port: number;
  database: string;
  user: string;
  password: string;
  query: string;
  tlsMode?: SqlTlsMode;
  /** HEL-2279: absent means each run reads the whole query; `cursorColumn` goes with `incremental` only. */
  syncMode?: "incremental" | "replace";
  cursorColumn?: string;
}
