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

export interface SchemaField {
  name: string;
  type: string;
}

interface BaseAnalyzeStep {
  id: string;
  position: number;
  inputSchema: SchemaField[];
  outputSchema: SchemaField[];
  validationError?: string;
}

export interface RenameAnalyzeStep extends BaseAnalyzeStep {
  type: "rename";
  config: RenameConfig;
}
export interface FilterAnalyzeStep extends BaseAnalyzeStep {
  type: "filter";
  config: FilterConfig;
}
export interface JoinAnalyzeStep extends BaseAnalyzeStep {
  type: "join";
  config: JoinConfig;
}
export interface ComputeAnalyzeStep extends BaseAnalyzeStep {
  type: "compute";
  config: ComputeConfig;
}
export interface GroupByAnalyzeStep extends BaseAnalyzeStep {
  type: "groupby";
  config: GroupByConfig;
}
export interface CastAnalyzeStep extends BaseAnalyzeStep {
  type: "cast";
  config: CastConfig;
}
export interface SelectAnalyzeStep extends BaseAnalyzeStep {
  type: "select";
  config: SelectConfig;
}
export interface LimitAnalyzeStep extends BaseAnalyzeStep {
  type: "limit";
  config: LimitConfig;
}
export interface SortAnalyzeStep extends BaseAnalyzeStep {
  type: "sort";
  config: SortConfig;
}
export interface AggregateAnalyzeStep extends BaseAnalyzeStep {
  type: "aggregate";
  config: AggregateConfig;
}
export interface SplitTextAnalyzeStep extends BaseAnalyzeStep {
  type: "splittext";
  config: SplitTextConfig;
}
export interface ExtractHeadingsAnalyzeStep extends BaseAnalyzeStep {
  type: "extractheadings";
  config: ExtractHeadingsConfig;
}
export interface ChunkByTokenCountAnalyzeStep extends BaseAnalyzeStep {
  type: "chunkbytokencount";
  config: ChunkByTokenCountConfig;
}
export interface DateBucketAnalyzeStep extends BaseAnalyzeStep {
  type: "datebucket";
  config: DateBucketConfig;
}
export interface PivotAnalyzeStep extends BaseAnalyzeStep {
  type: "pivot";
  config: PivotConfig;
}
export interface WindowAnalyzeStep extends BaseAnalyzeStep {
  type: "window";
  config: WindowConfig;
}
export interface UnpivotAnalyzeStep extends BaseAnalyzeStep {
  type: "unpivot";
  config: UnpivotConfig;
}
export interface DedupeAnalyzeStep extends BaseAnalyzeStep {
  type: "dedupe";
  config: DedupeConfig;
}
export interface FillNullAnalyzeStep extends BaseAnalyzeStep {
  type: "fillnull";
  config: FillNullConfig;
}
export interface StringOpsAnalyzeStep extends BaseAnalyzeStep {
  type: "stringops";
  config: StringOpsConfig;
}
export interface UnionAnalyzeStep extends BaseAnalyzeStep {
  type: "union";
  config: UnionConfig;
}
export interface LookupAnalyzeStep extends BaseAnalyzeStep {
  type: "lookup";
  config: LookupConfig;
}
export interface AssertAnalyzeStep extends BaseAnalyzeStep {
  type: "assert";
  config: AssertConfig;
}
export interface UpsertSourceAnalyzeStep extends BaseAnalyzeStep {
  type: "upsertsource";
  config: UpsertSourceConfig;
}
export interface ConvertFormatAnalyzeStep extends BaseAnalyzeStep {
  type: "convertformat";
  config: ConvertFormatConfig;
}
export interface AnalyzeWithAiAnalyzeStep extends BaseAnalyzeStep {
  type: "analyzewithai";
  config: AnalyzeWithAiConfig;
}
export interface GenerateTextAnalyzeStep extends BaseAnalyzeStep {
  type: "generatetext";
  config: GenerateTextConfig;
}

export type AnalyzeStepResult =
  | RenameAnalyzeStep
  | FilterAnalyzeStep
  | JoinAnalyzeStep
  | ComputeAnalyzeStep
  | GroupByAnalyzeStep
  | CastAnalyzeStep
  | SelectAnalyzeStep
  | LimitAnalyzeStep
  | SortAnalyzeStep
  | AggregateAnalyzeStep
  | SplitTextAnalyzeStep
  | ExtractHeadingsAnalyzeStep
  | ChunkByTokenCountAnalyzeStep
  | DateBucketAnalyzeStep
  | PivotAnalyzeStep
  | WindowAnalyzeStep
  | UnpivotAnalyzeStep
  | DedupeAnalyzeStep
  | FillNullAnalyzeStep
  | StringOpsAnalyzeStep
  | UnionAnalyzeStep
  | LookupAnalyzeStep
  | AssertAnalyzeStep
  | UpsertSourceAnalyzeStep
  | ConvertFormatAnalyzeStep
  | AnalyzeWithAiAnalyzeStep
  | GenerateTextAnalyzeStep;
