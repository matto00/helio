import type {
  RenameConfig,
  FilterConfig,
  JoinConfig,
  ComputeConfig,
  GroupByConfig,
  CastConfig,
  SelectConfig,
  LimitConfig,
  SortConfig,
  AggregateConfig,
  SplitTextConfig,
  ExtractHeadingsConfig,
  ChunkByTokenCountConfig,
  DateBucketConfig,
  PivotConfig,
  WindowConfig,
  UnpivotConfig,
  DedupeConfig,
  FillNullConfig,
  StringOpsConfig,
  UnionConfig,
  LookupConfig,
  AssertConfig,
  UpsertSourceConfig,
  ConvertFormatConfig,
  AnalyzeWithAiConfig,
  GenerateTextConfig,
} from "./pipelineStepConfigs";

interface BasePipelineStep {
  id: string;
  pipelineId: string;
  position: number;
  createdAt: string;
  updatedAt: string;
  // HEL-412: the backend always serializes `enabled` (never omitted), but
  // this field stays `Option`-shaped on the wire type per the codebase's
  // spray-json Option-omission precedent — normalized to a real boolean
  // (`enabled ?? true`) at the service boundary in `pipelineService.ts`.
  enabled?: boolean;
  // HEL-908 task 3.4: mirrors the backend `PipelineStepProtocol.parentStepId`
  // (HEL-904/HEL-906) — `None`/absent for the pipeline's root step, otherwise
  // the id of the step this one is chained under. A step reached through its
  // parent's position-0 child is a TRUNK continuation; any other child is a
  // TAIL root (design.md decision 1). Never omitted by the backend for a
  // persisted step, but stays optional here since a freshly created
  // (not-yet-persisted) local `Step` may not have one yet.
  parentStepId?: string | null;
  // HEL-968 task 2.1/2.2: mirrors the backend `PipelineStepProtocol.rootId`
  // (HEL-913 task 7.6a) -- the id of the `PipelineRoot` this step's lane
  // originates from. Never omitted by the backend for a persisted step
  // (every `fromDomain` call site passes it), but stays optional here for
  // the same not-yet-persisted-local-step reason `parentStepId` does.
  rootId?: string | null;
}

export interface RenameStep extends BasePipelineStep {
  type: "rename";
  config: RenameConfig;
}
export interface FilterStep extends BasePipelineStep {
  type: "filter";
  config: FilterConfig;
}
export interface JoinStep extends BasePipelineStep {
  type: "join";
  config: JoinConfig;
}
export interface ComputeStep extends BasePipelineStep {
  type: "compute";
  config: ComputeConfig;
}
export interface GroupByStep extends BasePipelineStep {
  type: "groupby";
  config: GroupByConfig;
}
export interface CastStep extends BasePipelineStep {
  type: "cast";
  config: CastConfig;
}
export interface SelectStep extends BasePipelineStep {
  type: "select";
  config: SelectConfig;
}
export interface LimitStep extends BasePipelineStep {
  type: "limit";
  config: LimitConfig;
}
export interface SortStep extends BasePipelineStep {
  type: "sort";
  config: SortConfig;
}
export interface AggregateStep extends BasePipelineStep {
  type: "aggregate";
  config: AggregateConfig;
}
export interface SplitTextStep extends BasePipelineStep {
  type: "splittext";
  config: SplitTextConfig;
}
export interface ExtractHeadingsStep extends BasePipelineStep {
  type: "extractheadings";
  config: ExtractHeadingsConfig;
}
export interface ChunkByTokenCountStep extends BasePipelineStep {
  type: "chunkbytokencount";
  config: ChunkByTokenCountConfig;
}
export interface DateBucketStep extends BasePipelineStep {
  type: "datebucket";
  config: DateBucketConfig;
}
export interface PivotStep extends BasePipelineStep {
  type: "pivot";
  config: PivotConfig;
}
export interface WindowStep extends BasePipelineStep {
  type: "window";
  config: WindowConfig;
}
export interface UnpivotStep extends BasePipelineStep {
  type: "unpivot";
  config: UnpivotConfig;
}
export interface DedupeStep extends BasePipelineStep {
  type: "dedupe";
  config: DedupeConfig;
}
export interface FillNullStep extends BasePipelineStep {
  type: "fillnull";
  config: FillNullConfig;
}
export interface StringOpsStep extends BasePipelineStep {
  type: "stringops";
  config: StringOpsConfig;
}
export interface UnionStep extends BasePipelineStep {
  type: "union";
  config: UnionConfig;
}
export interface LookupStep extends BasePipelineStep {
  type: "lookup";
  config: LookupConfig;
}
export interface AssertStep extends BasePipelineStep {
  type: "assert";
  config: AssertConfig;
}
export interface UpsertSourceStep extends BasePipelineStep {
  type: "upsertsource";
  config: UpsertSourceConfig;
}
export interface ConvertFormatStep extends BasePipelineStep {
  type: "convertformat";
  config: ConvertFormatConfig;
}
export interface AnalyzeWithAiStep extends BasePipelineStep {
  type: "analyzewithai";
  config: AnalyzeWithAiConfig;
}
export interface GenerateTextStep extends BasePipelineStep {
  type: "generatetext";
  config: GenerateTextConfig;
}

export type PipelineStep =
  | RenameStep
  | FilterStep
  | JoinStep
  | ComputeStep
  | GroupByStep
  | CastStep
  | SelectStep
  | LimitStep
  | SortStep
  | AggregateStep
  | SplitTextStep
  | ExtractHeadingsStep
  | ChunkByTokenCountStep
  | DateBucketStep
  | PivotStep
  | WindowStep
  | UnpivotStep
  | DedupeStep
  | FillNullStep
  | StringOpsStep
  | UnionStep
  | LookupStep
  | AssertStep
  | UpsertSourceStep
  | ConvertFormatStep
  | AnalyzeWithAiStep
  | GenerateTextStep;

export type PipelineStepConfig =
  | RenameConfig
  | FilterConfig
  | JoinConfig
  | ComputeConfig
  | GroupByConfig
  | CastConfig
  | SelectConfig
  | LimitConfig
  | SortConfig
  | AggregateConfig
  | SplitTextConfig
  | ExtractHeadingsConfig
  | ChunkByTokenCountConfig
  | DateBucketConfig
  | PivotConfig
  | WindowConfig
  | UnpivotConfig
  | DedupeConfig
  | FillNullConfig
  | StringOpsConfig
  | UnionConfig
  | LookupConfig
  | AssertConfig
  | UpsertSourceConfig
  | ConvertFormatConfig
  | AnalyzeWithAiConfig
  | GenerateTextConfig;

export type PipelineStepKind = PipelineStep["type"];

// Compile-time proof that `PipelineStepKind` (derived from `PipelineStep`)
// actually admits the three new kinds -- a passing `typecheck` alone proves
// nothing here since a mistakenly-omitted union member would still typecheck
// as a narrower derived type.
type _AdmitsNewKinds = "convertformat" extends PipelineStepKind
  ? "analyzewithai" extends PipelineStepKind
    ? "generatetext" extends PipelineStepKind
      ? true
      : never
    : never
  : never;
const _admitsNewKinds: _AdmitsNewKinds = true;
void _admitsNewKinds;
