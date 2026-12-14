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
