// HEL-2276 D12 -- a run can change an Output's columns, and the metadata held across runs would then describe the old
// ones. Each page-0 rows answer is noted; when a refreshed one names a column the held schema lacks, or other columns
// than that panel's previous answer, the metadata is read again at once. A column that comes and goes without the
// schema changing (a sparse JSON key) causes one such read, not one per run.

import { declareSessionResetCoverage } from "../../../shared/session/sessionReset";
import { onFreshnessReset } from "./outputFreshness";
import { getOutputMetaCached, rereadOutputSchema } from "./outputMetaCache";

interface Answer {
  columns: ReadonlySet<string>;
  schema: ReadonlySet<string> | undefined;
}

/** By panel: what its last page-0 answer named, and the schema held then. */
const answers = new Map<string, Answer>();
/** By Output: names already read for, whose presence in the schema did not change. */
const settled = new Map<string, Set<string>>();

onFreshnessReset(() => {
  answers.clear();
  settled.clear();
});
declareSessionResetCoverage(
  "features/panels/state/columnWatch.ts",
  ["answers", "settled"],
  "outputFreshness",
);

const namesOf = (schema: readonly { name: string }[] | undefined) =>
  schema === undefined ? undefined : new Set(schema.map((f) => f.name));

export function noteRowsColumns(
  panelId: string,
  outputId: string,
  columns: readonly string[] | undefined,
  refreshed: boolean,
): void {
  if (columns === undefined) return;
  const previous = answers.get(panelId);
  const held = namesOf(getOutputMetaCached(outputId)?.schema);
  const named = new Set(columns);
  answers.set(panelId, { columns: named, schema: held });
  if (!refreshed || held === undefined) return;

  const changed = columns.filter((name) => !held.has(name));
  if (previous !== undefined) {
    changed.push(...columns.filter((name) => !previous.columns.has(name)));
    changed.push(...[...previous.columns].filter((name) => !named.has(name)));
  }
  const seen = settled.get(outputId) ?? new Set<string>();
  const fresh = [...new Set(changed)].filter((name) => !seen.has(name));
  if (fresh.length === 0) return;
  fresh.forEach((name) => seen.add(name));
  settled.set(outputId, seen);

  const before = previous?.schema ?? held;
  rereadOutputSchema(outputId).then(
    (output) => {
      const after = namesOf(output.schema) ?? new Set<string>();
      // A real change of the schema: that name is news again the next time.
      for (const name of fresh) if (after.has(name) !== before.has(name)) seen.delete(name);
    },
    () => fresh.forEach((name) => seen.delete(name)),
  );
}
