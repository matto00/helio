// HEL-2288 (design.md D1): the client holds no list of billed kinds. Nothing under the pipelines or sources features may
// compare a source kind with a billed one to decide a read; it knows only the `billedPerRead` flag and `billedSourceIds`.

import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";

const FEATURES = path.resolve(__dirname, "..");
const COMPARISON = /(?:[!=]==?\s*|\bcase\s+|\.includes\(\s*)["'](?:bigquery|snowflake)["']/;

/** Files that compare the kind to show a source or to build its create form, never to decide a read. */
const NOT_A_READ = new Set([
  "sources/ui/AddSourceModal.tsx",
  "sources/ui/SourceListTable.tsx",
  "sources/ui/SourceLocationLine.tsx",
  "sources/utils/labelForKind.ts",
  // HEL-2321 (design D9): these shape the edit form of a saved source; their one read follows the user's confirmation.
  "sources/editSettings/editWarehouseSettings.ts",
  "sources/ui/EditSourceSettingsWarehouse.tsx",
]);

function files(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) return files(full);
    return /\.tsx?$/.test(entry.name) && !/\.test\.|TestSupport|MockFactories/.test(entry.name)
      ? [full]
      : [];
  });
}

describe("billed kinds", () => {
  const all = ["pipelines", "sources"].flatMap((f) => files(path.join(FEATURES, f)));

  it("scans the features (the guard is not vacuous)", () => {
    expect(all.length).toBeGreaterThan(200);
    expect(COMPARISON.test('source.type === "bigquery"')).toBe(true);
  });

  it("are not named by any comparison that could decide a read", () => {
    const offenders = all
      .filter((f) => COMPARISON.test(readFileSync(f, "utf8")))
      .map((f) => path.relative(FEATURES, f))
      .filter((f) => !NOT_A_READ.has(f));
    expect(offenders).toEqual([]);
  });
});
