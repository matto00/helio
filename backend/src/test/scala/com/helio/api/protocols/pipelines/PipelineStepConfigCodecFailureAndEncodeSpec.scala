package com.helio.api.protocols.pipelines

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain._
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import scala.util.Failure
import com.helio.domain.steps.{SecondaryInput, StepConfigTypeMismatch, UpsertMode, UpsertSourceConfig, UpsertTarget}

/** HEL-1976: failure modes, the legacy second-source errors, encode and secondaryDataSourceId (same subjects as the original [[PipelineStepConfigCodecSpec]]). */
class PipelineStepConfigCodecFailureAndEncodeSpec extends AnyWordSpec with Matchers {

  "failure modes" should {
    "reject unknown step kind" in {
      val ex = PipelineStepConfigCodec.decode("bogus", "{}")
      ex shouldBe a [Failure[_]]
      ex.failed.get.getMessage should include ("Unknown step op")
    }

    "reject malformed JSON" in {
      val ex = PipelineStepConfigCodec.decode("rename", "not-json")
      ex shouldBe a [Failure[_]]
    }
  }

  // HEL-911 evaluation-1.md CR4 (cycle 2): Decision 1a's headline behaviour -- a legacy
  // flat second-source field is a hard, NAMED error -- had zero test coverage. Every case
  // here is verified (change record) to have FAILED against the pre-fix `decodeStrict`
  // (which silently accepted the legacy field as an incomplete draft, `Default`); see the
  // change record for the exact revert-and-rerun evidence.
  "Decision 1a: legacy flat second-source field is a hard, named error (evaluation-1.md CR4)" should {
    "union: legacy otherDataSourceId present -> named StepConfigTypeMismatch (CR4a)" in {
      val ex = PipelineStepConfigCodec.decode("union", """{"otherDataSourceId":"ds-1","mode":"byPosition"}""")
      ex shouldBe a [Failure[_]]
      ex.failed.get shouldBe a [StepConfigTypeMismatch]
      ex.failed.get.getMessage should include ("otherDataSourceId")
      ex.failed.get.getMessage should include ("no longer a valid config field")
    }

    "join: legacy rightDataSourceId present -> named StepConfigTypeMismatch (CR4a)" in {
      val ex = PipelineStepConfigCodec.decode("join", """{"rightDataSourceId":"ds-1","joinKey":"id","joinType":"inner"}""")
      ex shouldBe a [Failure[_]]
      ex.failed.get shouldBe a [StepConfigTypeMismatch]
      ex.failed.get.getMessage should include ("rightDataSourceId")
    }

    "lookup: legacy referenceDataSourceId present -> named StepConfigTypeMismatch (CR4a)" in {
      val ex = PipelineStepConfigCodec.decode("lookup", """{"referenceDataSourceId":"ds-1","sourceKey":"a","lookupKey":"b","columns":[]}""")
      ex shouldBe a [Failure[_]]
      ex.failed.get shouldBe a [StepConfigTypeMismatch]
      ex.failed.get.getMessage should include ("referenceDataSourceId")
    }

    "union: unrecognised secondaryInput.kind -> named error (CR4b)" in {
      val ex = PipelineStepConfigCodec.decode("union", """{"secondaryInput":{"kind":"bogus"},"mode":"byPosition"}""")
      ex shouldBe a [Failure[_]]
      ex.failed.get.getMessage should include ("kind")
      ex.failed.get.getMessage should include ("bogus")
    }

    "join: secondaryInput.kind = lane with no stepId -> named error (CR4c)" in {
      val ex = PipelineStepConfigCodec.decode("join", """{"secondaryInput":{"kind":"lane"},"joinKey":"id","joinType":"inner"}""")
      ex shouldBe a [Failure[_]]
      ex.failed.get.getMessage should include ("lane")
      ex.failed.get.getMessage should include ("stepId")
    }

    "lookup: secondaryInput.kind = source with no dataSourceId -> named error (CR4c, the source-kind mirror)" in {
      val ex = PipelineStepConfigCodec.decode("lookup", """{"secondaryInput":{"kind":"source"},"sourceKey":"a","lookupKey":"b","columns":[]}""")
      ex shouldBe a [Failure[_]]
      ex.failed.get.getMessage should include ("dataSourceId")
    }

    "union: legacy field present ALONGSIDE a valid secondaryInput is STILL a hard error (CR4d, decodeStrict's legacy-check-first ordering)" in {
      val ex = PipelineStepConfigCodec.decode(
        "union",
        """{"otherDataSourceId":"ds-1","secondaryInput":{"kind":"source","dataSourceId":"ds-2"},"mode":"byPosition"}"""
      )
      ex shouldBe a [Failure[_]]
      ex.failed.get shouldBe a [StepConfigTypeMismatch]
      ex.failed.get.getMessage should include ("otherDataSourceId")
    }
  }

  "encode" should {
    "round-trip through encodeConfig for every typed config" in {
      val cases: Seq[(String, Any)] = Seq(
        "rename"    -> RenameConfig(Map("a" -> "b")),
        "filter"    -> FilterConfig("AND", Vector(FilterCondition("x", "=", Some("y")))),
        "join"      -> JoinConfig(SecondaryInput.Source("ds-1"), "k", "inner"),
        "compute"   -> ComputeConfig("c", "expr", Some("number")),
        "groupby"   -> GroupByConfig(Vector("g"), "c", "sum"),
        "cast"      -> CastConfig(Map("x" -> "integer")),
        "select"    -> SelectConfig(Vector("a")),
        "limit"     -> LimitConfig(5),
        "sort"      -> SortConfig(Vector(SortKey("a", "asc"))),
        "aggregate" -> AggregateConfig(Vector(AggregateField("g", "string")), Vector(Aggregation("a", "sum", "x"))),
        "splittext" -> SplitTextConfig("content", "paragraph", 1, "segmentIndex"),
        "extractheadings" -> ExtractHeadingsConfig("content", "headingIndex", "headingLevel"),
        "chunkbytokencount" -> ChunkByTokenCountConfig("content", 500, "o200k_base", "chunkIndex", "tokenCount"),
        "datebucket" -> DateBucketConfig("ts", "month", Some("ts_month")),
        "pivot"      -> PivotConfig(Vector("region"), "product", "revenue", "sum"),
        "window"     -> WindowConfig(Vector("category"), Vector(SortKey("amount", "desc")), "rank", None, "rnk", None),
        "unpivot"    -> UnpivotConfig(Vector("region"), Vector("jan", "feb"), "month", "amount"),
        "dedupe"     -> DedupeConfig(Vector("id"), "last"),
        "fillnull"   -> FillNullConfig(Vector("price"), "mean", None),
        "stringops"  -> StringOpsConfig("extractRegex", "email", "localPart", Some("^([^@]+)@"), None, None, None),
        "union"      -> UnionConfig(SecondaryInput.Source("ds-2"), "byName"),
        "lookup"     -> LookupConfig(SecondaryInput.Source("ds-2"), "code", "code", Vector("label")),
        "assert"     -> AssertConfig(Vector(AssertRule("range", Some("amount"), JsObject("min" -> JsNumber(0)), "warn")))
      )
      cases.foreach { case (kind, cfg) =>
        val encoded = PipelineStepConfigCodec.encodeConfig(cfg)
        val decoded = PipelineStepConfigCodec.decode(kind, encoded).get
        decoded shouldBe cfg
      }
    }

    // HEL-1467: encodeConfig's upsertsource arm dispatches through PipelineStep.Registry like every
    // other kind; this pins that it round-trips and stays byte-identical to the config's own format.
    "round-trip through encodeConfig for an upsertsource config, byte-identical to its own format" in {
      val cfg = UpsertSourceConfig(UpsertTarget.NewSource("First run"), UpsertMode.Append)
      val encoded = PipelineStepConfigCodec.encodeConfig(cfg)
      encoded shouldBe cfg.toJson.compactPrint
      PipelineStepConfigCodec.decode("upsertsource", encoded).get shouldBe cfg
    }

    "encodeJsObject validates the inbound shape before storing" in {
      val ok = JsObject("renames" -> JsObject("a" -> JsString("b")))
      PipelineStepConfigCodec.encodeJsObject("rename", ok).get shouldBe ok.compactPrint
    }
  }

  // HEL-950 task 2.2: direct unit coverage of the shared extractor, independent of any
  // call-site ACL logic -- None for a config kind with no second source, None for each of
  // the three second-source kinds when the id is empty (the picker's own defaultConfigFor
  // seed), Some(id) for each of the three when a real id is present.
  "secondaryDataSourceId" should {
    "return None for a config kind with no second source (rename)" in {
      PipelineStepConfigCodec.secondaryDataSourceId(RenameConfig(Map("a" -> "b"))) shouldBe None
    }

    "return None for JoinConfig with an empty secondaryInput dataSourceId" in {
      PipelineStepConfigCodec.secondaryDataSourceId(JoinConfig(SecondaryInput.Source(""), "id", "inner")) shouldBe None
    }

    "return Some(id) for JoinConfig with a non-empty secondaryInput dataSourceId" in {
      PipelineStepConfigCodec.secondaryDataSourceId(JoinConfig(SecondaryInput.Source("ds-1"), "id", "inner")) shouldBe Some("ds-1")
    }

    "return None for UnionConfig with an empty secondaryInput dataSourceId" in {
      PipelineStepConfigCodec.secondaryDataSourceId(UnionConfig(SecondaryInput.Source(""), "byPosition")) shouldBe None
    }

    "return Some(id) for UnionConfig with a non-empty secondaryInput dataSourceId" in {
      PipelineStepConfigCodec.secondaryDataSourceId(UnionConfig(SecondaryInput.Source("ds-2"), "byPosition")) shouldBe Some("ds-2")
    }

    "return None for LookupConfig with an empty secondaryInput dataSourceId" in {
      PipelineStepConfigCodec.secondaryDataSourceId(LookupConfig(SecondaryInput.Source(""), "code", "code", Vector("label"))) shouldBe None
    }

    "return Some(id) for LookupConfig with a non-empty secondaryInput dataSourceId" in {
      PipelineStepConfigCodec.secondaryDataSourceId(LookupConfig(SecondaryInput.Source("ds-3"), "code", "code", Vector("label"))) shouldBe Some("ds-3")
    }

    // Decision 4: `.nonEmpty` on the raw string, never `.trim.nonEmpty` -- a whitespace-only
    // id is not a state the picker can produce, and treating it as absent would be looser
    // than the union/lookup guards this change makes uniform.
    "treat a whitespace-only id as present (NOT trimmed), matching Decision 4" in {
      PipelineStepConfigCodec.secondaryDataSourceId(JoinConfig(SecondaryInput.Source(" "), "id", "inner")) shouldBe Some(" ")
    }
  }
}
