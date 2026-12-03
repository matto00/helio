// pipelineDraft conversions to the draft-save body and the compare/signature helpers (split out of pipelineDraft.ts, HEL-1966; moved verbatim).

import type { Output } from "../types/output";
import type { PipelineStepKind } from "../types/pipelineStep";
import type { DraftOutput, DraftStep } from "../types/draftSave";
import type { Step } from "../types/step";
import { isDraftClientId } from "./draftOps";

/** The final tree as the draft-save body wants it. `enabled` is ALWAYS an explicit boolean: the server reads a missing
 *  `enabled` as true (DraftDiff), so omitting it would silently re-enable every disabled step. */
export function toDraftSteps(draft: readonly Step[]): DraftStep[] {
  return draft.map((s) => {
    const step: DraftStep = {
      type: s.opType.id as PipelineStepKind,
      config: s.config as unknown as Record<string, unknown>,
      enabled: s.enabled === true,
      position: s.position ?? 0,
    };
    if (isDraftClientId(s.id)) step.clientId = s.id;
    else step.id = s.id;
    if (s.parentStepId != null) {
      if (isDraftClientId(s.parentStepId)) step.parentClientId = s.parentStepId;
      else step.parentStepId = s.parentStepId;
    } else if (s.rootId != null) {
      // HEL-1734: a root the draft added is named by its client id.
      if (isDraftClientId(s.rootId)) step.rootClientId = s.rootId;
      else step.rootId = s.rootId;
    }
    return step;
  });
}

/** The Outputs of the final tree (the saved ones, edited or not, and those the draft created); an Output whose node the draft
 *  removed is left out. A saved Output names its node by id (`fallbackRootId` when the wire omitted a root); a created one carries
 *  a `clientId`, and names a step the draft created by `nodeStepClientId`. */
export function toDraftOutputs(
  outputs: readonly Output[],
  draft: readonly Step[],
  fallbackRootId: string | undefined,
): DraftOutput[] {
  const kept = new Set(draft.map((s) => s.id));
  return outputs
    .filter((o) => o.nodeStepId === undefined || kept.has(o.nodeStepId))
    .map((o) => {
      const created = isDraftClientId(o.id);
      const out: DraftOutput = created
        ? { clientId: o.id, name: o.name, kind: o.kind, config: o.config }
        : { id: o.id, name: o.name, kind: o.kind, config: o.config };
      if (o.nodeStepId !== undefined) {
        if (isDraftClientId(o.nodeStepId)) out.nodeStepClientId = o.nodeStepId;
        else out.nodeStepId = o.nodeStepId;
      } else {
        const rootId = o.rootId ?? fallbackRootId;
        if (rootId !== undefined) {
          if (isDraftClientId(rootId)) out.rootClientId = rootId;
          else out.rootId = rootId;
        }
      }
      return out;
    });
}

/** Sorted-key JSON, so two configs that differ only in key order compare equal. */
function stableJson(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(stableJson).join(",")}]`;
  if (typeof value === "object" && value !== null) {
    const o = value as Record<string, unknown>;
    return `{${Object.keys(o)
      .filter((k) => o[k] !== undefined)
      .sort()
      .map((k) => `${JSON.stringify(k)}:${stableJson(o[k])}`)
      .join(",")}}`;
  }
  return JSON.stringify(value) ?? "null";
}

/** The comparison shape of a step for "is the saved definition still what this draft started from" (D9 step 1). */
export function normalizeStepForCompare(s: Step): string {
  return stableJson({
    id: s.id,
    type: s.opType.id,
    config: s.config,
    enabled: s.enabled,
    parentStepId: s.parentStepId ?? null,
    rootId: s.rootId ?? null,
    position: s.position ?? 0,
  });
}

export function normalizeOutputForCompare(o: Output): string {
  return stableJson({
    id: o.id,
    name: o.name,
    kind: o.kind,
    nodeStepId: o.nodeStepId ?? null,
    rootId: o.rootId ?? null,
    config: o.config,
  });
}

const sortedSet = (items: string[]): string[] => [...items].sort();

/** A signature of the saved steps a draft is made against (kept with a kept draft; Outputs are not part of it). */
export function baseSignature(steps: readonly Step[]): string {
  return sortedSet(steps.map(normalizeStepForCompare)).join("|");
}

/** A signature of the saved Outputs a draft is made against (kept with a kept draft as `outputsBase`; HEL-1733 D11). */
export function outputsSignature(outputs: readonly Output[]): string {
  return sortedSet(outputs.map(normalizeOutputForCompare)).join("|");
}

/** True when the freshly read definition is the one the page's base shows. `baseOutputs` is `null` while the page has
 *  not loaded its Outputs: those are then not compared (an unloaded list is not evidence of a change). */
export function definitionMatchesBase(
  definition: { steps: readonly Step[]; outputs: readonly Output[] },
  baseSteps: readonly Step[],
  baseOutputs: readonly Output[] | null,
): boolean {
  const a = sortedSet(definition.steps.map(normalizeStepForCompare));
  const b = sortedSet(baseSteps.map(normalizeStepForCompare));
  if (a.length !== b.length || a.some((v, i) => v !== b[i])) return false;
  if (baseOutputs === null) return true;
  const oa = sortedSet(definition.outputs.map(normalizeOutputForCompare));
  const ob = sortedSet(baseOutputs.map(normalizeOutputForCompare));
  return oa.length === ob.length && oa.every((v, i) => v === ob[i]);
}
