// HEL-2042 -- the two readers the proposal review screens build on: a summary of one record's meaningful fields, and a
// structural before/after of two records. Framework-free like the rest of this folder.
import { fieldLabel, fieldPathLabel, formatFieldValue, isHiddenField } from "./fields";
import { EMPTY_NAME_INDEX, type NameIndex } from "./nameIndex";
import { redactSecrets } from "./redactSecrets";

type Rec = Record<string, unknown>;

const isPlain = (value: unknown): value is Rec =>
  value !== null && typeof value === "object" && !Array.isArray(value);

function isEmptyValue(value: unknown): boolean {
  if (value === null || value === undefined || value === "") return true;
  if (Array.isArray(value)) return value.length === 0;
  return isPlain(value) && Object.keys(value).length === 0;
}

/** One labelled, formatted field of a record. */
export interface SummaryRow {
  key: string;
  label: string;
  value: string;
}

/** The meaningful fields of a plain object, in order: secrets read "hidden", bookkeeping and unknown `*Id` keys are
 *  dropped, reference keys are named, nullish / empty values are skipped. `omit` drops extra keys. */
export function summaryFields(
  record: unknown,
  options: { index?: NameIndex; omit?: readonly string[] } = {},
): SummaryRow[] {
  const { index = EMPTY_NAME_INDEX, omit = [] } = options;
  if (!isPlain(record)) return [];
  const safe = redactSecrets(record) as Rec;
  const rows: SummaryRow[] = [];
  for (const [key, value] of Object.entries(safe)) {
    if (omit.includes(key) || isHiddenField(key) || isEmptyValue(value)) continue;
    const text = formatFieldValue(value, index, key);
    if (text === "none" && typeof value === "object") continue;
    rows.push({ key, label: fieldLabel(key), value: text });
  }
  return rows;
}

/** One changed leaf: its path, a path label ("Config › Chart type") and the formatted values on both sides. */
export interface ChangedPath {
  path: Array<string | number>;
  label: string;
  before: string;
  after: string;
}

function same(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (Array.isArray(a) && Array.isArray(b))
    return a.length === b.length && a.every((item, i) => same(item, b[i]));
  if (isPlain(a) && isPlain(b)) {
    const keys = new Set([...Object.keys(a), ...Object.keys(b)]);
    return [...keys].every((key) => same(a[key], b[key]));
  }
  return false;
}

/** A structural diff of two records: recurses into objects present on both sides, and into arrays of equal length by
 *  position, up to `maxDepth`; anything else is a leaf. Bookkeeping is skipped at every level, references are named,
 *  secrets are redacted. It never emits a row whose formatted before equals its formatted after: when two different
 *  raw values read the same (truncation, a secret, an over-deep object) the row says the value changed. */
export function changedFieldPaths(
  before: unknown,
  after: unknown,
  options: { index?: NameIndex; maxDepth?: number } = {},
): ChangedPath[] {
  const { index = EMPTY_NAME_INDEX, maxDepth = 4 } = options;
  const out: ChangedPath[] = [];

  const walk = (
    b: unknown,
    a: unknown,
    redactedBefore: unknown,
    redactedAfter: unknown,
    path: Array<string | number>,
  ): void => {
    if (same(b, a)) return;
    if (path.length < maxDepth && isPlain(b) && isPlain(a)) {
      const rb = redactedBefore as Rec;
      const ra = redactedAfter as Rec;
      for (const key of new Set([...Object.keys(b), ...Object.keys(a)])) {
        if (isHiddenField(key)) continue;
        walk(b[key], a[key], rb[key], ra[key], [...path, key]);
      }
      return;
    }
    if (path.length < maxDepth && Array.isArray(b) && Array.isArray(a) && b.length === a.length) {
      const rb = redactedBefore as unknown[];
      const ra = redactedAfter as unknown[];
      b.forEach((item, i) => walk(item, a[i], rb[i], ra[i], [...path, i]));
      return;
    }
    const key = [...path].reverse().find((part): part is string => typeof part === "string");
    let beforeText = formatFieldValue(redactedBefore, index, key);
    let afterText = formatFieldValue(redactedAfter, index, key);
    if (beforeText === afterText) {
      beforeText = "previous value";
      afterText = "changed (see details)";
    }
    out.push({ path, label: fieldPathLabel(path), before: beforeText, after: afterText });
  };

  const b = isPlain(before) ? before : {};
  const a = isPlain(after) ? after : {};
  walk(b, a, redactSecrets(b), redactSecrets(a), []);
  return out;
}
