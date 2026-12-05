package com.helio.api.protocols.pipelines

import com.helio.domain.json.CuratedDecode.{curatedDecodeError}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain._
import com.helio.domain.model._
import spray.json._

//
// Wire shape is a discriminated union on `type` with a typed `config` object
// per subtype. Per-config JSON formats are owned by each step module under
// [[com.helio.domain.steps]] and re-exported from `com.helio.domain` via the
// package object; this file only adds the per-subtype response wrappers and
// the union-format dispatch.

/** Create request — the `type` discriminator selects which subtype's config
 *  shape `config` must conform to. `position` is an OPTIONAL whole-pipeline
 *  execution-order index when NO `rootId` is given (HEL-410; semantics updated HEL-904 for the trunk/tail
 *  step-tree model): absent means trunk continuation (spliced onto the current
 *  trunk-last step as its sole new child, persisted `position = 0` — not the
 *  old MAX(position)+1 whole-pipeline append value); present means the index
 *  is translated to a splice anchor, validated at the service layer as
 *  `0 <= position <= count`. With `rootId` it is instead an index into THAT root's trunk (see
 *  `rootId` below). `enabled` (HEL-412) is OPTIONAL and defaults to
 *  `true` (created enabled) when absent.
 *
 *  `parentStepId` (HEL-906 cycle 7, task 3.2) is OPTIONAL: an explicit real persisted step id
 *  to splice the new step in directly after -- an alternative to `position` that can express
 *  placements `position` (a whole-pipeline slot index) cannot, most notably branching a NEW
 *  tail off any existing node. When present, takes precedence over `position` (validated to
 *  belong to this pipeline at the service layer; an unrelated/nonexistent id is a 422, nothing
 *  persisted). `None` with `position` also absent keeps the pre-existing trunk-append default.
 *
 *  `attachAsTail` (HEL-908, branch-attach primitive) is OPTIONAL and only meaningful alongside
 *  `parentStepId`: when `true`, the new step is attached as a genuine NEW sibling of
 *  `parentStepId`'s existing children (a `position >= 1` tail root) WITHOUT reparenting any of
 *  them -- the counterpart to the default (`false`/absent) splice behavior, which inserts the
 *  new step directly after the anchor and reparents everything the anchor used to own onto it
 *  (see `PipelineStepRepository.spliceInsertAtInternal` vs. `attachTailInternal`). Absent/false
 *  preserves the exact pre-existing splice semantics for every other caller. */
/** `rootId` (HEL-913 task 7.3b, R13's sibling for the per-step add-step endpoint): names WHICH
 *  root a PARENTLESS new step attaches to -- an alternative anchor to `parentStepId`, exactly one
 *  of the two may be present. With more than one root and BOTH absent, which root's trunk to
 *  extend is ambiguous -- a named `BadRequest`, never a silent default to the pipeline's
 *  first/lowest-positioned root; naming both is also a named `BadRequest` (a step with a parent
 *  already has an implicit root). A `rootId` naming a root of ANOTHER pipeline (or no root at all)
 *  is a named error, mirroring `parentStepId`'s own belongs-to-this-pipeline validation.
 *
 *  Placement (HEL-1345): with `rootId`, `position` is an index into THAT root's trunk (its head,
 *  then each step's first `position == 0` child), not the whole-pipeline execution-order slot
 *  `position` means without `rootId`. Absent appends after that root's trunk-last step (a root
 *  with no steps gets its first step); `0` makes the new step that root's head, re-parenting the
 *  root's existing root-level steps under it; `0 < k <= trunk length` splices directly after the
 *  trunk's k-th step, re-parenting that step's existing children (tails included) under the new
 *  step. Any other value is a 422 naming the trunk length, and nothing is persisted. Other roots
 *  are never touched. */
final case class CreatePipelineStepRequest(
    `type`: String,
    config: JsObject,
    position: Option[Int] = None,
    enabled: Option[Boolean] = None,
    parentStepId: Option[String] = None,
    attachAsTail: Option[Boolean] = None,
    rootId: Option[String] = None,
    rejectIfReparents: Option[Boolean] = None
)

/** PATCH request — `type` is optional. If present and different from the
 *  persisted row's kind, the service returns 400 (cross-type PATCH locked).
 *  `enabled` (HEL-412) is OPTIONAL: absent means no change. */
final case class UpdatePipelineStepRequest(`type`: Option[String], config: Option[JsObject], position: Option[Int], enabled: Option[Boolean] = None)

/** `PUT /api/pipelines/:id/steps/order` body (HEL-407; trunk-only contract HEL-908 design.md
 *  decision 15; HEL-973 makes it whole-pipeline/multi-root-aware) — `stepIds` must be exactly a
 *  permutation of the UNION of every root's current trunk step ids (roots may be interleaved,
 *  with no semantic weight given to that interleaving — deliberately no `rootId` field here),
 *  validated at the service/repository layer. On success each root's subsequence is relinked
 *  independently as that root's own chain, and every step's owning root is preserved as an
 *  invariant (see `PipelineStepRepository.reorderTrunkInternal`). */
final case class ReorderPipelineStepsRequest(stepIds: Seq[String])

/** `DELETE /api/pipeline-steps/:id` response (HEL-906 cycle 7, task 3.2): the splice-on-delete
 *  removed-placement count -- `PipelineStepRepository.deleteInternal` already computes this
 *  (every TAIL descendant of a deleted branch-point step, beyond its promoted head child, is
 *  itself removed rather than re-parented) but the service previously discarded it. Mirrors
 *  `DeleteOutputResponse`'s report-what-was-removed convention. `removedTailStepCount = 0` for
 *  the common case (deleting a trunk step, or a childless tail leaf) -- only a step with
 *  MULTIPLE children (a branch point) can ever remove more than the target itself. */
final case class DeletePipelineStepResponse(removedTailStepCount: Int)

/** Per-domain protocol trait for the PipelineStep ADT — owns the
 *  discriminated-union formatters for request/response wire shapes. Each
 *  step's per-config JSON format is sourced from its step module's companion
 *  (`SomeConfig.format`), keeping the codec, the wire format, and the
 *  tolerance defaults co-located per kind. */
trait PipelineStepProtocol extends SprayJsonSupport with DefaultJsonProtocol {

  //
  // Each step module exposes its own RootJsonFormat as `SomeConfig.format`.
  // The protocol-trait scope needs them as `implicit val` to satisfy the
  // jsonFormat8-derived response formatters below.
  implicit val renameConfigFormat: RootJsonFormat[RenameConfig]       = RenameConfig.format
  implicit val filterConditionFormat: RootJsonFormat[FilterCondition] = FilterCondition.format
  implicit val filterConfigFormat: RootJsonFormat[FilterConfig]       = FilterConfig.format
  implicit val joinConfigFormat: RootJsonFormat[JoinConfig]           = JoinConfig.format
  implicit val computeConfigFormat: RootJsonFormat[ComputeConfig]     = ComputeConfig.format
  implicit val groupByConfigFormat: RootJsonFormat[GroupByConfig]     = GroupByConfig.format
  implicit val castConfigFormat: RootJsonFormat[CastConfig]           = CastConfig.format
  implicit val selectConfigFormat: RootJsonFormat[SelectConfig]       = SelectConfig.format
  implicit val limitConfigFormat: RootJsonFormat[LimitConfig]         = LimitConfig.format
  implicit val sortKeyFormat: RootJsonFormat[SortKey]                 = SortKey.format
  implicit val sortConfigFormat: RootJsonFormat[SortConfig]           = SortConfig.format
  implicit val aggregateFieldFormat: RootJsonFormat[AggregateField]   = AggregateField.format
  implicit val aggregationFormat: RootJsonFormat[Aggregation]         = Aggregation.format
  implicit val aggregateConfigFormat: RootJsonFormat[AggregateConfig] = AggregateConfig.format
  implicit val splitTextConfigFormat: RootJsonFormat[SplitTextConfig] = SplitTextConfig.format
  implicit val extractHeadingsConfigFormat: RootJsonFormat[ExtractHeadingsConfig] = ExtractHeadingsConfig.format
  implicit val chunkByTokenCountConfigFormat: RootJsonFormat[ChunkByTokenCountConfig] = ChunkByTokenCountConfig.format
  implicit val dateBucketConfigFormat: RootJsonFormat[DateBucketConfig] = DateBucketConfig.format
  implicit val pivotConfigFormat: RootJsonFormat[PivotConfig] = PivotConfig.format
  implicit val windowConfigFormat: RootJsonFormat[WindowConfig] = WindowConfig.format
  implicit val unpivotConfigFormat: RootJsonFormat[UnpivotConfig] = UnpivotConfig.format
  implicit val dedupeConfigFormat: RootJsonFormat[DedupeConfig] = DedupeConfig.format
  implicit val fillNullConfigFormat: RootJsonFormat[FillNullConfig] = FillNullConfig.format
  implicit val stringOpsConfigFormat: RootJsonFormat[StringOpsConfig] = StringOpsConfig.format
  implicit val unionConfigFormat: RootJsonFormat[UnionConfig] = UnionConfig.format
  implicit val lookupConfigFormat: RootJsonFormat[LookupConfig] = LookupConfig.format
  implicit val assertRuleFormat: RootJsonFormat[AssertRule] = AssertRule.format
  implicit val assertConfigFormat: RootJsonFormat[AssertConfig] = AssertConfig.format
  implicit val upsertTargetFormat: RootJsonFormat[UpsertTarget] = UpsertTarget.format
  implicit val upsertSourceConfigFormat: RootJsonFormat[UpsertSourceConfig] = UpsertSourceConfig.format
  implicit val convertFormatConfigFormat: RootJsonFormat[ConvertFormatConfig] = ConvertFormatConfig.format
  implicit val analyzeWithAiOutputFieldFormat: RootJsonFormat[AnalyzeWithAiOutputField] = AnalyzeWithAiOutputField.format
  implicit val analyzeWithAiConfigFormat: RootJsonFormat[AnalyzeWithAiConfig] = AnalyzeWithAiConfig.format
  implicit val generateTextConfigFormat: RootJsonFormat[GenerateTextConfig] = GenerateTextConfig.format

  // ── Per-subtype response formatters (private — only consumed by the union) ─
  private val renameStepResponseFormat: RootJsonFormat[RenameStepResponse]       = jsonFormat9(RenameStepResponse.apply)
  private val filterStepResponseFormat: RootJsonFormat[FilterStepResponse]       = jsonFormat9(FilterStepResponse.apply)
  private val joinStepResponseFormat: RootJsonFormat[JoinStepResponse]           = jsonFormat9(JoinStepResponse.apply)
  private val computeStepResponseFormat: RootJsonFormat[ComputeStepResponse]     = jsonFormat9(ComputeStepResponse.apply)
  private val groupByStepResponseFormat: RootJsonFormat[GroupByStepResponse]     = jsonFormat9(GroupByStepResponse.apply)
  private val castStepResponseFormat: RootJsonFormat[CastStepResponse]           = jsonFormat9(CastStepResponse.apply)
  private val selectStepResponseFormat: RootJsonFormat[SelectStepResponse]       = jsonFormat9(SelectStepResponse.apply)
  private val limitStepResponseFormat: RootJsonFormat[LimitStepResponse]         = jsonFormat9(LimitStepResponse.apply)
  private val sortStepResponseFormat: RootJsonFormat[SortStepResponse]           = jsonFormat9(SortStepResponse.apply)
  private val aggregateStepResponseFormat: RootJsonFormat[AggregateStepResponse] = jsonFormat9(AggregateStepResponse.apply)
  private val splitTextStepResponseFormat: RootJsonFormat[SplitTextStepResponse] = jsonFormat9(SplitTextStepResponse.apply)
  private val extractHeadingsStepResponseFormat: RootJsonFormat[ExtractHeadingsStepResponse] = jsonFormat9(ExtractHeadingsStepResponse.apply)
  private val chunkByTokenCountStepResponseFormat: RootJsonFormat[ChunkByTokenCountStepResponse] = jsonFormat9(ChunkByTokenCountStepResponse.apply)
  private val dateBucketStepResponseFormat: RootJsonFormat[DateBucketStepResponse] = jsonFormat9(DateBucketStepResponse.apply)
  private val pivotStepResponseFormat: RootJsonFormat[PivotStepResponse] = jsonFormat9(PivotStepResponse.apply)
  private val windowStepResponseFormat: RootJsonFormat[WindowStepResponse] = jsonFormat9(WindowStepResponse.apply)
  private val unpivotStepResponseFormat: RootJsonFormat[UnpivotStepResponse] = jsonFormat9(UnpivotStepResponse.apply)
  private val dedupeStepResponseFormat: RootJsonFormat[DedupeStepResponse] = jsonFormat9(DedupeStepResponse.apply)
  private val fillNullStepResponseFormat: RootJsonFormat[FillNullStepResponse] = jsonFormat9(FillNullStepResponse.apply)
  private val stringOpsStepResponseFormat: RootJsonFormat[StringOpsStepResponse] = jsonFormat9(StringOpsStepResponse.apply)
  private val unionStepResponseFormat: RootJsonFormat[UnionStepResponse] = jsonFormat9(UnionStepResponse.apply)
  private val lookupStepResponseFormat: RootJsonFormat[LookupStepResponse] = jsonFormat9(LookupStepResponse.apply)
  private val assertStepResponseFormat: RootJsonFormat[AssertStepResponse] = jsonFormat9(AssertStepResponse.apply)
  private val upsertSourceStepResponseFormat: RootJsonFormat[UpsertSourceStepResponse] = jsonFormat9(UpsertSourceStepResponse.apply)
  private val convertFormatStepResponseFormat: RootJsonFormat[ConvertFormatStepResponse] = jsonFormat9(ConvertFormatStepResponse.apply)
  private val analyzeWithAiStepResponseFormat: RootJsonFormat[AnalyzeWithAiStepResponse] = jsonFormat9(AnalyzeWithAiStepResponse.apply)
  private val generateTextStepResponseFormat: RootJsonFormat[GenerateTextStepResponse] = jsonFormat9(GenerateTextStepResponse.apply)

  /** Discriminated-union format for the [[PipelineStepResponse]] ADT. Dispatch
   *  is on the top-level `type` field; inbound deserialization rejects unknown
   *  discriminators. */
  implicit object pipelineStepResponseFormat extends RootJsonFormat[PipelineStepResponse] {
    override def write(s: PipelineStepResponse): JsValue = {
      val inner = s match {
        case r: RenameStepResponse    => renameStepResponseFormat.write(r).asJsObject
        case f: FilterStepResponse    => filterStepResponseFormat.write(f).asJsObject
        case j: JoinStepResponse      => joinStepResponseFormat.write(j).asJsObject
        case c: ComputeStepResponse   => computeStepResponseFormat.write(c).asJsObject
        case g: GroupByStepResponse   => groupByStepResponseFormat.write(g).asJsObject
        case c: CastStepResponse      => castStepResponseFormat.write(c).asJsObject
        case s: SelectStepResponse    => selectStepResponseFormat.write(s).asJsObject
        case l: LimitStepResponse     => limitStepResponseFormat.write(l).asJsObject
        case s: SortStepResponse      => sortStepResponseFormat.write(s).asJsObject
        case a: AggregateStepResponse => aggregateStepResponseFormat.write(a).asJsObject
        case t: SplitTextStepResponse => splitTextStepResponseFormat.write(t).asJsObject
        case e: ExtractHeadingsStepResponse => extractHeadingsStepResponseFormat.write(e).asJsObject
        case k: ChunkByTokenCountStepResponse => chunkByTokenCountStepResponseFormat.write(k).asJsObject
        case d: DateBucketStepResponse => dateBucketStepResponseFormat.write(d).asJsObject
        case p: PivotStepResponse      => pivotStepResponseFormat.write(p).asJsObject
        case w: WindowStepResponse     => windowStepResponseFormat.write(w).asJsObject
        case u: UnpivotStepResponse    => unpivotStepResponseFormat.write(u).asJsObject
        case d: DedupeStepResponse     => dedupeStepResponseFormat.write(d).asJsObject
        case n: FillNullStepResponse   => fillNullStepResponseFormat.write(n).asJsObject
        case o: StringOpsStepResponse  => stringOpsStepResponseFormat.write(o).asJsObject
        case u: UnionStepResponse      => unionStepResponseFormat.write(u).asJsObject
        case l: LookupStepResponse     => lookupStepResponseFormat.write(l).asJsObject
        case a: AssertStepResponse     => assertStepResponseFormat.write(a).asJsObject
        case u: UpsertSourceStepResponse => upsertSourceStepResponseFormat.write(u).asJsObject
        case c: ConvertFormatStepResponse => convertFormatStepResponseFormat.write(c).asJsObject
        case a: AnalyzeWithAiStepResponse => analyzeWithAiStepResponseFormat.write(a).asJsObject
        case g: GenerateTextStepResponse => generateTextStepResponseFormat.write(g).asJsObject
      }
      JsObject(inner.fields + ("type" -> JsString(s.`type`)))
    }

    override def read(json: JsValue): PipelineStepResponse =
      json.asJsObject.fields.get("type") match {
        case Some(JsString(PipelineStepKind.Rename))    => renameStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Filter))    => filterStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Join))      => joinStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Compute))   => computeStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.GroupBy))   => groupByStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Cast))      => castStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Select))    => selectStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Limit))     => limitStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Sort))      => sortStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Aggregate)) => aggregateStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.SplitText)) => splitTextStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.ExtractHeadings)) => extractHeadingsStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.ChunkByTokenCount)) => chunkByTokenCountStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.DateBucket)) => dateBucketStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Pivot))      => pivotStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Window))     => windowStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Unpivot))    => unpivotStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Dedupe))     => dedupeStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.FillNull))   => fillNullStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.StringOps))  => stringOpsStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Union))      => unionStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Lookup))     => lookupStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.Assert))     => assertStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.UpsertSource)) => upsertSourceStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.ConvertFormat)) => convertFormatStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.AnalyzeWithAi)) => analyzeWithAiStepResponseFormat.read(json)
        case Some(JsString(PipelineStepKind.GenerateText)) => generateTextStepResponseFormat.read(json)
        case Some(other)                                => curatedDecodeError("Unknown PipelineStep type")
        case None                                       => curatedDecodeError("Missing 'type' discriminator on PipelineStep")
      }
  }

  /** HEL-1069: the `POST /pipelines/:id/steps` create response only -- the serialized step plus
    * `reparentedStepIds` (existing steps whose parent the insert changed; `[]` when none). Merged
    * into the JSON object here rather than added to every `PipelineStepResponse` subtype, so
    * GET/PATCH/duplicate responses never carry the field. */
  def createdStepJson(step: PipelineStepResponse, reparentedStepIds: Seq[String]): JsObject =
    JsObject(pipelineStepResponseFormat.write(step).asJsObject.fields +
      ("reparentedStepIds" -> JsArray(reparentedStepIds.map(JsString(_)).toVector)))

  implicit val createPipelineStepRequestFormat: RootJsonFormat[CreatePipelineStepRequest] = jsonFormat8(CreatePipelineStepRequest.apply)
  implicit val updatePipelineStepRequestFormat: RootJsonFormat[UpdatePipelineStepRequest] = jsonFormat4(UpdatePipelineStepRequest.apply)
  implicit val reorderPipelineStepsRequestFormat: RootJsonFormat[ReorderPipelineStepsRequest] = jsonFormat1(ReorderPipelineStepsRequest.apply)
  implicit val deletePipelineStepResponseFormat: RootJsonFormat[DeletePipelineStepResponse] = jsonFormat1(DeletePipelineStepResponse.apply)
}
