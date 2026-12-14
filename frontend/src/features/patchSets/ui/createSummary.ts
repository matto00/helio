import {
  EMPTY_NAME_INDEX,
  looksLikeRawId,
  resourceLabel,
  type NameIndex,
} from "../../../shared/resourceNames";
import { OUTPUT_REF_PREFIX, type EditPreview } from "../types/patchSet";

function asRecord(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

/** " at <the step>" when the step is named; " at step <id>" for a proposal-local id; nothing for an id-shaped one the
 *  index does not name (HEL-2042: a review never prints an id). */
function stepClause(nodeStepId: unknown, index: NameIndex): string {
  if (typeof nodeStepId !== "string") return "";
  if (index.get(nodeStepId)?.name !== undefined)
    return ` at ${resourceLabel({ kind: "pipelineStep", id: nodeStepId }, index)}`;
  return looksLikeRawId(nodeStepId) ? "" : ` at step ${nodeStepId}`;
}

/** HEL-1639: one plain-language line for a `create` edit the raw before/after JSON makes hard to read — an `output`
 *  create (what it shows, on which node, which columns) and a `panel` create bound by `$ref` to an Output the same
 *  patch set creates. `null` for every other edit. */
export function describeCreate(
  edit: EditPreview,
  index: NameIndex = EMPTY_NAME_INDEX,
): string | null {
  if (edit.op !== "create") return null;
  const after = asRecord(edit.after);
  if (!after) return null;

  if (edit.kind === "output") {
    const name = typeof after.name === "string" ? after.name : "Output";
    const kind = typeof after.kind === "string" ? after.kind : "output";
    const node = stepClause(after.nodeStepId, index);
    const mapping = asRecord(asRecord(after.config)?.fieldMapping);
    const columns = mapping
      ? Object.entries(mapping)
          .map(([slot, column]) => `${slot} ← ${String(column)}`)
          .join(", ")
      : "";
    return `New ${kind} Output “${name}”${node}${columns ? ` (${columns})` : ""}`;
  }

  if (edit.kind === "panel") {
    const outputId = asRecord(after.config)?.outputId;
    if (typeof outputId === "string" && outputId.startsWith(OUTPUT_REF_PREFIX)) {
      const title = typeof after.title === "string" ? after.title : "Panel";
      const ref = outputId.slice(OUTPUT_REF_PREFIX.length);
      const refLabel = looksLikeRawId(ref) ? "" : ` (${ref})`;
      return `New panel “${title}” shows the Output created by this patch set${refLabel}`;
    }
  }
  return null;
}
