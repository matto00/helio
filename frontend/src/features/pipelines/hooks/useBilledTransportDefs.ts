import { useMemo } from "react";

import type { StepDefinition } from "../evaluator";
import { closureOf } from "../state/billedNodes";
import type { NodeSample } from "../state/nodeSample";
import type { Step } from "../types/step";

/**
 * HEL-2288 (design.md D5): which steps may be asked of `/draft-preview`; `null` turns the transport off. With a draft it is
 * every step, as before. Without one it is only the billed steps that have all their samples (with what they depend on), and
 * only for a caller who can edit.
 */
export function useBilledTransportDefs({
  defs,
  steps,
  billed,
  hasDraft,
  canEdit,
}: {
  defs: StepDefinition[] | null;
  steps: readonly Step[];
  billed: ReadonlyMap<string, NodeSample>;
  hasDraft: boolean;
  canEdit: boolean;
}): StepDefinition[] | null {
  return useMemo(() => {
    if (hasDraft) return defs;
    if (defs === null || !canEdit) return null;
    const ids = new Set(
      steps
        .filter((s) => billed.get(s.id)?.state === "ready")
        .flatMap((s) => closureOf(s.id, steps).map((c) => c.id)),
    );
    return ids.size === 0 ? null : defs.filter((d) => ids.has(d.id));
  }, [defs, steps, billed, hasDraft, canEdit]);
}
