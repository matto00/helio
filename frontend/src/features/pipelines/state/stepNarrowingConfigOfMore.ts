// Per-kind narrowing helpers, secondary-input kinds through assert (split out of stepNarrowing.ts, HEL-1966; moved verbatim).

import type {
  AnalyzeWithAiConfig as AnalyzeWithAiConfigType,
  AssertConfig as AssertConfigType,
  ConvertFormatConfig as ConvertFormatConfigType,
  ConvertFormatFrom,
  ConvertFormatTo,
  GenerateTextConfig as GenerateTextConfigType,
  JoinConfig as JoinConfigType,
  LookupConfig as LookupConfigType,
  OutputSchemaField,
  SecondaryInput,
  UnionConfig as UnionConfigType,
  UpsertSourceConfig as UpsertSourceConfigType,
  UpsertTarget,
} from "../types/pipelineStep";
import type { Step } from "../types/step";
import type { AssertConfigValue } from "../ui/stepConfigs/AssertConfig";
import type { JoinConfigValue } from "../ui/stepConfigs/JoinConfig";
import type { LookupConfigValue } from "../ui/stepConfigs/LookupConfig";
import type { UnionConfigValue } from "../ui/stepConfigs/UnionConfig";
import type { UpsertSourceConfigValue } from "../ui/stepConfigs/UpsertSourceConfig";

const DEFAULT_SECONDARY_INPUT: SecondaryInput = { kind: "source", dataSourceId: "" };

export function unionConfigOf(step: Step): UnionConfigValue {
  const empty: UnionConfigValue = { secondary: DEFAULT_SECONDARY_INPUT, mode: "byPosition" };
  if (step.opType.id !== "union") return empty;
  const cfg = step.config as UnionConfigType;
  // HEL-912: the narrowed UI value now carries the full discriminated
  // `secondary` arm straight through (source OR lane) -- the HEL-911
  // "degrade lane-kind to empty string" branch this replaced silently
  // DISCARDED a stored lane reference on any subsequent edit; see
  // design.md Decision 4.
  return {
    secondary: cfg.secondaryInput ?? DEFAULT_SECONDARY_INPUT,
    mode: cfg.mode === "byName" ? "byName" : "byPosition",
  };
}

export function lookupConfigOf(step: Step): LookupConfigValue {
  const empty: LookupConfigValue = {
    secondary: DEFAULT_SECONDARY_INPUT,
    sourceKey: "",
    lookupKey: "",
    columns: [],
  };
  if (step.opType.id !== "lookup") return empty;
  const cfg = step.config as LookupConfigType;
  // HEL-912: same full-passthrough widening as unionConfigOf above.
  return {
    secondary: cfg.secondaryInput ?? DEFAULT_SECONDARY_INPUT,
    sourceKey: cfg.sourceKey ?? "",
    lookupKey: cfg.lookupKey ?? "",
    columns: Array.isArray(cfg.columns) ? cfg.columns : [],
  };
}

export function joinConfigOf(step: Step): JoinConfigValue {
  const empty: JoinConfigValue = {
    secondary: DEFAULT_SECONDARY_INPUT,
    joinKey: "",
    joinType: "inner",
  };
  if (step.opType.id !== "join") return empty;
  const cfg = step.config as JoinConfigType;
  // Full passthrough (HEL-958): a stored lane reference, an unknown joinType or a joinKey absent
  // from the input schema must survive narrowing so the editor can show it and never rewrite it.
  return {
    secondary: cfg.secondaryInput ?? DEFAULT_SECONDARY_INPUT,
    joinKey: cfg.joinKey ?? "",
    joinType: cfg.joinType ?? "inner",
  };
}

/** HEL-1102 evaluation-1.md CR1: the backend's `UpsertSourceConfig.decode` substitutes
 *  `UpsertTarget.Default = ExistingSource("")` for a genuinely absent `target` (HEL-1099's own
 *  tolerant-incomplete-draft contract, `UpsertSourceConfig.scala:131-135`), and `format.write`
 *  always serializes a concrete `target` object -- there is no wire shape where `target` is
 *  actually omitted once a step has round-tripped through the real backend. A freshly-added
 *  step therefore comes back as `{kind:"existingSource", dataSourceId:""}`, never `undefined`.
 *  This is the SAME "no target chosen yet" sentinel as an absent `target`, not a real
 *  existing-source selection -- treating it as one is exactly the HEL-386/620 picker-empty-
 *  default defect design.md Decision 3 forbids. */
export function isUnconfiguredUpsertTarget(target: UpsertTarget | undefined): boolean {
  return target === undefined || (target.kind === "existingSource" && target.dataSourceId === "");
}

/** HEL-1102: narrows `step.config` to `UpsertSourceConfigValue` -- `target` stays possibly
 *  `undefined` (design.md Decision 3, mirrors the backend's own tolerant-absent-target
 *  decode) rather than being synthesized into a fake default the way every other secondary-
 *  input config's `DEFAULT_SECONDARY_INPUT` fallback does. Normalizes the backend's own
 *  `ExistingSource("")` round-trip sentinel to `undefined` (evaluation-1.md CR1) so a
 *  freshly-added, not-yet-configured step never renders as if "existing dataset" were chosen. */
export function upsertSourceConfigOf(step: Step): UpsertSourceConfigValue {
  const empty: UpsertSourceConfigValue = { target: undefined, mode: "append" };
  if (step.opType.id !== "upsertsource") return empty;
  const cfg = step.config as UpsertSourceConfigType;
  return {
    target: isUnconfiguredUpsertTarget(cfg.target) ? undefined : cfg.target,
    mode: cfg.mode === "replace" ? "replace" : "append",
  };
}

export interface ConvertFormatConfigValue {
  field: string;
  from?: ConvertFormatFrom;
  to?: ConvertFormatTo;
  outputField?: string;
}

/** design.md D2 -- an unsupported persisted pair (a legacy or agent-authored
 *  step whose `from`/`to` is not one of `SUPPORTED_CONVERT_FORMAT_PAIRS`) is
 *  preserved verbatim, not coerced to one of the four (`SortConfig.tsx:68-76`
 *  precedent). */
export function convertFormatConfigOf(step: Step): ConvertFormatConfigValue {
  const empty: ConvertFormatConfigValue = { field: "" };
  if (step.opType.id !== "convertformat") return empty;
  const cfg = step.config as ConvertFormatConfigType;
  return {
    field: cfg.field ?? "",
    from: cfg.from,
    to: cfg.to,
    outputField: cfg.outputField ?? undefined,
  };
}

export interface AnalyzeWithAiConfigValue {
  inputField: string;
  instruction: string;
  outputSchema: OutputSchemaField[];
}

export function analyzeWithAiConfigOf(step: Step): AnalyzeWithAiConfigValue {
  const empty: AnalyzeWithAiConfigValue = { inputField: "", instruction: "", outputSchema: [] };
  if (step.opType.id !== "analyzewithai") return empty;
  const cfg = step.config as AnalyzeWithAiConfigType;
  return {
    inputField: cfg.inputField ?? "",
    instruction: cfg.instruction ?? "",
    outputSchema: Array.isArray(cfg.outputSchema) ? cfg.outputSchema : [],
  };
}

export interface GenerateTextConfigValue {
  inputField: string;
  instruction: string;
  outputField: string;
}

export function generateTextConfigOf(step: Step): GenerateTextConfigValue {
  const empty: GenerateTextConfigValue = { inputField: "", instruction: "", outputField: "" };
  if (step.opType.id !== "generatetext") return empty;
  const cfg = step.config as GenerateTextConfigType;
  return {
    inputField: cfg.inputField ?? "",
    instruction: cfg.instruction ?? "",
    outputField: cfg.outputField ?? "",
  };
}

export function assertConfigOf(step: Step): AssertConfigValue {
  const empty: AssertConfigValue = { rules: [] };
  if (step.opType.id !== "assert") return empty;
  const cfg = step.config as AssertConfigType;
  return {
    rules: Array.isArray(cfg.rules)
      ? cfg.rules.map((r) => ({
          kind: r.kind ?? "",
          field: r.field ?? "",
          params: r.params ?? {},
          severity: r.severity ?? "warn",
        }))
      : [],
  };
}
