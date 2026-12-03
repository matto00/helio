package com.helio.domain.steps

import com.helio.domain.engine.PipelineAnalyzeService
import com.helio.domain.model.PipelineStep
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsString

/** HEL-1766: a `filter` config with an unknown operator or a wrong shape is rejected on the WRITE path
 *  (`PipelineStep.rawConfigProblem`) only. The analyze/run-gate validators (`validateRawConfig`,
 *  `requiredConfigProblems`, `stepConfigProblem`) keep admitting stored configs. */
class FilterConfigWriteProblemSpec extends AnyWordSpec with Matchers {

  private def cond(op: String, field: String = "status", value: Option[String] = Some("x")): String =
    s"""{"field":"$field","operator":${JsString(op).compactPrint}${value.fold("")(v => s""","value":"$v"""")}}"""
  private def cfg(conds: String*): String = s"""{"combinator":"AND","conditions":[${conds.mkString(",")}]}"""
  private def problem(raw: String): Option[String] = PipelineStep.rawConfigProblem("filter", raw)

  /** The set under test is the ENGINE's own. A hand-kept copy here would let an operator be added to the set with no
   *  evaluator arm (the `neq` bug class) and still pass. */
  private val engineOperators = FilterStep.SupportedOperators

  /** One condition each operator keeps `row` for. The test below fails for any set member missing from this map. */
  private val row = Map[String, Any]("status" -> "x", "n" -> 5, "nul" -> null)
  private val satisfying: Map[String, FilterCondition] = Map(
    "="           -> FilterCondition("status", "=", Some("x")),
    "!="          -> FilterCondition("status", "!=", Some("y")),
    ">"           -> FilterCondition("n", ">", Some("4")),
    ">="          -> FilterCondition("n", ">=", Some("5")),
    "<"           -> FilterCondition("n", "<", Some("6")),
    "<="          -> FilterCondition("n", "<=", Some("5")),
    "contains"    -> FilterCondition("status", "contains", Some("x")),
    "is null"     -> FilterCondition("nul", "is null", None),
    "is not null" -> FilterCondition("status", "is not null", None)
  )

  "the engine's operator set" should {
    "be exactly the nine documented operators (the spec's list)" in {
      engineOperators shouldBe Vector("=", "!=", ">", ">=", "<", "<=", "contains", "is null", "is not null")
    }

    "be accepted on write, every member" in {
      engineOperators.foreach { op =>
        withClue(s"operator '$op': ")(problem(cfg(cond(op, value = if (op.startsWith("is ")) None else Some("1")))) shouldBe None)
      }
    }

    "keep a row that satisfies it: EVERY member, so an operator with no evaluator arm fails here" in {
      engineOperators.foreach { op =>
        val c = satisfying.getOrElse(op, fail(s"operator '$op' is in FilterStep.SupportedOperators but this spec has no satisfying row for it"))
        withClue(s"operator '$op': ")(FilterStep.apply(Seq(row), FilterConfig("AND", Vector(c))).size shouldBe 1)
      }
      satisfying.keySet shouldBe engineOperators.toSet
    }
  }

  "an unknown operator" should {
    "be rejected naming conditions[i].operator, the token and the supported operators" in {
      val p = problem(cfg(cond("="), cond("neq"))).getOrElse(fail("neq accepted"))
      p should include("conditions[1].operator")
      p should include("neq")
      engineOperators.foreach(op => p should include(op))
      p should not include "status"
    }

    "stay unsupported by the engine: neq matches nothing, it is never an alias of !=" in {
      val rows = Seq(Map[String, Any]("status" -> "a"))
      FilterStep.apply(rows, FilterConfig("AND", Vector(FilterCondition("status", "neq", Some("b"))))) shouldBe empty
    }

    "not echo an operator token longer than 32 characters" in {
      val long = "x" * 33
      val p    = problem(cfg(cond(long))).getOrElse(fail("long operator accepted"))
      p should include("conditions[0].operator")
      p should not include long
    }

    "not echo a non-printable operator token" in {
      val p = problem(cfg(cond("bad" + 7.toChar + "op"))).getOrElse(fail("control operator accepted"))
      p should include("conditions[0].operator")
      p should not include "bad"
    }

    "not echo a token with markup characters, even a short one" in {
      Seq("<img src=x>", "a\"b", "a'b", "a`b", "<>").foreach { op =>
        val p = problem(cfg(cond(op))).getOrElse(fail(s"$op accepted"))
        withClue(op)(p should include("conditions[0].operator is not supported"))
        withClue(op)(p should not include op)
      }
    }

    "echo a plain short unsupported token" in {
      problem(cfg(cond("not_equal"))).getOrElse(fail("accepted")) should include("conditions[0].operator 'not_equal' is not supported")
    }

    "be matched exactly (case and whitespace)" in {
      Seq("CONTAINS", " = ", "Is Null").foreach(op => withClue(op)(problem(cfg(cond(op))) shouldBe defined))
    }
  }

  "a wrong shape" should {
    "reject the flat {field, operator, value} config without echoing field or value" in {
      val p = problem("""{"field":"secretfield","operator":"!=","value":"secretvalue"}""").getOrElse(fail("flat accepted"))
      p should include("{combinator, conditions")
      p should include("operator")
      p should not include "secretfield"
      p should not include "secretvalue"
    }

    "reject an unknown top-level key by count, never by name" in {
      val p = problem("""{"combinator":"AND","conditions":[],"sneaky_key_name":1}""").getOrElse(fail("extra key accepted"))
      p should not include "sneaky_key_name"
    }

    "reject a condition with no operator" in {
      val p = problem("""{"combinator":"AND","conditions":[{"field":"a","value":"1"}]}""").getOrElse(fail("missing operator accepted"))
      p should not include "\"a\""
    }
  }

  "well-formed incomplete drafts" should {
    "still be accepted" in {
      problem("""{"combinator":"AND","conditions":[]}""") shouldBe None
      problem("""{"conditions":[{"field":"a","operator":"=","value":"1"}]}""") shouldBe None
      problem("""{"combinator":"OR"}""") shouldBe None
      problem("{}") shouldBe None
      problem(cfg(cond("=", field = "", value = Some("")))) shouldBe None
      problem(cfg(cond("is null", value = None))) shouldBe None
    }
  }

  "the check" should {
    "be write-only: validateRawConfig, requiredConfigProblems and the analyze/run-gate validator keep admitting a stored neq filter" in {
      val stored = cfg(cond("neq"))
      FilterStep.companion.validateRawConfig(stored) shouldBe None
      FilterStep.companion.requiredConfigProblems(stored) shouldBe empty
      PipelineAnalyzeService.stepConfigProblem("filter", stored) shouldBe None
    }
  }
}
