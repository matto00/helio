// HEL-827: lifts all REST source form field state out of AddSourceModal.tsx
// (design.md Decision 5) and owns the single shared REST-config composer
// (design.md Decision 1a) used by all three call sites that build a REST
// config: RestApiForm's TestConnectionAffordance, AddSourceModal.handlePreview,
// and AddSourceModal.handleSubmit/handleCreate.

import { useMemo, useState } from "react";

import type { Connector } from "../../connectors/types/connector";
import {
  buildRestPagination,
  EMPTY_REST_PAGINATION_STATE,
  validateRestPagination,
  type RestPaginationFormState,
  type RestPaginationStyle,
} from "../pagination/restPagination";
import type { RestApiConfigBody } from "../services/dataSourceService";

export interface KeyValueEntry {
  key: string;
  value: string;
}

const HTTP_METHOD_OPTIONS = ["GET", "POST", "PUT", "PATCH"];
const BODIED_METHODS = new Set(["POST", "PUT", "PATCH"]);
const PLACEHOLDER_PATTERN = /\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g;

/** Extracts every distinct `{{name}}` placeholder appearing across the given
 *  strings, in first-seen order. */
export function detectTemplateParameterNames(sources: string[]): string[] {
  const seen = new Set<string>();
  const names: string[] = [];
  for (const source of sources) {
    if (!source) continue;
    PLACEHOLDER_PATTERN.lastIndex = 0;
    let match: RegExpExecArray | null;
    while ((match = PLACEHOLDER_PATTERN.exec(source)) !== null) {
      const name = match[1];
      if (!seen.has(name)) {
        seen.add(name);
        names.push(name);
      }
    }
  }
  return names;
}

function toRecord(entries: KeyValueEntry[]): Record<string, string> | undefined {
  const trimmed = entries.filter((e) => e.key.trim() !== "");
  if (trimmed.length === 0) return undefined;
  const record: Record<string, string> = {};
  // Last-write-wins on duplicate keys — used for HEADERS only (repeated request headers
  // are out of scope for HEL-844); query params use `toOrderedPairs` below instead, which
  // does not collapse a duplicate key.
  for (const entry of trimmed) {
    record[entry.key.trim()] = entry.value;
  }
  return record;
}

/** HEL-844: the query-param counterpart of `toRecord` that does NOT collapse a duplicate
 *  key — emits every non-empty-key row, in order, as `{name, value}` pairs matching the
 *  backend's `QueryParams` wire encoding. `KeyValueListField` already models duplicates in
 *  its `KeyValueEntry[]` state; this stops collapsing them one function call away, at the
 *  wire boundary, rather than changing any UI state (design.md D6). */
function toOrderedPairs(
  entries: KeyValueEntry[],
): Array<{ name: string; value: string }> | undefined {
  const trimmed = entries
    .filter((e) => e.key.trim() !== "")
    .map((e) => ({ name: e.key.trim(), value: e.value }));
  return trimmed.length === 0 ? undefined : trimmed;
}

export { HTTP_METHOD_OPTIONS, BODIED_METHODS };

export function useRestSourceForm() {
  const [connector, setConnector] = useState<Connector | null>(null);
  const [endpoint, setEndpoint] = useState("");
  const [method, setMethod] = useState("GET");
  const [queryParams, setQueryParams] = useState<KeyValueEntry[]>([]);
  const [headers, setHeaders] = useState<KeyValueEntry[]>([]);
  const [rootSelector, setRootSelector] = useState("");
  const [body, setBody] = useState("");
  const [bodyContentType, setBodyContentType] = useState("");
  const [parameterValues, setParameterValues] = useState<Record<string, string>>({});
  const [paginationState, setPaginationState] = useState<RestPaginationFormState>(
    EMPTY_REST_PAGINATION_STATE,
  );
  const [paginationErrors, setPaginationErrors] = useState<Record<string, string>>({});
  // Each failed validation asks the section to focus its first invalid field; `nonce` makes a repeat
  // failure on the same field fire again.
  const [paginationFocus, setPaginationFocus] = useState<{ field: string; nonce: number } | null>(
    null,
  );

  const supportsBody = BODIED_METHODS.has(method);

  const templateParameterNames = useMemo(
    () =>
      detectTemplateParameterNames([
        endpoint,
        ...queryParams.map((q) => q.value),
        ...headers.map((h) => h.value),
        body,
      ]),
    [endpoint, queryParams, headers, body],
  );

  function setParameterValue(name: string, value: string) {
    setParameterValues((prev) => ({ ...prev, [name]: value }));
  }

  /** HEL-1899: choosing "" (None) clears the style, every typed value and every error, so choosing a
   *  style again starts empty. Switching between two real styles keeps the typed values: the builder
   *  and validator only read the current style's fields, so nothing leaks. */
  function setPaginationStyle(style: "" | RestPaginationStyle) {
    setPaginationErrors({});
    setPaginationState((prev) => (style === "" ? EMPTY_REST_PAGINATION_STATE : { ...prev, style }));
  }

  function setPaginationValue(name: string, value: string) {
    setPaginationState((prev) => ({ ...prev, values: { ...prev.values, [name]: value } }));
    setPaginationErrors((prev) => {
      if (!(name in prev)) return prev;
      const rest = { ...prev };
      delete rest[name];
      return rest;
    });
  }

  /** Computes the field errors into state for the form to render; false when any field is invalid. */
  function validatePagination(): boolean {
    const errors = validateRestPagination(paginationState);
    setPaginationErrors(errors);
    const first = Object.keys(errors)[0];
    if (first) setPaginationFocus((prev) => ({ field: first, nonce: (prev?.nonce ?? 0) + 1 }));
    return first === undefined;
  }

  function reset() {
    setConnector(null);
    setEndpoint("");
    setMethod("GET");
    setQueryParams([]);
    setHeaders([]);
    setRootSelector("");
    setBody("");
    setBodyContentType("");
    setParameterValues({});
    setPaginationState(EMPTY_REST_PAGINATION_STATE);
    setPaginationErrors({});
  }

  /** design.md Decision 1a — the single shared REST-config composer. Used by
   *  RestApiForm's TestConnectionAffordance, AddSourceModal.handlePreview,
   *  and AddSourceModal.handleSubmit/handleCreate, so every save path emits
   *  the same, current shape. Never emits a bare `url` — a Connector is
   *  required before this is called (Requirement: "UI stops emitting the
   *  bare-URL create path"). */
  function buildRestSourceConfig(): RestApiConfigBody {
    const resolvedParameters =
      templateParameterNames.length > 0
        ? templateParameterNames.reduce<Record<string, string>>((acc, name) => {
            acc[name] = parameterValues[name] ?? "";
            return acc;
          }, {})
        : undefined;

    const pagination = buildRestPagination(paginationState);

    return {
      ...(connector ? { connectorId: connector.id } : {}),
      endpoint: endpoint.trim(),
      method,
      ...(toOrderedPairs(queryParams) ? { queryParams: toOrderedPairs(queryParams) } : {}),
      ...(toRecord(headers) ? { headers: toRecord(headers) } : {}),
      ...(rootSelector.trim() ? { rootSelector: rootSelector.trim() } : {}),
      ...(supportsBody && body.trim() ? { body: body.trim() } : {}),
      ...(supportsBody && body.trim() && bodyContentType.trim()
        ? { bodyContentType: bodyContentType.trim() }
        : {}),
      ...(pagination ? { pagination } : {}),
      ...(resolvedParameters ? { parameters: resolvedParameters } : {}),
    };
  }

  return {
    connector,
    setConnector,
    endpoint,
    setEndpoint,
    method,
    setMethod,
    queryParams,
    setQueryParams,
    headers,
    setHeaders,
    rootSelector,
    setRootSelector,
    body,
    setBody,
    bodyContentType,
    setBodyContentType,
    parameterValues,
    setParameterValue,
    templateParameterNames,
    supportsBody,
    paginationState,
    paginationErrors,
    paginationFocus,
    setPaginationStyle,
    setPaginationValue,
    validatePagination,
    reset,
    buildRestSourceConfig,
  };
}

export type UseRestSourceFormReturn = ReturnType<typeof useRestSourceForm>;
