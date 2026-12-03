// PipelineDetailPage state helpers — op-type catalog, default config seeds,
// step factories, and per-kind narrowing functions.
//
// Extracted from `../ui/PipelineDetailPage.tsx` as part of CS3 cycle 2.
// Behavior-preserving: every helper here is a verbatim move from the
// original file; consumers import them by name.

// HEL-1966: the op-type catalog, default seeds and per-kind narrowing helpers live in sibling modules
// (stepNarrowingOpTypes/Defaults/ConfigOf/ConfigOfMore.ts) and are re-exported below, so every importer
// keeps this path. Session-pinned module state (stepCounter, AI_STEP_KINDS) stays here.

import type {
  AnalyzeWithAiConfig as AnalyzeWithAiConfigType,
  ConvertFormatFrom,
  ConvertFormatTo,
  GenerateTextConfig as GenerateTextConfigType,
  OutputSchemaFieldType,
  PipelineStep,
  PipelineStepConfig,
  SchemaField,
} from "../types/pipelineStep";
import type { OpType, Step } from "../types/step";
import { HelpCircle } from "lucide-react";
import { OP_TYPES } from "./stepNarrowingOpTypes";
import { defaultConfigFor } from "./stepNarrowingDefaults";

export { OP_TYPES, STEP_ICONS, DEFAULT_STEP_ICON } from "./stepNarrowingOpTypes";
export {
  selectedFieldsOf,
  renamesOf,
  castsOf,
  filterConfigOf,
  computeConfigOf,
  limitCountOf,
  aggregateConfigOf,
  sortConfigOf,
  splitTextConfigOf,
  extractHeadingsConfigOf,
  chunkByTokenCountConfigOf,
  dateBucketConfigOf,
  pivotConfigOf,
  unpivotConfigOf,
  dedupeConfigOf,
  fillNullConfigOf,
  stringOpsConfigOf,
  windowConfigOf,
} from "./stepNarrowingConfigOf";
export {
  unionConfigOf,
  lookupConfigOf,
  joinConfigOf,
  isUnconfiguredUpsertTarget,
  upsertSourceConfigOf,
  convertFormatConfigOf,
  analyzeWithAiConfigOf,
  generateTextConfigOf,
  assertConfigOf,
} from "./stepNarrowingConfigOfMore";
export type {
  ConvertFormatConfigValue,
  AnalyzeWithAiConfigValue,
  GenerateTextConfigValue,
} from "./stepNarrowingConfigOfMore";
export { defaultConfigFor } from "./stepNarrowingDefaults";

// design.md D2/D3 — the four supported `from`/`to` pairs, the ONLY pairs the
// card's Select can produce. Mirrors the backend's `SupportedPairs`
// (`ConvertFormatConfig.scala`).
export const SUPPORTED_CONVERT_FORMAT_PAIRS: readonly [ConvertFormatFrom, ConvertFormatTo][] = [
  ["csv", "json"],
  ["json", "csv"],
  ["text", "markdown"],
  ["markdown", "text"],
];

/** design.md D4 — the four model-producible output-schema field types, the
 *  only types `AnalyzeWithAiConfig`'s row editor can offer (the backend
 *  rejects anything else with a named 422). */
export const OUTPUT_SCHEMA_FIELD_TYPES: readonly OutputSchemaFieldType[] = [
  "string",
  "integer",
  "float",
  "boolean",
];

/** design.md D3 — matches `AnalyzeWithAiConfig.scala:30`. */
export const MAX_OUTPUT_SCHEMA_ENTRIES = 50;

// HEL-1108: AI steps are never auto-runnable and draw on a shared daily
// budget -- the two kinds whose card carries the cost/quota disclosure
// (design.md D5, pipeline-ai-step-authoring spec).
const AI_STEP_KINDS = new Set(["analyzewithai", "generatetext"]);

/** design.md D3 — true for a step kind whose write-path validator rejects an
 *  incomplete config (today `analyzewithai`/`generatetext`, both delegating
 *  to an all-fields-required `validate`). Derived here, in ONE place, so no
 *  call site needs its own op-name check -- the 22 other ops (and
 *  `convertformat`, whose seed tolerates an absent `from`/`to`) keep
 *  create-immediately behavior unchanged. */
export function requiresCompleteConfigForCreate(kind: string): boolean {
  return AI_STEP_KINDS.has(kind);
}

/** design.md D5 / pipeline-ai-step-authoring spec — true for a step kind
 *  whose card carries the per-row-cost/no-auto-run/shared-quota disclosure.
 *  Currently identical to [[requiresCompleteConfigForCreate]]'s set, but kept
 *  as its own named predicate since the two concerns (deferred-create vs.
 *  cost disclosure) are independent contracts that happen to share a set of
 *  kinds today, not the same rule. */
export function isAiStepKind(kind: string): boolean {
  return AI_STEP_KINDS.has(kind);
}

/** design.md D3 — the local completeness predicate mirrors the backend's own
 *  `AnalyzeWithAiConfig.validate`/`GenerateTextConfig.validate` field-for-
 *  field: non-empty (post-trim) `inputField`/`instruction`/`outputField`,
 *  1..`MAX_OUTPUT_SCHEMA_ENTRIES` declared entries for `analyzewithai`, each
 *  declared name non-empty/unique/not colliding with `inputField`, and each
 *  declared type one of `OUTPUT_SCHEMA_FIELD_TYPES`. A narrower predicate
 *  would fire a create that the backend 422s; a wider one means the step
 *  never saves. Non-AI kinds are always considered complete (this predicate
 *  is never consulted for them via `requiresCompleteConfigForCreate`). */
export function isCompleteAiStepConfig(kind: string, config: PipelineStepConfig): boolean {
  if (kind === "analyzewithai") {
    const cfg = config as AnalyzeWithAiConfigType;
    if (!cfg.inputField?.trim() || !cfg.instruction?.trim()) return false;
    const schema = cfg.outputSchema ?? [];
    if (schema.length < 1 || schema.length > MAX_OUTPUT_SCHEMA_ENTRIES) return false;
    const seenNames = new Set<string>();
    for (const field of schema) {
      const name = field.name?.trim();
      if (!name) return false;
      if (name === cfg.inputField.trim()) return false;
      if (seenNames.has(name)) return false;
      seenNames.add(name);
      if (!(OUTPUT_SCHEMA_FIELD_TYPES as readonly string[]).includes(field.type)) return false;
    }
    return true;
  }
  if (kind === "generatetext") {
    const cfg = config as GenerateTextConfigType;
    return Boolean(cfg.inputField?.trim() && cfg.instruction?.trim() && cfg.outputField?.trim());
  }
  return true;
}

// HEL-1100 (design.md Decision 9): a step kind the frontend does not (yet) recognize -- e.g. a
// persisted `upsertsource` step before HEL-1102's real step card ships. `pipelineStepToStep`
// falls back to this rather than `OP_TYPES[0]` ("Select fields"), which used to silently
// mis-render an unknown op as a Select step. `id` is namespaced `unsupported:<type>` so it can
// never collide with a real, registered `OpType.id`.
export function unsupportedOpType(type: string): OpType {
  return { id: `unsupported:${type}`, label: `Unsupported step (${type})`, icon: HelpCircle };
}

/** HEL-1100 (design.md Decision 9): true for an `OpType` produced by [[unsupportedOpType]] --
 *  used by `StepOpEditor` (renders a read-only notice instead of any config editor) and
 *  `useStepCardState.persist` (skips `updatePipelineStep` entirely for an unsupported step,
 *  since there is no config editor that could have produced a real edit to save). */
export function isUnsupportedOpType(opType: OpType): boolean {
  return opType.id.startsWith("unsupported:");
}

let stepCounter = 0;
/** `parentStepId`, when passed (HEL-908 task 3.4's "+ tail" affordance),
 *  marks this temp step as a tail attach — purely cosmetic until the create
 *  call resolves and the page refetches the authoritative list; the trunk
 *  append path (no `parentStepId`) is unaffected. */
export function makeStep(opType: OpType, parentStepId?: string): Step {
  stepCounter += 1;
  return {
    id: `step-${stepCounter}`,
    opType,
    label: opType.label,
    config: defaultConfigFor(opType.id),
    // A freshly created (not-yet-persisted) step is always enabled — there's
    // no UI affordance to create a disabled step directly.
    enabled: true,
    parentStepId,
  };
}

/** HEL-1109 (evaluation-1.md CR3) — single source of truth for "is this id a
 *  not-yet-persisted local step", matching exactly the `step-<counter>` shape
 *  [[makeStep]] mints above. The invariant belongs to `makeStep`'s minting
 *  format, not to each call site re-deriving it: a real backend id is a UUID
 *  and can never collide with this shape, but several pre-existing call
 *  sites (`usePipelineDetailPage.ts`) used a looser `startsWith("step-")`
 *  check that also (harmlessly, in production) matches a semantic id like
 *  `"upsertsource-1"`'s prefix-adjacent cousins — exported here so every
 *  site, old and new, derives the same answer from one place rather than
 *  each guessing its own regex. */
export function isTempStepId(id: string): boolean {
  return /^step-\d+$/.test(id);
}

/** Minimal shape `resolveDraftFallbackSchema` needs from an analyze-derived
 *  per-step entry -- deliberately narrower than `usePipelineDetailPage.ts`'s
 *  own internal map-entry type, so this function stays independent of that
 *  hook's private types. */
export interface DraftFallbackAnalyzeEntry {
  outputSchema: SchemaField[];
}

/** HEL-1109 (design.md Risks; pipeline-ai-step-authoring spec "A draft's
 *  field picker falls back to its own anchor's schema") — a draft AI step
 *  is never sent to `/analyze` (design.md D3/D6), so it has no analyze entry
 *  of its own; without a fallback its field pickers would show zero options
 *  until it were already complete, which is exactly the field it needs a
 *  picker to fill.
 *
 *  evaluation-1.md CR2(a) — a LANE draft (`meta.parentStepId` set, from
 *  `handleAddLaneStep`) resolves from that EXACT anchor's own output schema,
 *  never a flat trunk-order walk: the anchor is known precisely (the step
 *  the "+ lane" affordance was clicked on), so guessing via array position
 *  could offer fields from an unrelated trunk step and let the draft
 *  complete a config referencing a field its real input never has. A TRUNK
 *  draft (no `parentStepId` — `handleInsertStep`) keeps the backward walk
 *  over the local `steps` array to the nearest PRECEDING step with a real
 *  analyze entry, using that step's own output schema.
 *
 *  Either path's ultimate fallback (no anchor entry found at all — the
 *  draft is the pipeline's first-ever step, or its parent/nearest
 *  predecessor is itself still a draft) is the OWNING root's source schema,
 *  matched by `meta.rootId` when the draft recorded one, rather than
 *  unconditionally the first root — a multi-root pipeline's second root has
 *  its own distinct source schema.
 *
 *  Extracted as a pure, independently-testable function (skeptic-final-1.md
 *  non-blocking note) rather than left as a closure inside the hook: every
 *  reachable state via `handleAddLaneStep`'s own insertion ordering
 *  (`anchorIndex + 1`) happens to keep a fresh draft array-adjacent to its
 *  true anchor, so a live-UI-driven test cannot actually FORCE the two
 *  resolution strategies (anchor-based vs. array-position) to disagree —
 *  only a test that controls `steps` order and `meta.parentStepId`
 *  independently, as this function's signature allows, can. */
export function resolveDraftFallbackSchema(
  stepId: string,
  steps: Step[],
  getAnalyzeEntry: (stepId: string) => DraftFallbackAnalyzeEntry | undefined,
  getRootSourceSchema: (rootId: string | undefined) => SchemaField[],
  meta: { parentStepId?: string; rootId?: string } | undefined,
): SchemaField[] {
  if (meta?.parentStepId) {
    const parentEntry = getAnalyzeEntry(meta.parentStepId);
    if (parentEntry) return parentEntry.outputSchema;
    return getRootSourceSchema(meta.rootId);
  }
  const index = steps.findIndex((s) => s.id === stepId);
  for (let i = index - 1; i >= 0; i--) {
    const entry = getAnalyzeEntry(steps[i].id);
    if (entry) return entry.outputSchema;
  }
  return getRootSourceSchema(meta?.rootId);
}

export function pipelineStepToStep(ps: PipelineStep): Step {
  const opType = OP_TYPES.find((op) => op.id === ps.type) ?? unsupportedOpType(ps.type);
  return {
    id: ps.id,
    opType,
    label: opType.label,
    config: ps.config,
    // HEL-412: normalize-at-boundary default, mirroring
    // `pipelineService.ts`'s `enabled ?? true` (belt-and-suspenders — this
    // helper is also called with the raw response of create/duplicate calls
    // that don't route through a dedicated normalizer).
    enabled: ps.enabled ?? true,
    parentStepId: ps.parentStepId ?? undefined,
    position: ps.position,
    rootId: ps.rootId ?? undefined,
  };
}
