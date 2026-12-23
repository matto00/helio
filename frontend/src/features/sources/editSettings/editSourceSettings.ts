// HEL-1907 D8: the pure core of the edit-settings form. State is initialised from the STORED config; the patch is built from only the
// controls the user touched, each serialised by its own rule. This deliberately does not reuse `useRestSourceForm.buildRestSourceConfig`,
// which rebuilds the whole config from the form (trims, keeps only detected parameters, collapses duplicate headers): sent as an edit it
// would rewrite values the user never touched.

import {
  buildRestPagination,
  EMPTY_REST_PAGINATION_STATE,
  parseRestPagination,
  validateRestPagination,
  type RestPaginationFormState,
} from "../pagination/restPagination";
import { parseSpreadsheetId } from "../googleSheets/parseSpreadsheetId";
import type { KeyValueEntry } from "../hooks/useRestSourceForm";
import type { RestSource, SqlSource, SqlTlsMode } from "../types/dataSource";
import type {
  RestConfigRead,
  RestRateLimitBody,
  SourceConfigPatch,
} from "../types/sourceConfigEdit";

export interface RateLimitState {
  maxRetries: string;
  maxWaitSeconds: string;
  /** "" (default), "true" or "false". */
  retryOn503: string;
  minIntervalMs: string;
}

export interface EditFormState {
  endpoint: string;
  method: string;
  queryParams: KeyValueEntry[];
  headers: KeyValueEntry[];
  body: string;
  bodyContentType: string;
  rootSelector: string;
  parameters: Record<string, string>;
  pagination: RestPaginationFormState;
  rateLimit: RateLimitState;
  rowCap: string;
  maxResponseBytes: string;
  query: string;
  /** HEL-1864: SQL only; absent on a stored config means `verify`. */
  tlsMode: SqlTlsMode;
}

/** One control = one key of the patch. A control is "touched" once the user changed it, whatever value it ends on. */
export type EditKey = keyof EditFormState;

const REST_KEYS: EditKey[] = [
  "endpoint",
  "method",
  "queryParams",
  "headers",
  "body",
  "bodyContentType",
  "rootSelector",
  "parameters",
  "pagination",
  "rateLimit",
  "rowCap",
  "maxResponseBytes",
];
const SQL_KEYS: EditKey[] = ["query", "rowCap", "tlsMode"];

/** Keys whose change makes the server re-read the source and re-detect its column types (backend `SourceConfigEditService`). */
const SHAPING_KEYS: readonly string[] = [
  "endpoint",
  "method",
  "queryParams",
  "headers",
  "body",
  "bodyContentType",
  "rootSelector",
  "parameters",
  "query",
];

export const EMPTY_RATE_LIMIT: RateLimitState = {
  maxRetries: "",
  maxWaitSeconds: "",
  retryOn503: "",
  minIntervalMs: "",
};

const RATE_LIMIT_FIELDS: Array<{
  key: keyof RestRateLimitBody;
  state: keyof RateLimitState;
  label: string;
}> = [
  { key: "maxRetries", state: "maxRetries", label: "Max retries" },
  { key: "maxWaitSeconds", state: "maxWaitSeconds", label: "Max wait seconds" },
  { key: "minIntervalMs", state: "minIntervalMs", label: "Min interval (ms)" },
];

const WHOLE_NUMBER = /^[+-]?\d+$/;

function entriesOf(stored: Record<string, string> | undefined): KeyValueEntry[] {
  return Object.entries(stored ?? {}).map(([key, value]) => ({ key, value }));
}

function pairsOf(stored: RestConfigRead["queryParams"]): KeyValueEntry[] {
  if (Array.isArray(stored)) return stored.map((p) => ({ key: p.name, value: p.value }));
  return entriesOf(stored);
}

const text = (n: number | undefined): string => (n === undefined ? "" : String(n));

export function initEditState(source: RestSource | SqlSource): EditFormState {
  const base: EditFormState = {
    endpoint: "",
    method: "GET",
    queryParams: [],
    headers: [],
    body: "",
    bodyContentType: "",
    rootSelector: "",
    parameters: {},
    pagination: EMPTY_REST_PAGINATION_STATE,
    rateLimit: EMPTY_RATE_LIMIT,
    rowCap: "",
    maxResponseBytes: "",
    query: "",
    tlsMode: "verify",
  };
  if (source.type === "sql") {
    const c = source.config as SqlSourceConfigRead;
    return {
      ...base,
      query: c.query,
      rowCap: text(c.rowCap),
      tlsMode: c.tlsMode === "insecure" ? "insecure" : "verify",
    };
  }
  const c = source.config as unknown as RestConfigRead;
  return {
    ...base,
    endpoint: c.endpoint ?? "",
    method: c.method ?? "GET",
    queryParams: pairsOf(c.queryParams),
    headers: entriesOf(c.headers),
    body: c.body ?? "",
    bodyContentType: c.bodyContentType ?? "",
    rootSelector: c.rootSelector ?? "",
    parameters: { ...(c.parameters ?? {}) },
    pagination: parseRestPagination(c.pagination),
    rateLimit: {
      maxRetries: text(c.rateLimit?.maxRetries),
      maxWaitSeconds: text(c.rateLimit?.maxWaitSeconds),
      retryOn503: c.rateLimit?.retryOn503 === undefined ? "" : String(c.rateLimit.retryOn503),
      minIntervalMs: text(c.rateLimit?.minIntervalMs),
    },
    rowCap: text(c.rowCap),
    maxResponseBytes: text(c.maxResponseBytes),
  };
}

interface SqlSourceConfigRead {
  query: string;
  rowCap?: number;
  tlsMode?: SqlTlsMode;
}

export const SPREADSHEET_ERROR = "Enter a spreadsheet ID or a Google Sheets URL";

const orNull = (s: string): string | null => (s.trim() === "" ? null : s.trim());

function integerOrNull(
  raw: string,
  label: string,
  key: string,
  errors: Record<string, string>,
): number | null | undefined {
  const t = raw.trim();
  if (t === "") return null;
  if (!WHOLE_NUMBER.test(t)) {
    errors[key] = `${label} must be a whole number.`;
    return undefined;
  }
  return Number(t);
}

function rateLimitOrNull(
  s: RateLimitState,
  errors: Record<string, string>,
): RestRateLimitBody | null | undefined {
  const out: RestRateLimitBody = {};
  let failed = false;
  for (const f of RATE_LIMIT_FIELDS) {
    const n = integerOrNull(s[f.state], f.label, `rateLimit.${f.state}`, errors);
    if (n === undefined) failed = true;
    else if (n !== null) (out as Record<string, number>)[f.key] = n;
  }
  if (s.retryOn503 !== "") out.retryOn503 = s.retryOn503 === "true";
  if (failed) return undefined;
  return Object.keys(out).length === 0 ? null : out;
}

function keyValueRecordOrNull(entries: KeyValueEntry[]): Record<string, string> | null {
  const kept = entries.filter((e) => e.key.trim() !== "");
  if (kept.length === 0) return null;
  return Object.fromEntries(kept.map((e) => [e.key.trim(), e.value]));
}

function pairsOrNull(entries: KeyValueEntry[]): Array<{ name: string; value: string }> | null {
  const kept = entries
    .filter((e) => e.key.trim() !== "")
    .map((e) => ({ name: e.key.trim(), value: e.value }));
  return kept.length === 0 ? null : kept;
}

/** The patch for the controls in `touched` (only keys that exist for this source's type), plus per-control errors. A key whose control
 *  is invalid is left out of the patch and named in `errors` (pagination fields as `pagination.<field>`). */
export function buildConfigPatch(
  source: RestSource | SqlSource,
  state: EditFormState,
  touched: ReadonlySet<EditKey>,
  sheets = false,
): { patch: SourceConfigPatch; errors: Record<string, string> } {
  const patch: SourceConfigPatch = {};
  const errors: Record<string, string> = {};
  const allowed = source.type === "sql" ? SQL_KEYS : REST_KEYS;
  for (const key of allowed.filter((k) => touched.has(k))) {
    switch (key) {
      case "endpoint":
        patch.endpoint = state.endpoint.trim();
        break;
      case "method":
        patch.method = state.method;
        break;
      case "queryParams":
        patch.queryParams = pairsOrNull(state.queryParams);
        break;
      case "headers":
        patch.headers = keyValueRecordOrNull(state.headers);
        break;
      case "body":
      case "bodyContentType":
      case "rootSelector":
        patch[key] = orNull(state[key]);
        break;
      case "parameters":
        if (sheets) {
          // HEL-2227: the WHOLE stored map goes back with the spreadsheet id parsed out of whatever was typed (an id or a URL).
          const id = parseSpreadsheetId(state.parameters.spreadsheetId ?? "");
          if (id === null) errors.spreadsheetId = SPREADSHEET_ERROR;
          else patch.parameters = { ...state.parameters, spreadsheetId: id };
        } else {
          patch.parameters = Object.keys(state.parameters).length === 0 ? null : state.parameters;
        }
        break;
      case "pagination": {
        const fieldErrors = validateRestPagination(state.pagination);
        for (const [name, message] of Object.entries(fieldErrors))
          errors[`pagination.${name}`] = message;
        if (Object.keys(fieldErrors).length === 0)
          patch.pagination = buildRestPagination(state.pagination) ?? null;
        break;
      }
      case "rateLimit": {
        const rate = rateLimitOrNull(state.rateLimit, errors);
        if (rate !== undefined) patch.rateLimit = rate;
        break;
      }
      case "rowCap": {
        const n = integerOrNull(state.rowCap, "Row cap", "rowCap", errors);
        if (n !== undefined) patch.rowCap = n;
        break;
      }
      case "maxResponseBytes": {
        const n = integerOrNull(
          state.maxResponseBytes,
          "Max response bytes",
          "maxResponseBytes",
          errors,
        );
        if (n !== undefined) patch.maxResponseBytes = n;
        break;
      }
      case "query":
        if (state.query.trim() === "") errors.query = "Query is required.";
        else patch.query = state.query.trim();
        break;
      case "tlsMode":
        patch.tlsMode = state.tlsMode;
        break;
    }
  }
  return { patch, errors };
}

/** True when saving `patch` makes the server re-read the source and re-detect its column types. */
export function isShapingPatch(patch: SourceConfigPatch): boolean {
  return Object.keys(patch).some((k) => SHAPING_KEYS.includes(k));
}
