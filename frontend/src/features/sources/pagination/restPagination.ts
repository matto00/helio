// HEL-1899 D1: the one client module that owns REST paging rules for the add-source form. It mirrors
// `RestPagination.parse` (backend) and `$defs.RestPagination` (schemas/sources/data-source.schema.json);
// `restPagination.guard.test.ts` pins the bounds to both, and `restPagination.seam.test.ts` pins the
// composer/validator to the shared fixture the Scala parser also reads.

export type RestPaginationStyle = "link" | "next_url" | "cursor" | "page" | "offset";

export type RestPaginationBody =
  | { style: "link"; maxRequests?: number }
  | { style: "next_url"; nextUrlPath: string; maxRequests?: number }
  | { style: "cursor"; cursorPath: string; cursorParam: string; maxRequests?: number }
  | {
      style: "page";
      pageParam?: string;
      startPage?: number;
      pageSizeParam?: string;
      pageSize?: number;
      maxRequests?: number;
    }
  | {
      style: "offset";
      limit: number;
      offsetParam?: string;
      limitParam?: string;
      maxRequests?: number;
    };

export interface RestPaginationFormState {
  style: "" | RestPaginationStyle;
  /** Raw field text keyed by wire field name. May hold values typed under a previous style. */
  values: Record<string, string>;
}

export const EMPTY_REST_PAGINATION_STATE: RestPaginationFormState = { style: "", values: {} };

export const REST_PAGINATION_LIMITS = {
  maxRequests: { min: 1, max: 100, default: 20 },
  startPage: { min: 0, max: 1000000 },
  pageSize: { min: 1, max: 10000 },
  limit: { min: 1, max: 10000 },
} as const;

export interface RestPaginationFieldSpec {
  name: string;
  label: string;
  kind: "string" | "integer";
  required: boolean;
  min?: number;
  max?: number;
  placeholder?: string;
  hint?: string;
}

export const MAX_REQUESTS_FIELD: RestPaginationFieldSpec = {
  name: "maxRequests",
  label: "Max requests",
  kind: "integer",
  required: false,
  min: REST_PAGINATION_LIMITS.maxRequests.min,
  max: REST_PAGINATION_LIMITS.maxRequests.max,
  placeholder: String(REST_PAGINATION_LIMITS.maxRequests.default),
  hint: "The most requests one run makes while following pages.",
};

export interface RestPaginationStyleSpec {
  style: RestPaginationStyle;
  label: string;
  help: string;
  fields: RestPaginationFieldSpec[];
}

export const REST_PAGINATION_STYLES: RestPaginationStyleSpec[] = [
  {
    style: "link",
    label: "Link header",
    help: "Follows the rel=next URL in the response's Link header.",
    fields: [],
  },
  {
    style: "next_url",
    label: "Next URL in body",
    help: "Follows a next-page URL found in the response body.",
    fields: [
      {
        name: "nextUrlPath",
        label: "Next URL path",
        kind: "string",
        required: true,
        placeholder: "e.g. paging.next",
        hint: "Where the next-page URL sits in the response body.",
      },
    ],
  },
  {
    style: "cursor",
    label: "Cursor",
    help: "Reads a cursor from the body and sends it back as a query parameter.",
    fields: [
      {
        name: "cursorPath",
        label: "Cursor path",
        kind: "string",
        required: true,
        placeholder: "e.g. meta.next",
        hint: "Where the next cursor sits in the response body.",
      },
      {
        name: "cursorParam",
        label: "Cursor parameter",
        kind: "string",
        required: true,
        placeholder: "e.g. after",
        hint: "The query parameter that carries the cursor.",
      },
    ],
  },
  {
    style: "page",
    label: "Page number",
    help: "Counts pages up from a start page.",
    fields: [
      {
        name: "pageParam",
        label: "Page parameter",
        kind: "string",
        required: false,
        placeholder: "page",
      },
      {
        name: "startPage",
        label: "Start page",
        kind: "integer",
        required: false,
        ...REST_PAGINATION_LIMITS.startPage,
        placeholder: "1",
      },
      {
        name: "pageSizeParam",
        label: "Page size parameter",
        kind: "string",
        required: false,
        placeholder: "e.g. per_page",
      },
      {
        name: "pageSize",
        label: "Page size",
        kind: "integer",
        required: false,
        ...REST_PAGINATION_LIMITS.pageSize,
        placeholder: "e.g. 100",
      },
    ],
  },
  {
    style: "offset",
    label: "Offset and limit",
    help: "Steps an offset forward by the limit on each request.",
    fields: [
      {
        name: "limit",
        label: "Limit",
        kind: "integer",
        required: true,
        ...REST_PAGINATION_LIMITS.limit,
        placeholder: "e.g. 100",
      },
      {
        name: "offsetParam",
        label: "Offset parameter",
        kind: "string",
        required: false,
        placeholder: "offset",
      },
      {
        name: "limitParam",
        label: "Limit parameter",
        kind: "string",
        required: false,
        placeholder: "limit",
      },
    ],
  },
];

/** HEL-1907: the inverse of [[buildRestPagination]], so the edit form can prefill a stored block. Values are the text the form shows;
 *  `buildRestPagination(parseRestPagination(body))` equals `body`. */
export function parseRestPagination(
  body: RestPaginationBody | null | undefined,
): RestPaginationFormState {
  if (!body) return EMPTY_REST_PAGINATION_STATE;
  const values: Record<string, string> = {};
  for (const [name, value] of Object.entries(body)) {
    if (name !== "style" && value !== undefined && value !== null) values[name] = String(value);
  }
  return { style: body.style, values };
}

/** Strict decimal grammar: rejects "0x10", "1e2", "2.5" and "2.0" (the server accepts a superset). */
const DECIMAL_INTEGER = /^[+-]?\d+$/;

function fieldsOf(state: RestPaginationFormState): RestPaginationFieldSpec[] {
  const spec = REST_PAGINATION_STYLES.find((s) => s.style === state.style);
  return spec ? [...spec.fields, MAX_REQUESTS_FIELD] : [];
}

function parseInteger(text: string): number | null {
  return DECIMAL_INTEGER.test(text) ? Number(text) : null;
}

function rangeMessage(f: RestPaginationFieldSpec): string {
  return `${f.label} must be a whole number from ${f.min} to ${f.max}.`;
}

/** Per-field error messages, keyed by field name. Walks only the current style's fields plus
 *  `maxRequests`, so a hidden invalid value left under a previous style never blocks. */
export function validateRestPagination(state: RestPaginationFormState): Record<string, string> {
  const errors: Record<string, string> = {};
  for (const f of fieldsOf(state)) {
    const text = (state.values[f.name] ?? "").trim();
    if (text === "") {
      if (f.required) errors[f.name] = `${f.label} is required.`;
      continue;
    }
    if (f.kind === "integer") {
      const n = parseInteger(text);
      if (n === null || n < (f.min as number) || n > (f.max as number)) {
        errors[f.name] = rangeMessage(f);
      }
    }
  }
  return errors;
}

/** The wire `pagination` object, or undefined when no style is chosen. Holds only the current style's
 *  keys and only optional keys the user filled. Call after `validateRestPagination` is clean. */
export function buildRestPagination(
  state: RestPaginationFormState,
): RestPaginationBody | undefined {
  if (state.style === "") return undefined;
  const out: Record<string, unknown> = { style: state.style };
  for (const f of fieldsOf(state)) {
    const text = (state.values[f.name] ?? "").trim();
    if (text === "") continue;
    out[f.name] = f.kind === "integer" ? Number(text) : text;
  }
  return out as RestPaginationBody;
}
