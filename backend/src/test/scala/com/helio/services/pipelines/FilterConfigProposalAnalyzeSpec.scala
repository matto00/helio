package com.helio.services.pipelines

import com.helio.domain.engine.{AnalyzeSchemaWarnings, PipelineAnalyzeService, SchemaField}
import com.helio.domain.engine.PipelineAnalyzeService.NodeStepInput
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1766 D3: the non-blocking `invalid-filter-config` analyze warning, over the config text analyze holds. */
class FilterConfigProposalAnalyzeSpec extends AnyWordSpec with Matchers {

  private val roots = Map("L" -> Vector(SchemaField("a", "string")))
  private def warnings(config: String) = {
    val steps = Vector(NodeStepInput("f1", None, 0, "filter", config, Some("L"), true))
    AnalyzeSchemaWarnings.compute(steps, PipelineAnalyzeService.analyzeNodes(steps, roots, Map.empty), Map.empty).filter(_.code == "invalid-filter-config")
  }

  "invalid-filter-config" should {
    "name conditions[1].operator for a stored unknown operator" in {
      val ws = warnings("""{"combinator":"AND","conditions":[{"field":"a","operator":"=","value":"1"},{"field":"a","operator":"neq","value":"2"}]}""")
      ws.map(_.stepId) shouldBe Vector("f1")
      ws.head.message should include("conditions[1].operator")
    }
    "report the flat shape a proposal carries, without echoing its keys" in {
      val ws = warnings("""{"field":"secretfield","operator":"!=","value":"secretvalue"}""")
      ws should have size 1
      ws.head.message should include("{combinator, conditions")
      ws.head.message should not include "secretfield"
      ws.head.message should not include "secretvalue"
    }
    "stay silent on the empty editor default and on a valid filter" in {
      warnings("""{"combinator":"AND","conditions":[]}""") shouldBe empty
      warnings("""{"combinator":"AND","conditions":[{"field":"a","operator":"is null"}]}""") shouldBe empty
    }
    "never become a blocking validation error" in {
      PipelineAnalyzeService.stepConfigProblem("filter", """{"combinator":"AND","conditions":[{"field":"a","operator":"neq","value":"2"}]}""") shouldBe None
    }
  }
}
