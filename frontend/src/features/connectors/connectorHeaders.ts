// HEL-1717 design.md D1/D2/D6: the client-side mirror of the server's connector header rules (the server stays the authority and its
// 400 is still shown), plus the helpers the Add and Edit connector modals share.

import type { KeyValueEntry } from "../sources/hooks/useRestSourceForm";
import type { ConnectorConfig } from "./types/connector";

export const MAX_HEADERS = 20;
export const MAX_NAME_LENGTH = 64;
export const MAX_VALUE_LENGTH = 2048;

const TOKEN = /^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/;
const T = "[!#$%&'*+\\-.^_`|~0-9A-Za-z]+";
// type/subtype, then any number of `; name=token` or `; name="quoted"` parameters (a parameter with no value is refused, as the server does).
const MEDIA_TYPE = new RegExp(`^${T}/${T}(\\s*;\\s*${T}=(${T}|"[^"]*"))*\\s*$`);

/** Credential-carrying and message-framing names, lower case: the server refuses them too. */
const RESERVED: ReadonlySet<string> = new Set([
  "authorization",
  "proxy-authorization",
  "cookie",
  "host",
  "content-length",
  "transfer-encoding",
  "connection",
  "upgrade",
  "te",
  "keep-alive",
  "proxy-connection",
  "trailer",
  "expect",
]);

const isBlank = (e: KeyValueEntry) => e.key.trim() === "" && e.value.trim() === "";

/** The stored headers as editable rows: only string-valued entries of an object (matches the server's lenient read). */
export function headerEntriesFromConfig(config: ConnectorConfig): KeyValueEntry[] {
  const raw: unknown = config.defaultHeaders;
  if (typeof raw !== "object" || raw === null || Array.isArray(raw)) return [];
  return Object.entries(raw as Record<string, unknown>).flatMap(([key, value]) =>
    typeof value === "string" ? [{ key, value }] : [],
  );
}

/** Trimmed names and values with blank rows dropped. */
export function normalizeHeaders(entries: KeyValueEntry[]): Record<string, string> {
  const out: Record<string, string> = {};
  for (const e of entries) {
    const key = e.key.trim();
    if (key !== "") out[key] = e.value.trim();
  }
  return out;
}

/** Order-insensitive equality of two normalised header records. */
export function sameHeaders(a: Record<string, string>, b: Record<string, string>): boolean {
  const ak = Object.keys(a);
  return ak.length === Object.keys(b).length && ak.every((k) => b[k] === a[k]);
}

/** A row's refusal message, or null when it is valid or fully blank. `reservedName` is an api_key connector's own header name. */
export function headerRowError(
  entry: KeyValueEntry,
  index: number,
  entries: KeyValueEntry[],
  reservedName?: string,
): string | null {
  if (isBlank(entry)) return null;
  const name = entry.key.trim();
  const value = entry.value.trim();
  if (entries.slice(0, index + 1).filter((e) => !isBlank(e)).length > MAX_HEADERS) {
    return `At most ${MAX_HEADERS} headers are allowed.`;
  }
  if (name === "") return "Enter a name for this value.";
  if (name.length > MAX_NAME_LENGTH)
    return `"${name}" is longer than ${MAX_NAME_LENGTH} characters.`;
  if (!TOKEN.test(name)) return `"${name}" is not a valid header name.`;
  const lower = name.toLowerCase();
  if (
    RESERVED.has(lower) ||
    (reservedName !== undefined && lower === reservedName.trim().toLowerCase())
  ) {
    return `"${name}" cannot be set here. Put credentials in the credential field.`;
  }
  const sameName = entries.filter((e) => e.key.trim().toLowerCase() === lower).length;
  if (sameName > 1) return `"${name}" is listed twice. Header names are not case sensitive.`;
  if (/[\r\n\0]/.test(entry.value)) return `The value of "${name}" must be one line.`;
  if (value.length > MAX_VALUE_LENGTH)
    return `The value of "${name}" is longer than ${MAX_VALUE_LENGTH} characters.`;
  if (lower === "content-type" && !MEDIA_TYPE.test(value)) {
    return `Content-Type must be a media type such as application/json.`;
  }
  return null;
}

export function hasHeaderError(entries: KeyValueEntry[], reservedName?: string): boolean {
  return entries.some((e, i) => headerRowError(e, i, entries, reservedName) !== null);
}

/** The api_key header name an extra header must not reuse (header placement only). */
export function reservedHeaderName(config: ConnectorConfig): string | undefined {
  return config.authType === "api_key" && config.apiKeyPlacement === "header"
    ? config.apiKeyName
    : undefined;
}
