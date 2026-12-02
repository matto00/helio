package com.helio.api.protocols.pipelines

import com.helio.domain.json.CuratedDecode.{curatedDecodeError}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.model.PipelineStepKind
import com.helio.domain.{AggregateConfig, AnalyzeWithAiConfig, AssertConfig, CastConfig, ChunkByTokenCountConfig, ComputeConfig, ConvertFormatConfig, DateBucketConfig, DedupeConfig, ExtractHeadingsConfig, FillNullConfig, FilterConfig, GenerateTextConfig, GroupByConfig, JoinConfig, LimitConfig, LookupConfig, PivotConfig, RenameConfig, SelectConfig, SortConfig, SplitTextConfig, StringOpsConfig, UnionConfig, UnpivotConfig, UpsertSourceConfig, WindowConfig}
import spray.json._

// ── Pipeline analyze API types (extracted from PipelineProtocol.scala per
// HEL-221 design.md decision 8 — behavior-preserving file split, same package
// so no import-site changes are needed elsewhere) ───────────────────────────
//
// After CS2c-3a the analyze response carries the same discriminated-union
// shape as the step CRUD response: `type` discriminator + typed `config`
// object. The frontend's `AnalyzeStepResult` narrows directly off `type`.

/** HEL-904: moved here from the retired `DataTypeProtocol` (this is the only surviving consumer
 *  in this package — the analyze-step response shapes below need it in scope with no import,
 *  since it's the same package). Unrelated to a source's own inferred-schema concept, which now
 *  lives in `protocols.sources.InferredSchemaResponse`/`InferredFieldResponse`. */
final case class SchemaFieldResponse(name: String, `type`: String)

/** Common shape mirrored by every per-subtype analyze response. */
sealed trait AnalyzeStepResponse {
  def id: String
  def position: Int
  def inputSchema: Vector[SchemaFieldResponse]
  def outputSchema: Vector[SchemaFieldResponse]
  def validationError: Option[String]
  def `type`: String
}

final case class RenameAnalyzeStepResponse(
    id: String, position: Int, config: RenameConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Rename }

final case class FilterAnalyzeStepResponse(
    id: String, position: Int, config: FilterConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Filter }

final case class JoinAnalyzeStepResponse(
    id: String, position: Int, config: JoinConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Join }

final case class ComputeAnalyzeStepResponse(
    id: String, position: Int, config: ComputeConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Compute }

final case class GroupByAnalyzeStepResponse(
    id: String, position: Int, config: GroupByConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.GroupBy }

final case class CastAnalyzeStepResponse(
    id: String, position: Int, config: CastConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Cast }

final case class SelectAnalyzeStepResponse(
    id: String, position: Int, config: SelectConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Select }

final case class LimitAnalyzeStepResponse(
    id: String, position: Int, config: LimitConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Limit }

final case class SortAnalyzeStepResponse(
    id: String, position: Int, config: SortConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Sort }

final case class AggregateAnalyzeStepResponse(
    id: String, position: Int, config: AggregateConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Aggregate }

final case class SplitTextAnalyzeStepResponse(
    id: String, position: Int, config: SplitTextConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.SplitText }

final case class ExtractHeadingsAnalyzeStepResponse(
    id: String, position: Int, config: ExtractHeadingsConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.ExtractHeadings }

final case class ChunkByTokenCountAnalyzeStepResponse(
    id: String, position: Int, config: ChunkByTokenCountConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.ChunkByTokenCount }

final case class DateBucketAnalyzeStepResponse(
    id: String, position: Int, config: DateBucketConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.DateBucket }

final case class PivotAnalyzeStepResponse(
    id: String, position: Int, config: PivotConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Pivot }

final case class WindowAnalyzeStepResponse(
    id: String, position: Int, config: WindowConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Window }

final case class UnpivotAnalyzeStepResponse(
    id: String, position: Int, config: UnpivotConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Unpivot }

final case class DedupeAnalyzeStepResponse(
    id: String, position: Int, config: DedupeConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Dedupe }

final case class FillNullAnalyzeStepResponse(
    id: String, position: Int, config: FillNullConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.FillNull }

final case class StringOpsAnalyzeStepResponse(
    id: String, position: Int, config: StringOpsConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.StringOps }

final case class UnionAnalyzeStepResponse(
    id: String, position: Int, config: UnionConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Union }

final case class LookupAnalyzeStepResponse(
    id: String, position: Int, config: LookupConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Lookup }

final case class AssertAnalyzeStepResponse(
    id: String, position: Int, config: AssertConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.Assert }

/** HEL-1100 (design.md D8): analyze response for `upsertsource` -- a pass-through step
 *  (`outputSchema == inputSchema`), same shape as every other kind's analyze response. */
final case class UpsertSourceAnalyzeStepResponse(
    id: String, position: Int, config: UpsertSourceConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.UpsertSource }

/** HEL-1105 (design.md D6): analyze response for `convertformat` -- a 1:1 transform, same shape
 *  as every other kind's analyze response. */
final case class ConvertFormatAnalyzeStepResponse(
    id: String, position: Int, config: ConvertFormatConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.ConvertFormat }

/** HEL-1106 (design.md D7): analyze response for `analyzewithai` -- output = input schema plus
 *  the declared columns IN DECLARED ORDER, same shape as every other kind's analyze response. */
final case class AnalyzeWithAiAnalyzeStepResponse(
    id: String, position: Int, config: AnalyzeWithAiConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.AnalyzeWithAi }

/** HEL-1107 (design.md D6): analyze response for `generatetext` -- output = input schema with
 *  `outputField` set/added as `string-body`, same shape as every other kind's analyze response. */
final case class GenerateTextAnalyzeStepResponse(
    id: String, position: Int, config: GenerateTextConfig,
    inputSchema: Vector[SchemaFieldResponse], outputSchema: Vector[SchemaFieldResponse],
    validationError: Option[String]
) extends AnalyzeStepResponse { def `type`: String = PipelineStepKind.GenerateText }


final case class TypeChangedColumnResponse(name: String, previousType: String, currentType: String)

final case class SourceSchemaDriftResponse(
    addedColumns:       Vector[SchemaFieldResponse],
    removedColumns:     Vector[SchemaFieldResponse],
    typeChangedColumns: Vector[TypeChangedColumnResponse]
)

/** HEL-913 task 7.2c (`pipeline-analyze-api` spec delta): "the response SHALL carry one
 *  source-schema entry per root, keyed by root id." Replaces the retired singular
 *  `sourceDataSourceName`/`sourceSchema` pair outright (decision 11, no dual-read path) --
 *  mirrors `PipelineRootSummaryResponse`'s own per-root shape used by `PipelineSummaryResponse
 *  .roots`. */
final case class RootSourceSchemaResponse(
    rootId:         String,
    dataSourceName: String,
    sourceSchema:   Vector[SchemaFieldResponse]
)

/** HEL-1092: mirrors `PipelineCostEstimator.CostReason` on the wire. `stepId` is omitted (not
 *  `null`) when the reason is pipeline-level rather than step-specific. */
final case class CostReasonResponse(
    code:   String,
    detail: String,
    stepId: Option[String] = None
)

/** HEL-1092: mirrors `PipelineCostEstimator.CostVerdict` on the wire. Always present (never
 *  `Option`) on the non-concise `analyze` response -- design.md D6. `autoRunnable` is true iff
 *  `reasons` is empty; `estimatedRows` is omitted when no estimate was available.
 *
 *  `canRun` (HEL-1096 design.md D1, HEL-1266 D1-D3): true iff the REQUESTING user is the
 *  pipeline's owner or holds an editor grant on it -- the same check `POST /api/pipelines/:id/run`
 *  enforces -- AND no enabled step carries a `validationError` (each such step adds a
 *  `step-config-invalid` reason (`PipelineAnalyzeService.StepConfigInvalidCode`) naming it and
 *  clears `autoRunnable` too; a permission denial carries no reason code). Otherwise set
 *  regardless of `autoRunnable`; the pipeline-detail page only renders the "Run to update"
 *  control when BOTH `autoRunnable` is false and `canRun` is true, per the
 *  `run-to-update-affordance` spec. */
final case class CostVerdictResponse(
    autoRunnable:  Boolean,
    estimatedRows: Option[Long] = None,
    stepCount:     Int,
    reasons:       Vector[CostReasonResponse],
    canRun:        Boolean
)

/** HEL-1235: one schema-only, NON-BLOCKING analyze finding (`AnalyzeSchemaWarnings`). `code` is
 *  `field-not-in-input-schema`, `join-key-type-mismatch`, `join-column-renamed`,
 *  `numeric-op-on-text-field` (HEL-1403), `text-function-on-numeric-field` or
 *  `literal-type-mismatch` (HEL-1455) or `invalid-filter-config` (HEL-1766); `stepId` is the step it is about (the client step id for a
 *  proposal). Never feeds `validationError`, `costVerdict` or the auto-run gate, and is unrelated
 *  to `propose_pipeline`'s `warnings: string[]` and to run warnings. Always present (possibly
 *  empty) on the full and proposal responses. */
final case class AnalyzeWarningResponse(stepId: String, code: String, message: String)

/** `sourceSchemaDrift` (HEL-462) is computed at analyze time and is absent
 *  when there is no baseline yet — i.e. the pipeline has never run
 *  successfully — or the current source schema matches the baseline exactly.
 *  spray-json omits `None` on the wire. `sourceSchemaDrift` itself remains scoped to the
 *  pipeline's PRIMARY (lowest-positioned) root's schema (HEL-913 task 7.2c) -- the 7.2c
 *  delta names only the source-schema-per-root SHALL, not a per-root drift baseline; a
 *  multi-root drift model is not this ticket's scope.
 *
 *  `costVerdict` (HEL-1092) is always present on this response -- unlike every other optional
 *  field here, it is NOT an `Option`, since deny-by-default means every pipeline has a verdict.
 *  Never populated on `PipelineAnalyzeConciseResponse` or the proposal-mode analyze response
 *  (design.md D6, ticket non-goals).
 *
 *  `callerRole` (HEL-1648) is the caller's PERMISSION on this pipeline -- `owner`, `editor` or `viewer` -- and
 *  nothing else: unlike `costVerdict.canRun` it does not go false when a step is invalid. The client uses it to
 *  decide whether a shared pipeline's sources may be sampled. Required; full response only. */
final case class PipelineAnalyzeResponse(
    id:                String,
    name:              String,
    sourceSchemas:     Vector[RootSourceSchemaResponse],
    steps:             Vector[AnalyzeStepResponse],
    sourceSchemaDrift: Option[SourceSchemaDriftResponse] = None,
    costVerdict:       CostVerdictResponse,
    warnings:          Vector[AnalyzeWarningResponse] = Vector.empty,
    callerRole:        String
)

/** HEL-914 task 6.4/D6: `GET /pipelines/:id/analyze?concise=true`'s opt-in per-node
 *  `{path, op, validationError}` shape — the default (concise absent/false) response is
 *  BYTE-IDENTICAL `PipelineAnalyzeResponse` above; this is a wholly separate response type,
 *  never a partial view of it. `path` is the runtime graph path (`root:<rootId> > s1 > s4`,
 *  design.md D5/R5), built by the ONE shared `RuntimeGraphPath` implementation
 *  `InProcessPipelineEngine` itself uses for lane-path error reporting -- never a second
 *  formatter. `validationError` is OMITTED on the wire when absent (spray-json's built-in
 *  `Option` handling), not written as `null`, matching every other optional-field convention
 *  in this file family. */
/** `warnings` (HEL-1235) holds this node's warning MESSAGES only, omitted when none. */
final case class ConciseAnalyzeNode(
    path:            String,
    op:              String,
    validationError: Option[String] = None,
    warnings:        Option[Vector[String]] = None
)
final case class PipelineAnalyzeConciseResponse(nodes: Vector[ConciseAnalyzeNode])

/** HEL-914 task 6.6/D6: the compact per-node shape `WorkspaceContextPipeline`'s lane tree and
 *  `PipelineService.laneTree` both use -- id, parent id, originating root id, op kind, and the
 *  ids of Outputs bound to it. No configs, no schemas, no sample rows (design.md D6). `rootId`
 *  is derived from the SAME `RuntimeGraphPath` builder every other runtime-graph-path consumer
 *  uses (design.md D5's "exactly one implementation"), never a second root-resolution walk. On
 *  this file (not `WorkspaceContextProtocol`) because `PipelineService.laneTree` -- which has no
 *  dependency on the workspace package -- is what constructs it. */
final case class PipelineLaneTreeNode(
    id: String,
    parentId: Option[String],
    rootId: String,
    op: String,
    outputIds: Vector[String]
)

object PipelineAnalyzeConciseResponse {

  /** HEL-914 task 6.5/D6: AC3's "MCP result cap" never existed anywhere in this codebase (design.md
   *  Ground truth) -- this is the named constant that introduces one, so concise mode can be
   *  asserted against something real rather than a cap that was only ever implied by the ticket's
   *  own wording. Chosen so a 12-node/40-column/2-root graph's CONCISE response fits comfortably
   *  under it while the SAME graph's FULL response (per-step input/output schema, config, and
   *  every column of every node) does not -- both directions are asserted by
   *  `PipelineAnalyzeConciseByteBudgetSpec`, not just the first; a budget generous enough that
   *  both modes pass would prove nothing. */
  val ByteBudget: Int = 8192
}

/** `PipelineAnalyzeProtocol extends PipelineStepProtocol` for the typed
 *  per-step `*Config` formatters — same dependency the analyze types needed
 *  when they lived in `PipelineProtocol`. `SchemaFieldResponse` (HEL-904:
 *  moved into THIS file, formerly `DataTypeProtocol`) is formatted directly
 *  below rather than via a mixin, now that its only consumer is local. */
trait PipelineAnalyzeProtocol
    extends SprayJsonSupport
    with DefaultJsonProtocol
    with PipelineStepProtocol {

  implicit val schemaFieldResponseFormat: RootJsonFormat[SchemaFieldResponse] = jsonFormat2(SchemaFieldResponse.apply)

  private val renameAnalyzeFormat: RootJsonFormat[RenameAnalyzeStepResponse]       = jsonFormat6(RenameAnalyzeStepResponse.apply)
  private val filterAnalyzeFormat: RootJsonFormat[FilterAnalyzeStepResponse]       = jsonFormat6(FilterAnalyzeStepResponse.apply)
  private val joinAnalyzeFormat: RootJsonFormat[JoinAnalyzeStepResponse]           = jsonFormat6(JoinAnalyzeStepResponse.apply)
  private val computeAnalyzeFormat: RootJsonFormat[ComputeAnalyzeStepResponse]     = jsonFormat6(ComputeAnalyzeStepResponse.apply)
  private val groupByAnalyzeFormat: RootJsonFormat[GroupByAnalyzeStepResponse]     = jsonFormat6(GroupByAnalyzeStepResponse.apply)
  private val castAnalyzeFormat: RootJsonFormat[CastAnalyzeStepResponse]           = jsonFormat6(CastAnalyzeStepResponse.apply)
  private val selectAnalyzeFormat: RootJsonFormat[SelectAnalyzeStepResponse]       = jsonFormat6(SelectAnalyzeStepResponse.apply)
  private val limitAnalyzeFormat: RootJsonFormat[LimitAnalyzeStepResponse]         = jsonFormat6(LimitAnalyzeStepResponse.apply)
  private val sortAnalyzeFormat: RootJsonFormat[SortAnalyzeStepResponse]           = jsonFormat6(SortAnalyzeStepResponse.apply)
  private val aggregateAnalyzeFormat: RootJsonFormat[AggregateAnalyzeStepResponse] = jsonFormat6(AggregateAnalyzeStepResponse.apply)
  private val splitTextAnalyzeFormat: RootJsonFormat[SplitTextAnalyzeStepResponse] = jsonFormat6(SplitTextAnalyzeStepResponse.apply)
  private val extractHeadingsAnalyzeFormat: RootJsonFormat[ExtractHeadingsAnalyzeStepResponse] = jsonFormat6(ExtractHeadingsAnalyzeStepResponse.apply)
  private val chunkByTokenCountAnalyzeFormat: RootJsonFormat[ChunkByTokenCountAnalyzeStepResponse] = jsonFormat6(ChunkByTokenCountAnalyzeStepResponse.apply)
  private val dateBucketAnalyzeFormat: RootJsonFormat[DateBucketAnalyzeStepResponse] = jsonFormat6(DateBucketAnalyzeStepResponse.apply)
  private val pivotAnalyzeFormat: RootJsonFormat[PivotAnalyzeStepResponse] = jsonFormat6(PivotAnalyzeStepResponse.apply)
  private val windowAnalyzeFormat: RootJsonFormat[WindowAnalyzeStepResponse] = jsonFormat6(WindowAnalyzeStepResponse.apply)
  private val unpivotAnalyzeFormat: RootJsonFormat[UnpivotAnalyzeStepResponse] = jsonFormat6(UnpivotAnalyzeStepResponse.apply)
  private val dedupeAnalyzeFormat: RootJsonFormat[DedupeAnalyzeStepResponse] = jsonFormat6(DedupeAnalyzeStepResponse.apply)
  private val fillNullAnalyzeFormat: RootJsonFormat[FillNullAnalyzeStepResponse] = jsonFormat6(FillNullAnalyzeStepResponse.apply)
  private val stringOpsAnalyzeFormat: RootJsonFormat[StringOpsAnalyzeStepResponse] = jsonFormat6(StringOpsAnalyzeStepResponse.apply)
  private val unionAnalyzeFormat: RootJsonFormat[UnionAnalyzeStepResponse] = jsonFormat6(UnionAnalyzeStepResponse.apply)
  private val lookupAnalyzeFormat: RootJsonFormat[LookupAnalyzeStepResponse] = jsonFormat6(LookupAnalyzeStepResponse.apply)
  private val assertAnalyzeFormat: RootJsonFormat[AssertAnalyzeStepResponse] = jsonFormat6(AssertAnalyzeStepResponse.apply)
  // `upsertSourceConfigFormat` is already an inherited implicit from `PipelineStepProtocol`.
  private val upsertSourceAnalyzeFormat: RootJsonFormat[UpsertSourceAnalyzeStepResponse] = jsonFormat6(UpsertSourceAnalyzeStepResponse.apply)
  private val convertFormatAnalyzeFormat: RootJsonFormat[ConvertFormatAnalyzeStepResponse] = jsonFormat6(ConvertFormatAnalyzeStepResponse.apply)
  // `analyzeWithAiConfigFormat` is already an inherited implicit from `PipelineStepProtocol`.
  private val analyzeWithAiAnalyzeFormat: RootJsonFormat[AnalyzeWithAiAnalyzeStepResponse] = jsonFormat6(AnalyzeWithAiAnalyzeStepResponse.apply)
  // `generateTextConfigFormat` is already an inherited implicit from `PipelineStepProtocol`.
  private val generateTextAnalyzeFormat: RootJsonFormat[GenerateTextAnalyzeStepResponse] = jsonFormat6(GenerateTextAnalyzeStepResponse.apply)

  implicit object analyzeStepResponseFormat extends RootJsonFormat[AnalyzeStepResponse] {
    override def write(s: AnalyzeStepResponse): JsValue = {
      val inner = s match {
        case r: RenameAnalyzeStepResponse    => renameAnalyzeFormat.write(r).asJsObject
        case f: FilterAnalyzeStepResponse    => filterAnalyzeFormat.write(f).asJsObject
        case j: JoinAnalyzeStepResponse      => joinAnalyzeFormat.write(j).asJsObject
        case c: ComputeAnalyzeStepResponse   => computeAnalyzeFormat.write(c).asJsObject
        case g: GroupByAnalyzeStepResponse   => groupByAnalyzeFormat.write(g).asJsObject
        case c: CastAnalyzeStepResponse      => castAnalyzeFormat.write(c).asJsObject
        case s: SelectAnalyzeStepResponse    => selectAnalyzeFormat.write(s).asJsObject
        case l: LimitAnalyzeStepResponse     => limitAnalyzeFormat.write(l).asJsObject
        case s: SortAnalyzeStepResponse      => sortAnalyzeFormat.write(s).asJsObject
        case a: AggregateAnalyzeStepResponse => aggregateAnalyzeFormat.write(a).asJsObject
        case t: SplitTextAnalyzeStepResponse => splitTextAnalyzeFormat.write(t).asJsObject
        case e: ExtractHeadingsAnalyzeStepResponse => extractHeadingsAnalyzeFormat.write(e).asJsObject
        case k: ChunkByTokenCountAnalyzeStepResponse => chunkByTokenCountAnalyzeFormat.write(k).asJsObject
        case d: DateBucketAnalyzeStepResponse => dateBucketAnalyzeFormat.write(d).asJsObject
        case p: PivotAnalyzeStepResponse => pivotAnalyzeFormat.write(p).asJsObject
        case w: WindowAnalyzeStepResponse => windowAnalyzeFormat.write(w).asJsObject
        case u: UnpivotAnalyzeStepResponse => unpivotAnalyzeFormat.write(u).asJsObject
        case d: DedupeAnalyzeStepResponse => dedupeAnalyzeFormat.write(d).asJsObject
        case n: FillNullAnalyzeStepResponse => fillNullAnalyzeFormat.write(n).asJsObject
        case o: StringOpsAnalyzeStepResponse => stringOpsAnalyzeFormat.write(o).asJsObject
        case u: UnionAnalyzeStepResponse => unionAnalyzeFormat.write(u).asJsObject
        case l: LookupAnalyzeStepResponse => lookupAnalyzeFormat.write(l).asJsObject
        case a: AssertAnalyzeStepResponse => assertAnalyzeFormat.write(a).asJsObject
        case u: UpsertSourceAnalyzeStepResponse => upsertSourceAnalyzeFormat.write(u).asJsObject
        case c: ConvertFormatAnalyzeStepResponse => convertFormatAnalyzeFormat.write(c).asJsObject
        case a: AnalyzeWithAiAnalyzeStepResponse => analyzeWithAiAnalyzeFormat.write(a).asJsObject
        case g: GenerateTextAnalyzeStepResponse => generateTextAnalyzeFormat.write(g).asJsObject
      }
      JsObject(inner.fields + ("type" -> JsString(s.`type`)))
    }
    override def read(json: JsValue): AnalyzeStepResponse =
      json.asJsObject.fields.get("type") match {
        case Some(JsString(PipelineStepKind.Rename))    => renameAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Filter))    => filterAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Join))      => joinAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Compute))   => computeAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.GroupBy))   => groupByAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Cast))      => castAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Select))    => selectAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Limit))     => limitAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Sort))      => sortAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Aggregate)) => aggregateAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.SplitText)) => splitTextAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.ExtractHeadings)) => extractHeadingsAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.ChunkByTokenCount)) => chunkByTokenCountAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.DateBucket)) => dateBucketAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Pivot))      => pivotAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Window))     => windowAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Unpivot))    => unpivotAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Dedupe))     => dedupeAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.FillNull))   => fillNullAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.StringOps))  => stringOpsAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Union))      => unionAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Lookup))     => lookupAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.Assert))     => assertAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.UpsertSource)) => upsertSourceAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.ConvertFormat)) => convertFormatAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.AnalyzeWithAi)) => analyzeWithAiAnalyzeFormat.read(json)
        case Some(JsString(PipelineStepKind.GenerateText)) => generateTextAnalyzeFormat.read(json)
        case Some(other)                                => curatedDecodeError("Unknown analyze step type")
        case None                                       => curatedDecodeError("Missing 'type' discriminator on analyze step")
      }
  }

  implicit val typeChangedColumnResponseFormat: RootJsonFormat[TypeChangedColumnResponse] = jsonFormat3(TypeChangedColumnResponse.apply)
  implicit val sourceSchemaDriftResponseFormat: RootJsonFormat[SourceSchemaDriftResponse] = jsonFormat3(SourceSchemaDriftResponse.apply)

  implicit val rootSourceSchemaResponseFormat: RootJsonFormat[RootSourceSchemaResponse] = jsonFormat3(RootSourceSchemaResponse.apply)

  implicit val costReasonResponseFormat: RootJsonFormat[CostReasonResponse] = jsonFormat3(CostReasonResponse.apply)
  implicit val costVerdictResponseFormat: RootJsonFormat[CostVerdictResponse] = jsonFormat5(CostVerdictResponse.apply)

  implicit val analyzeWarningResponseFormat: RootJsonFormat[AnalyzeWarningResponse] = jsonFormat3(AnalyzeWarningResponse.apply)
  implicit val pipelineAnalyzeResponseFormat: RootJsonFormat[PipelineAnalyzeResponse] = jsonFormat8(PipelineAnalyzeResponse.apply)

  implicit val conciseAnalyzeNodeFormat: RootJsonFormat[ConciseAnalyzeNode] = jsonFormat4(ConciseAnalyzeNode.apply)
  implicit val pipelineAnalyzeConciseResponseFormat: RootJsonFormat[PipelineAnalyzeConciseResponse] =
    jsonFormat1(PipelineAnalyzeConciseResponse.apply)

  implicit val pipelineLaneTreeNodeFormat: RootJsonFormat[PipelineLaneTreeNode] = jsonFormat5(PipelineLaneTreeNode.apply)
}
