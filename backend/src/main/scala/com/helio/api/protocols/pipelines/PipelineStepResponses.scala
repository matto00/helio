package com.helio.api.protocols.pipelines

import com.helio.domain._
import com.helio.domain.model._
import spray.json._

// HEL-1983: the step response ADT (`PipelineStepResponse`, its cases and companion),
// moved verbatim from `PipelineStepProtocol.scala` (same package: no import-site change); every implicit format
// for these types stays in the protocol trait of that file.

/** Common shape mirrored by every per-subtype response. The discriminator is
 *  the `type` JSON field — `kind` here is just the Scala-side accessor. */
sealed trait PipelineStepResponse {
  def id: String
  def pipelineId: String
  def position: Int
  def createdAt: String
  def updatedAt: String
  def `type`: String
  /** HEL-412: persisted disable/enable flag — always serialized (additive,
   *  never omitted on the wire). */
  def enabled: Boolean
  /** HEL-907 evaluator-final-2: mirrors the domain `PipelineStep.parentStepId` (HEL-904) --
   *  was missing from this wire response entirely, which meant `PatchSetUndoInverse`'s
   *  undo-recreate builder (reading only this persisted JSON, never the domain object) could
   *  never recover it, silently defaulting a delete-undo's recreated step back onto the trunk
   *  even when the original had branched. Additive/optional -- every pre-existing per-subtype
   *  constructor call below defaults it to `None`. */
  def parentStepId: Option[String]
  /** HEL-913 task 5.9/5.4/7.6a: names WHICH pipeline root this step belongs to (its root-level
   *  ancestor's root, resolved via `PipelineStepRepository.rootIdsOf` -- the side-map
   *  substitution design.md R4's representation table documents). Additive/optional, defaults
   *  to `None` so every pre-existing construction site keeps compiling; populated by
   *  `PipelineStepResponse.fromDomain`'s `rootIdOfStep` parameter where the caller has
   *  resolved it. */
  def rootId: Option[String]
}

final case class RenameStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: RenameConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Rename }

final case class FilterStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: FilterConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Filter }

final case class JoinStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: JoinConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Join }

final case class ComputeStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: ComputeConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Compute }

final case class GroupByStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: GroupByConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.GroupBy }

final case class CastStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: CastConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Cast }

final case class SelectStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: SelectConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Select }

final case class LimitStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: LimitConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Limit }

final case class SortStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: SortConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Sort }

final case class AggregateStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: AggregateConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Aggregate }

final case class SplitTextStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: SplitTextConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.SplitText }

final case class ExtractHeadingsStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: ExtractHeadingsConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.ExtractHeadings }

final case class ChunkByTokenCountStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: ChunkByTokenCountConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.ChunkByTokenCount }

final case class DateBucketStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: DateBucketConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.DateBucket }

final case class PivotStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: PivotConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Pivot }

final case class WindowStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: WindowConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Window }

final case class UnpivotStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: UnpivotConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Unpivot }

final case class DedupeStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: DedupeConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Dedupe }

final case class FillNullStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: FillNullConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.FillNull }

final case class StringOpsStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: StringOpsConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.StringOps }

final case class UnionStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: UnionConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Union }

final case class LookupStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: LookupConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Lookup }

final case class AssertStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: AssertConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.Assert }

final case class UpsertSourceStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: UpsertSourceConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.UpsertSource }

final case class ConvertFormatStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: ConvertFormatConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.ConvertFormat }

final case class AnalyzeWithAiStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: AnalyzeWithAiConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.AnalyzeWithAi }

final case class GenerateTextStepResponse(
    id: String, pipelineId: String, position: Int,
    createdAt: String, updatedAt: String, config: GenerateTextConfig, enabled: Boolean = true, parentStepId: Option[String] = None, rootId: Option[String] = None
) extends PipelineStepResponse { def `type`: String = PipelineStepKind.GenerateText }

object PipelineStepResponse {
  /** Project the domain ADT into the discriminated-union wire response. */
  /** `rootIdOfStep` (HEL-913 task 7.6a/7.6a-i): the side-map from `PipelineStepRepository
   *  .rootIdsOf` (bulk) or the single-step `rootIdOfStep` (one step), keyed by step id string.
   *  **No default** (7.6a-i, deliberate): a `= Map.empty` default would let a NEW call site
   *  silently reintroduce the exact defaulted-argument encoding this task exists to close --
   *  "omit it and the step silently has no root" (design.md's C7/C59 defaulted-argument
   *  pattern, reappearing here). Every call site must therefore explicitly state what it
   *  resolved, even if that is a genuinely-empty map (see `PatchSetPreviewProjection`'s pure/
   *  synchronous preview path, which has no DB access and documents this explicitly, task
   *  7.6a-iii) -- so an absent `rootId` on the wire never masquerades as "resolved and this
   *  step has none" when the real state is "this call site never tried". */
  def fromDomain(step: PipelineStep, rootIdOfStep: Map[String, String]): PipelineStepResponse = {
    val rootId = rootIdOfStep.get(step.id.value)
    step match {
    case s: RenameStep    => RenameStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: FilterStep    => FilterStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: JoinStep      => JoinStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: ComputeStep   => ComputeStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: GroupByStep   => GroupByStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: CastStep      => CastStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: SelectStep    => SelectStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: LimitStep     => LimitStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: SortStep      => SortStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: AggregateStep => AggregateStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: SplitTextStep => SplitTextStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: ExtractHeadingsStep => ExtractHeadingsStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: ChunkByTokenCountStep => ChunkByTokenCountStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: DateBucketStep => DateBucketStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: PivotStep      => PivotStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: WindowStep     => WindowStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: UnpivotStep    => UnpivotStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: DedupeStep     => DedupeStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: FillNullStep   => FillNullStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: StringOpsStep  => StringOpsStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: UnionStep      => UnionStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: LookupStep     => LookupStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: AssertStep     => AssertStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: UpsertSourceStep => UpsertSourceStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: ConvertFormatStep => ConvertFormatStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: AnalyzeWithAiStep => AnalyzeWithAiStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    case s: GenerateTextStep => GenerateTextStepResponse(s.id.value, s.pipelineId.value, s.position, s.createdAt.toString, s.updatedAt.toString, s.config, s.enabled, s.parentStepId.map(_.value), rootId)
    }
  }
}
