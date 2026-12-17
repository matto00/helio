import { looksLikeRawId } from "./ids";
import { resourceLabel } from "./labels";
import { EMPTY_NAME_INDEX, type NameIndex } from "./nameIndex";
import { typePhrase, type ResourceKind } from "./kinds";

const NOISE_KEYS: ReadonlySet<string> = new Set([
  "id",
  "createdAt",
  "updatedAt",
  "lastUpdated",
  "ownerId",
  "meta",
]);

/** True for a field that is bookkeeping rather than content: ids, `*Id` keys, timestamps, owner, meta. */
export function isNoiseField(key: string): boolean {
  return NOISE_KEYS.has(key) || /[a-z0-9]Id$/.test(key);
}

/** A plain label for a field key: `createdAt` -> "Created at", `outputId` -> "Output". */
export function fieldLabel(key: string): string {
  const base = /[a-z0-9]Id$/.test(key) ? key.slice(0, -2) : key;
  const words = base
    .replace(/[_-]+/g, " ")
    .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
    .trim()
    .toLowerCase();
  if (words === "") return key;
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** Short plain text for a scalar; never JSON for an object or array. */
export function formatScalar(value: unknown): string {
  if (value === null || value === undefined) return "none";
  if (typeof value === "boolean") return value ? "yes" : "no";
  if (typeof value === "string") return value;
  if (typeof value === "number" || typeof value === "bigint") return String(value);
  if (Array.isArray(value)) return `${value.length} ${value.length === 1 ? "item" : "items"}`;
  return "an object";
}

// ---- HEL-2042: reading a field for a person (bookkeeping vs references, readable nested values) ----

/** True only for pure bookkeeping: `id`, timestamps, `ownerId`, `meta`. A reference key (`outputId`) is NOT bookkeeping. */
export function isBookkeepingField(key: string): boolean {
  return NOISE_KEYS.has(key);
}

const REFERENCE_KINDS: Readonly<Record<string, ResourceKind>> = {
  outputId: "output",
  sourceId: "dataSource",
  dataSourceId: "dataSource",
  nodeStepId: "pipelineStep",
  stepId: "pipelineStep",
  parentStepId: "pipelineStep",
  pipelineId: "pipeline",
  dashboardId: "dashboard",
  connectorId: "connector",
  panelId: "panel",
};

/** The kind a `*Id` key points at when knowable (`outputId` -> output), else `undefined`. */
export function referenceKind(key: string): ResourceKind | undefined {
  return Object.hasOwn(REFERENCE_KINDS, key) ? REFERENCE_KINDS[key] : undefined;
}

/** True for a key a summary never shows: bookkeeping, or an `*Id` key with no knowable kind. A reference key shows. */
export function isHiddenField(key: string): boolean {
  return isBookkeepingField(key) || (isNoiseField(key) && referenceKind(key) === undefined);
}

const MAX_LENGTH = 80;
// Maps whose string values are "old -> new" pairs (rename / cast maps and the like); matched on the key's lower case.
const PAIR_MAP_KEYS: ReadonlySet<string> = new Set([
  "renames",
  "rename",
  "casts",
  "cast",
  "mapping",
  "fieldmapping",
  "aliases",
  "replacements",
]);

const clip = (text: string): string =>
  text.length > MAX_LENGTH ? `${text.slice(0, MAX_LENGTH - 1)}…` : text;

const isScalar = (value: unknown): boolean => value === null || typeof value !== "object";
const isPlainObject = (value: unknown): value is Record<string, unknown> =>
  value !== null && typeof value === "object" && !Array.isArray(value);
const isBlank = (value: unknown): boolean => value === null || value === undefined || value === "";

function joinBounded(texts: string[], separator: string): string {
  let out = "";
  let used = 0;
  for (const text of texts) {
    const next = used === 0 ? text : `${out}${separator}${text}`;
    if (used > 0 && next.length > MAX_LENGTH) break;
    out = next;
    used += 1;
  }
  const dropped = texts.length - used;
  const body = used === 1 ? clip(out) : out;
  return dropped > 0 ? `${body} +${dropped} more` : body;
}

function referenceText(kind: ResourceKind, value: string, index: NameIndex): string {
  if (value.startsWith("$ref:")) return `${typePhrase(kind)} created in this patch set`;
  if (index.get(value)?.name !== undefined) return resourceLabel({ kind, id: value }, index);
  // A proposal-local step id ("s2") is a label, not a database id.
  if (kind === "pipelineStep" && !looksLikeRawId(value) && !value.startsWith("$"))
    return `step ${value}`;
  return resourceLabel({ kind, id: value }, index);
}

function scalarText(key: string | undefined, value: unknown, index: NameIndex): string {
  const kind = key === undefined ? undefined : referenceKind(key);
  if (typeof value === "string") {
    if (kind !== undefined && value !== "") return referenceText(kind, value, index);
    if (value === "***") return "hidden";
    return looksLikeRawId(value) ? "an id" : value;
  }
  return formatScalar(value);
}

function visibleEntries(object: Record<string, unknown>): Array<[string, unknown]> {
  return Object.entries(object).filter(([key, value]) => !isHiddenField(key) && !isBlank(value));
}

function itemText(item: Record<string, unknown>, index: NameIndex): string {
  return visibleEntries(item)
    .map(([key, value]) => scalarText(key, value, index))
    .join(" ");
}

/** A short, plain, bounded reading of any value: never JSON, never a raw id. `key` is the field the value sits under
 *  (it picks reference naming and "old -> new" pair maps). The same rules apply at every depth rendered. */
export function formatFieldValue(
  value: unknown,
  index: NameIndex = EMPTY_NAME_INDEX,
  key?: string,
): string {
  if (isScalar(value)) return clip(scalarText(key, value, index));

  if (Array.isArray(value)) {
    if (value.every(isScalar)) {
      const texts = value.filter((v) => !isBlank(v)).map((v) => scalarText(key, v, index));
      return texts.length === 0 ? "none" : joinBounded(texts, ", ");
    }
    if (value.every((v) => isPlainObject(v) && visibleEntries(v).every(([, x]) => isScalar(x)))) {
      const texts = (value as Array<Record<string, unknown>>)
        .map((item) => itemText(item, index))
        .filter((text) => text !== "");
      return texts.length === 0 ? "none" : joinBounded(texts, "; ");
    }
    return formatScalar(value);
  }

  const entries = visibleEntries(value as Record<string, unknown>);
  if (entries.length === 0) return "none";
  if (!entries.every(([, v]) => isScalar(v))) {
    // HEL-2043 D11: nested settings read as their own entries (same rules at every depth), whole or "N settings".
    const text = entries
      .map(([k, v]) => `${fieldLabel(k)}: ${formatFieldValue(v, index, k)}`)
      .join(", ");
    return text.length <= MAX_LENGTH ? text : `${entries.length} settings`;
  }
  const asPairs =
    key !== undefined &&
    PAIR_MAP_KEYS.has(key.toLowerCase()) &&
    entries.every(([k, v]) => typeof v === "string" && referenceKind(k) === undefined);
  const texts = entries.map(([k, v]) =>
    asPairs ? `${k} → ${scalarText(k, v, index)}` : `${fieldLabel(k)}: ${scalarText(k, v, index)}`,
  );
  return joinBounded(texts, ", ");
}

/** Labels of a path joined with " › "; an array position reads "item N" (1-based). */
export function fieldPathLabel(path: ReadonlyArray<string | number>): string {
  return path
    .map((part) => (typeof part === "number" ? `item ${part + 1}` : fieldLabel(part)))
    .join(" › ");
}
