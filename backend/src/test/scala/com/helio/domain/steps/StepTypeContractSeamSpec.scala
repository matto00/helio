package com.helio.domain.steps

import com.helio.api.protocols.pipelines.PipelineStepConfigCodec
import com.helio.domain.model.{PipelineStep, PipelineStepKind}
import com.helio.services.pipelines.ProposalStepRules
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.nio.file.{Files, Paths}

/** HEL-1766 seam, backend half. `shared-test-fixtures/pipeline-steps/step-type-contract.json` lists the step types the
 *  registry marks authorable and the filter operators/combinators the ENGINE evaluates; helio-mcp's
 *  `stepTypeDocs.test.ts` holds its lookup docs and tool descriptions to the same file. */
class StepTypeContractSeamSpec extends AnyWordSpec with Matchers {

  private val fixture = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/pipeline-steps/step-type-contract.json"))).asJsObject
  private val filter  = fixture.fields("filter").asJsObject

  "the shared step-type-contract fixture" should {
    "list exactly the authorable step types, sorted" in {
      val types = fixture.fields("stepTypes").convertTo[Vector[String]]
      types shouldBe PipelineStepKind.Authorable.toVector.sorted
    }

    "list exactly the filter operators the engine evaluates, in engine order" in {
      filter.fields("operators").convertTo[Vector[String]] shouldBe FilterStep.SupportedOperators
    }

    "carry one example per authorable type that passes the write validator and decodes" in {
      val examples = fixture.fields("examples").asJsObject
      examples.fields.keySet shouldBe PipelineStepKind.Authorable
      examples.fields.foreach { case (kind, config) =>
        val raw = config.compactPrint
        withClue(s"$kind: ")(PipelineStep.rawConfigProblem(kind, raw) shouldBe None)
        withClue(s"$kind decodes: ")(PipelineStepConfigCodec.decode(kind, raw).isSuccess shouldBe true)
        withClue(s"$kind schema-independent check: ")(ProposalStepRules.problem(kind, raw) shouldBe None)
      }
    }

    "list exactly the engine's combinators" in {
      filter.fields("combinators").convertTo[Vector[String]] shouldBe FilterStep.SupportedCombinators
    }
  }
}
