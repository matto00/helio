package com.helio.domain.model

import com.helio.domain.steps._

// HEL-1983: `object PipelineStepKind`, moved verbatim from `PipelineStep.scala` (same package: no import-site change).
// `PipelineStep.Registry` stays in `PipelineStep.scala` (read as text by the frontend `stepNarrowing.upsertSource` test).

/** The pipeline step discriminator strings. Constants here are exported by
 *  each step file (as `<Kind>Step.Kind`); [[All]] is derived from the
 *  registry so this allow-list cannot drift from the registered kinds. It is
 *  not the only list: the sites described on [[All]] enumerate kinds by hand. */
object PipelineStepKind {
  val Rename: String    = RenameStep.Kind
  val Filter: String    = FilterStep.Kind
  val Join: String      = JoinStep.Kind
  val Compute: String   = ComputeStep.Kind
  val GroupBy: String   = GroupByStep.Kind
  val Cast: String      = CastStep.Kind
  val Select: String    = SelectStep.Kind
  val Limit: String     = LimitStep.Kind
  val Sort: String      = SortStep.Kind
  val Aggregate: String = AggregateStep.Kind
  val SplitText: String = SplitTextStep.Kind
  val ExtractHeadings: String = ExtractHeadingsStep.Kind
  val ChunkByTokenCount: String = ChunkByTokenCountStep.Kind
  val DateBucket: String = DateBucketStep.Kind
  val Pivot: String      = PivotStep.Kind
  val Window: String     = WindowStep.Kind
  val Unpivot: String    = UnpivotStep.Kind
  val Dedupe: String     = DedupeStep.Kind
  val FillNull: String   = FillNullStep.Kind
  val StringOps: String  = StringOpsStep.Kind
  val Union: String      = UnionStep.Kind
  val Lookup: String     = LookupStep.Kind
  val Assert: String     = AssertStep.Kind
  val UpsertSource: String = UpsertSourceStep.Kind
  val ConvertFormat: String = ConvertFormatStep.Kind
  val AnalyzeWithAi: String = AnalyzeWithAiStep.Kind
  val GenerateText: String = GenerateTextStep.Kind

  /** Registry-derived allow-list: the source of truth for [[parseKind]] and
   *  for the `PipelineStepKind.All.contains` step-type checks in
   *  `PipelineService` and `PipelineProposalService` (these replaced the old
   *  hand-kept `AllowedOps` set). Adding a kind also requires hand-enumerating
   *  further sites, e.g.:
   *   - protocol / codec: `PipelineStepConfigCodec.encodeConfig`,
   *     `PipelineStepProtocol`, `PipelineAnalyzeProtocol`, and
   *     `PipelineServiceSupport.toAnalyzeStepResponse`;
   *   - engine (apply/infer parity: a kind's `evaluate` in its step file and
   *     its schema inference must read the same config shape):
   *     `StepSchemaInference` and the `*SchemaInference` objects it dispatches
   *     to, `AnalyzeSchemaWarnings`, `StepConfigValidation`,
   *     `PipelineCostEstimator`;
   *   - persistence / services: `PipelineStepRepository`'s row mapping,
   *     `PatchSetPreviewProjectionSteps`, `PipelineStepCatalogService`, and
   *     the type aliases in the `com.helio.domain` package object;
   *   - the `pipeline_steps_op_check` CHECK constraint, via a migration that
   *     drops and re-adds it (latest: V107);
   *   - frontend `features/pipelines`: `types/pipelineStep.ts`,
   *     `state/stepNarrowing.ts`, `hooks/useStepCardState.ts`, the
   *     `ui/StepOpEditor.tsx` dispatch that `StepCard` renders, and a
   *     `ui/stepConfigs/<Op>Config.tsx` component;
   *   - helio-mcp tool descriptions (`src/tools/write.ts`, `src/tools/read.ts`).
   *  That list is a dated snapshot (2026-10-09): re-derive from the tree, e.g.
   *  `git grep -l -i datebucket -- backend/src/main frontend/src helio-mcp/src ':!*.test.*'`
   *  (it lists candidates, including callers such as shapes; it is not a
   *  completeness check). Registry-driven tests catch some missed sites at
   *  test time: `PipelineStepSpec` (pins this set to a literal list),
   *  `PipelineStepRepositorySpec` (inserts and decodes a row of every kind,
   *  so the CHECK constraint and row mapping), `PipelineAnalyzeServiceGroupByCoverageSpec`
   *  (an `inferOutputSchema` branch per kind), `PipelineCostEstimatorSpec`,
   *  `PipelineStepCatalogServiceSpec`, `PipelineStepSecondSourceGuardSpec`,
   *  `PatchSetPreviewProjectionStepsRegistryGuardSpec` (a patch-set preview projection arm per kind),
   *  and the frontend `stepNarrowing.test.ts` (a `STEP_ICONS` entry per
   *  authorable kind). Re-derive that list with
   *  `git grep -l 'PipelineStep.Registry\|PipelineStepKind.All' -- backend/src/test frontend/src helio-mcp/src`.
   *  A site none of them exercises (e.g. the helio-mcp tool descriptions)
   *  is checked by nothing. */
  def All: Set[String] = PipelineStep.Registry.keySet

  /** HEL-1639 D3/D4: the kinds an assistant (or any proposal author) may name -- every registered kind whose
   *  companion is `authorable` (excludes the legacy `groupby`). Derived from the registry, never a second list. */
  def Authorable: Set[String] = PipelineStep.Registry.collect { case (kind, c) if c.authorable => kind }.toSet

  def parseKind(s: String): Either[String, String] =
    if (All.contains(s)) Right(s)
    else Left(s"Unknown step op: '$s'. Valid values: ${All.toSeq.sorted.mkString(", ")}")
}
