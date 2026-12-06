/**
 * Direct-HTTP side of the verify harness: the exact-id fixture ledger and its teardown.
 * Deliberately NOT routed through the MCP server under test, so teardown does not depend on it
 * still being alive. It never mints or revokes a PAT (HEL-1858: creating or revoking one takes a
 * session, which this harness does not hold).
 */

export interface Ledger {
  pipelineIds: string[];
  sourceIds: string[];
}

export function newLedger(): Ledger {
  return { pipelineIds: [], sourceIds: [] };
}

async function http(
  baseUrl: string,
  bearer: string,
  method: string,
  path: string,
  body?: unknown,
): Promise<{ status: number; json: unknown }> {
  const res = await fetch(`${baseUrl}${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${bearer}`,
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  return { status: res.status, json: text ? safeParse(text) : null };
}

function safeParse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

async function deleteAndConfirm(
  baseUrl: string,
  pat: string,
  kind: string,
  id: string,
  deletePath: string,
  getPath: string,
  log: (line: string) => void,
): Promise<string | null> {
  const del = await http(baseUrl, pat, "DELETE", deletePath);
  if (del.status >= 300 && del.status !== 404) {
    return `${kind} ${id}: DELETE returned HTTP ${del.status}`;
  }
  const after = await http(baseUrl, pat, "GET", getPath);
  if (after.status !== 404)
    return `${kind} ${id}: GET after delete returned HTTP ${after.status}, expected 404`;
  log(`  deleted ${kind} ${id} (confirmed 404)`);
  return null;
}

/** Pipelines first (a source with a rooting pipeline cannot be deleted), then sources. */
export async function teardown(
  baseUrl: string,
  bootstrapPat: string,
  ledger: Ledger,
  log: (line: string) => void,
): Promise<string[]> {
  const failures: string[] = [];
  const record = (f: string | null): void => {
    if (f) failures.push(f);
  };
  for (const id of ledger.pipelineIds) {
    record(
      await deleteAndConfirm(
        baseUrl,
        bootstrapPat,
        "pipeline",
        id,
        `/api/pipelines/${id}`,
        `/api/pipelines/${id}`,
        log,
      ),
    );
  }
  // No GET /api/data-sources/:id exists (405); the declared-schema read 404s once the source is gone.
  for (const id of ledger.sourceIds) {
    record(
      await deleteAndConfirm(
        baseUrl,
        bootstrapPat,
        "data source",
        id,
        `/api/data-sources/${id}`,
        `/api/data-sources/${id}/schema`,
        log,
      ),
    );
  }
  return failures;
}
