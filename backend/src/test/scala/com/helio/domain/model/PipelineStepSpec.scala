package com.helio.domain.model

import com.helio.domain.model.{PipelineId, PipelineStep, PipelineStepId, PipelineStepKind}
import com.helio.domain.steps._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsObject

import java.time.Instant
import com.helio.domain.steps.SecondaryInput

/** ADT-shape tests for the CS2c-3a PipelineStep trait (NOT sealed: the compiler does not check
 *  matches over it). Per-step behavior is exercised by the `InProcessPipelineEngine*Spec` family; this
 *  spec focuses on the shape itself: `kind` correctness, the `allSubtypes` /
 *  `PipelineStepKind.All` parity (the test that fails when a registered kind is missing from
 *  `allSubtypes`), and a runtime kind mapping for each listed subtype. */
class PipelineStepSpec extends AnyWordSpec with Matchers {

  private val id    = PipelineStepId("step-1")
  private val pid   = PipelineId("pipe-1")
  private val now   = Instant.now()

  private val rename    = RenameStep(id, pid, 0, RenameConfig(Map.empty), now, now)
  private val filter    = FilterStep(id, pid, 0, FilterConfig("AND", Vector.empty), now, now)
  private val join      = JoinStep(id, pid, 0, JoinConfig(SecondaryInput.Source("ds-1"), "k", "inner"), now, now)
  private val compute   = ComputeStep(id, pid, 0, ComputeConfig("c", "1+1", None), now, now)
  private val groupBy   = GroupByStep(id, pid, 0, GroupByConfig(Vector("g"), "x", "sum"), now, now)
  private val cast      = CastStep(id, pid, 0, CastConfig(Map.empty), now, now)
  private val select    = SelectStep(id, pid, 0, SelectConfig(Vector.empty), now, now)
  private val limit     = LimitStep(id, pid, 0, LimitConfig(10), now, now)
  private val sort      = SortStep(id, pid, 0, SortConfig(Vector.empty), now, now)
  private val aggregate = AggregateStep(id, pid, 0, AggregateConfig(Vector.empty, Vector.empty), now, now)
  private val splitText = SplitTextStep(id, pid, 0, SplitTextConfig("content", "paragraph"), now, now)
  private val extractHeadings = ExtractHeadingsStep(id, pid, 0, ExtractHeadingsConfig("content"), now, now)
  private val chunkByTokenCount = ChunkByTokenCountStep(id, pid, 0, ChunkByTokenCountConfig("content"), now, now)
  private val dateBucket = DateBucketStep(id, pid, 0, DateBucketConfig("ts", "day", None), now, now)
  private val pivot = PivotStep(id, pid, 0, PivotConfig(Vector("region"), "product", "revenue", "sum"), now, now)
  private val window = WindowStep(id, pid, 0, WindowConfig(Vector("category"), Vector(SortKey("amount", "desc")), "rank", None, "rnk", None), now, now)
  private val unpivot = UnpivotStep(id, pid, 0, UnpivotConfig(Vector("region"), Vector("jan", "feb"), "month", "amount"), now, now)
  private val dedupe = DedupeStep(id, pid, 0, DedupeConfig(Vector("id"), "first"), now, now)
  private val fillNull = FillNullStep(id, pid, 0, FillNullConfig(Vector("price"), "mean", None), now, now)
  private val stringOps = StringOpsStep(id, pid, 0, StringOpsConfig("trim", "name", "name", None, None, None, None), now, now)
  private val union = UnionStep(id, pid, 0, UnionConfig(SecondaryInput.Source("ds-2"), "byPosition"), now, now)
  private val lookup = LookupStep(id, pid, 0, LookupConfig(SecondaryInput.Source("ds-3"), "code", "code", Vector("label")), now, now)
  private val assertStep = AssertStep(id, pid, 0, AssertConfig(Vector(AssertRule("notNull", Some("id"), JsObject.empty, "error"))), now, now)
  private val upsertSource = UpsertSourceStep(id, pid, 0, UpsertSourceConfig(UpsertTarget.ExistingSource("ds-4"), "append"), now, now)
  private val convertFormat = ConvertFormatStep(id, pid, 0, ConvertFormatConfig("content", "csv", "json", "content"), now, now)
  private val analyzeWithAi = AnalyzeWithAiStep(id, pid, 0, AnalyzeWithAiConfig("content", "go", Vector(AnalyzeWithAiOutputField("sentiment", "string"))), now, now)
  private val generateText = GenerateTextStep(id, pid, 0, GenerateTextConfig("content", "go", "summary"), now, now)

  private val allSubtypes: Seq[PipelineStep] =
    Seq(rename, filter, join, compute, groupBy, cast, select, limit, sort, aggregate, splitText, extractHeadings, chunkByTokenCount, dateBucket, pivot, window, unpivot, dedupe, fillNull, stringOps, union, lookup, assertStep, upsertSource, convertFormat, analyzeWithAi, generateText)

  "PipelineStepKind" should {
    "define a constant for every subtype" in {
      PipelineStepKind.All shouldBe Set(
        "rename", "filter", "join", "compute", "groupby",
        "cast", "select", "limit", "sort", "aggregate", "splittext", "extractheadings", "chunkbytokencount",
        "datebucket", "pivot", "window", "unpivot", "dedupe", "fillnull", "stringops", "union", "lookup", "assert",
        "upsertsource", "convertformat", "analyzewithai", "generatetext"
      )
    }

    "parseKind accepts every known kind" in {
      PipelineStepKind.All.foreach { k =>
        PipelineStepKind.parseKind(k) shouldBe Right(k)
      }
    }

    "parseKind rejects unknown kinds with a descriptive message" in {
      PipelineStepKind.parseKind("bogus") match {
        case Left(msg) => msg should include ("Unknown step op")
        case Right(_)  => fail("expected Left")
      }
    }
  }

  "PipelineStep subtypes" should {
    "expose the correct kind string for each subtype" in {
      rename.kind    shouldBe PipelineStepKind.Rename
      filter.kind    shouldBe PipelineStepKind.Filter
      join.kind      shouldBe PipelineStepKind.Join
      compute.kind   shouldBe PipelineStepKind.Compute
      groupBy.kind   shouldBe PipelineStepKind.GroupBy
      cast.kind      shouldBe PipelineStepKind.Cast
      select.kind    shouldBe PipelineStepKind.Select
      limit.kind     shouldBe PipelineStepKind.Limit
      sort.kind      shouldBe PipelineStepKind.Sort
      aggregate.kind shouldBe PipelineStepKind.Aggregate
      splitText.kind shouldBe PipelineStepKind.SplitText
      extractHeadings.kind shouldBe PipelineStepKind.ExtractHeadings
      chunkByTokenCount.kind shouldBe PipelineStepKind.ChunkByTokenCount
      dateBucket.kind shouldBe PipelineStepKind.DateBucket
      pivot.kind shouldBe PipelineStepKind.Pivot
      window.kind shouldBe PipelineStepKind.Window
      unpivot.kind shouldBe PipelineStepKind.Unpivot
      dedupe.kind shouldBe PipelineStepKind.Dedupe
      fillNull.kind shouldBe PipelineStepKind.FillNull
      stringOps.kind shouldBe PipelineStepKind.StringOps
      union.kind shouldBe PipelineStepKind.Union
      lookup.kind shouldBe PipelineStepKind.Lookup
      assertStep.kind shouldBe PipelineStepKind.Assert
    }

    "every subtype carries the common base fields" in {
      allSubtypes.foreach { s =>
        s.id          shouldBe id
        s.pipelineId  shouldBe pid
        s.position    shouldBe 0
        s.createdAt   shouldBe now
        s.updatedAt   shouldBe now
        // HEL-412: every subtype's `enabled` constructor param defaults to
        // true — pre-existing 6-arg call sites (like every one above) are
        // unaffected by the field's addition.
        s.enabled     shouldBe true
      }
    }

    // HEL-412: the `enabled` param threads through explicitly when supplied.
    "enabled threads through explicitly when constructed with enabled = false" in {
      RenameStep(id, pid, 0, RenameConfig(Map.empty), now, now, enabled = false).enabled shouldBe false
    }

    "every subtype's kind matches PipelineStepKind.All" in {
      val kinds = allSubtypes.map(_.kind).toSet
      kinds shouldBe PipelineStepKind.All
    }

    "each subtype in allSubtypes maps to its kind through a runtime pattern match" in {
      // `PipelineStep` is not sealed, so the compiler checks nothing here: a subtype added to
      // `allSubtypes` without an arm below raises a MatchError at runtime. The parity guard for a
      // new registered kind is the "every subtype's kind matches PipelineStepKind.All" test above.
      allSubtypes.foreach { s =>
        val tag: String = s match {
          case _: RenameStep    => PipelineStepKind.Rename
          case _: FilterStep    => PipelineStepKind.Filter
          case _: JoinStep      => PipelineStepKind.Join
          case _: ComputeStep   => PipelineStepKind.Compute
          case _: GroupByStep   => PipelineStepKind.GroupBy
          case _: CastStep      => PipelineStepKind.Cast
          case _: SelectStep    => PipelineStepKind.Select
          case _: LimitStep     => PipelineStepKind.Limit
          case _: SortStep      => PipelineStepKind.Sort
          case _: AggregateStep => PipelineStepKind.Aggregate
          case _: SplitTextStep => PipelineStepKind.SplitText
          case _: ExtractHeadingsStep => PipelineStepKind.ExtractHeadings
          case _: ChunkByTokenCountStep => PipelineStepKind.ChunkByTokenCount
          case _: DateBucketStep => PipelineStepKind.DateBucket
          case _: PivotStep      => PipelineStepKind.Pivot
          case _: WindowStep     => PipelineStepKind.Window
          case _: UnpivotStep    => PipelineStepKind.Unpivot
          case _: DedupeStep     => PipelineStepKind.Dedupe
          case _: FillNullStep   => PipelineStepKind.FillNull
          case _: StringOpsStep  => PipelineStepKind.StringOps
          case _: UnionStep      => PipelineStepKind.Union
          case _: LookupStep     => PipelineStepKind.Lookup
          case _: AssertStep     => PipelineStepKind.Assert
          case _: UpsertSourceStep => PipelineStepKind.UpsertSource
          case _: ConvertFormatStep => PipelineStepKind.ConvertFormat
          case _: AnalyzeWithAiStep => PipelineStepKind.AnalyzeWithAi
          case _: GenerateTextStep  => PipelineStepKind.GenerateText
        }
        tag shouldBe s.kind
      }
    }
  }
}
