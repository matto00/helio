/**
 * HEL-1864 — the warning an agent sees wherever a SQL source's TLS verification is off. One constant, pinned by a test against
 * `shared-test-fixtures/sql-tls/warning.json`, which the web client's constant is pinned against too, so the two cannot drift.
 *
 * Scope (the same rule `pagingWarning` follows): the create/update/inline-root results and the FULL `list_data_sources` item carry it; the
 * lean listing stays `{id, name, type, tag}` and `get_workspace_context` is unchanged, both summaries that point the agent to the full listing.
 */

export const TLS_WARNING =
  "TLS verification is off: this database's password and data can be read or changed in transit.";

/** True for a source-shaped value (`{type: "sql", config: {tlsMode: "insecure"}}`), false for anything else. */
function insecureSqlSource(value: unknown): boolean {
  if (typeof value !== "object" || value === null) return false;
  const source = value as { type?: unknown; config?: unknown };
  if (source.type !== "sql") return false;
  const config = source.config as { tlsMode?: unknown } | null | undefined;
  return config?.tlsMode === "insecure";
}

/** `{tlsWarning}` for an insecure SQL source, else `{}`: spread it into a result. */
export function tlsWarningOf(source: unknown): { tlsWarning?: string } {
  return insecureSqlSource(source) ? { tlsWarning: TLS_WARNING } : {};
}

/** A tool result that is either a source or the create envelope `{source, ...}`: adds `tlsWarning` when that source is insecure SQL. */
export function withTlsWarning<T extends object>(result: T): T & { tlsWarning?: string } {
  const source = "source" in result ? (result as { source: unknown }).source : result;
  return { ...result, ...tlsWarningOf(source) };
}
