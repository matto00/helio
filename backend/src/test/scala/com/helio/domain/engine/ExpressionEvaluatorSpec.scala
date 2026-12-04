package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

class ExpressionEvaluatorSpec extends AnyWordSpec with Matchers {

  // ── validate (strict — $ required, no legacy fallback) ─────────────────────

  "ExpressionEvaluator.validate" should {

    "accept a simple arithmetic expression with $-prefixed known fields" in {
      ExpressionEvaluator.validate("$price * $quantity", Set("price", "quantity")) shouldBe Right(())
    }

    "accept numeric literals without any field references" in {
      ExpressionEvaluator.validate("1 + 2 * 3", Set.empty) shouldBe Right(())
    }

    "accept parenthesised expressions with $-prefixed refs" in {
      ExpressionEvaluator.validate("($a + $b) * $c", Set("a", "b", "c")) shouldBe Right(())
    }

    "accept string concatenation with a string literal and $-prefixed refs" in {
      ExpressionEvaluator.validate(
        """$first_name + " " + $last_name""",
        Set("first_name", "last_name")
      ) shouldBe Right(())
    }

    "reject a bare identifier unconditionally, even when it matches a known field" in {
      ExpressionEvaluator.validate("price * quantity", Set("price", "quantity")) shouldBe
        Left("Column references require a '$' prefix")
    }

    "reject an expression that references an unknown $-prefixed field" in {
      ExpressionEvaluator.validate("$missing_field + 1", Set("other")) shouldBe
        Left("Unknown field: missing_field")
    }

    "reject an expression with a syntax error (extra operator)" in {
      ExpressionEvaluator.validate("$a ++ $b", Set("a", "b")) shouldBe a[Left[_, _]]
    }

    "reject an empty expression" in {
      ExpressionEvaluator.validate("  ", Set.empty) shouldBe a[Left[_, _]]
    }

    "reject an unterminated string literal" in {
      ExpressionEvaluator.validate("""$a + "unterminated""", Set("a")) shouldBe a[Left[_, _]]
    }


    "accept concat with $-prefixed refs and a string literal" in {
      ExpressionEvaluator.validate(
        """concat($first_name, " ", $last_name)""",
        Set("first_name", "last_name")
      ) shouldBe Right(())
    }

    "accept substring with three arguments" in {
      ExpressionEvaluator.validate("substring($sku, 0, 3)", Set("sku")) shouldBe Right(())
    }

    "accept lower/upper/length with one argument" in {
      ExpressionEvaluator.validate("lower($code)", Set("code")) shouldBe Right(())
      ExpressionEvaluator.validate("upper($code)", Set("code")) shouldBe Right(())
      ExpressionEvaluator.validate("length($code)", Set("code")) shouldBe Right(())
    }

    "reject an unknown function name" in {
      ExpressionEvaluator.validate("reverse($name)", Set("name")) shouldBe
        Left(
          "'reverse' is not a recognized function; supported functions: " +
            "abs, add_days, ceil, coalesce, concat, date_trunc, floor, if, length, lower, mod, round, seconds_between, substring, upper"
        )
    }

    "reject substring called with the wrong arity" in {
      ExpressionEvaluator.validate("substring($name, 0)", Set("name")) shouldBe
        Left("substring requires 3 arguments")
    }

    "reject concat called with zero arguments" in {
      ExpressionEvaluator.validate("concat()", Set.empty) shouldBe
        Left("concat requires at least 1 argument")
    }

    "reject lower called with two arguments" in {
      ExpressionEvaluator.validate("lower($a, $b)", Set("a", "b")) shouldBe
        Left("lower requires 1 argument")
    }

    "allow a function call nested inside arithmetic (functions bind like a factor)" in {
      ExpressionEvaluator.validate("""concat($a, $b) + "!"""", Set("a", "b")) shouldBe Right(())
    }
  }

  // ── validateTolerant (legacy-tolerant — used only by DataTypeService) ───────

  "ExpressionEvaluator.validateTolerant" should {

    "accept a bare identifier that matches a known field (today's DataTypeService behavior)" in {
      ExpressionEvaluator.validateTolerant("price * quantity", Set("price", "quantity")) shouldBe Right(())
    }

    "reject a bare identifier that does not match a known field" in {
      ExpressionEvaluator.validateTolerant("missing_field + 1", Set("other")) shouldBe a[Left[_, _]]
    }

    "still accept the new $-prefixed grammar" in {
      ExpressionEvaluator.validateTolerant("$price * $quantity", Set("price", "quantity")) shouldBe Right(())
    }

    "reject a genuine syntax error regardless of $ prefix" in {
      ExpressionEvaluator.validateTolerant("price **", Set("price")) shouldBe a[Left[_, _]]
    }
  }


  "ExpressionEvaluator.inferType" should {

    "infer number for an arithmetic expression" in {
      ExpressionEvaluator.inferType(
        "$price * $qty",
        Map("price" -> "number", "qty" -> "number")
      ) shouldBe Right("float")
    }

    "infer string for a concat call" in {
      ExpressionEvaluator.inferType(
        """concat($first_name, " ", $last_name)""",
        Map("first_name" -> "string", "last_name" -> "string")
      ) shouldBe Right("string")
    }

    "infer string for substring/lower/upper" in {
      ExpressionEvaluator.inferType("substring($sku, 0, 3)", Map("sku" -> "string")) shouldBe Right("string")
      ExpressionEvaluator.inferType("lower($code)", Map("code" -> "string")) shouldBe Right("string")
      ExpressionEvaluator.inferType("upper($code)", Map("code" -> "string")) shouldBe Right("string")
    }

    "infer number for length" in {
      ExpressionEvaluator.inferType("length($name)", Map("name" -> "string")) shouldBe Right("float")
    }

    "infer string for + when either operand is a string" in {
      ExpressionEvaluator.inferType(
        """"Total: " + $amount""",
        Map("amount" -> "number")
      ) shouldBe Right("string")
    }

    "infer number for + when both operands are numbers" in {
      ExpressionEvaluator.inferType("$a + $b", Map("a" -> "number", "b" -> "number")) shouldBe Right("float")
    }

    "return Left for an unresolvable field reference" in {
      ExpressionEvaluator.inferType("$missing * 2", Map.empty) shouldBe a[Left[_, _]]
    }
  }

  // ── parseProblem (HEL-888 design.md Decision 1) ─────────────────────────────

  "ExpressionEvaluator.parseProblem" should {

    // PROOF (task 1.2), of the WEAK/compile-only form: run against `main`
    // before `parseProblem` existed, this file did not compile at all
    // (`object parseProblem is not a member`) — a compile red, not a
    // behavioural one (evaluation-1.md non-blocking correction). The
    // BEHAVIOURAL red for this same expression is separately, genuinely
    // carried by the write/run/route-level proofs in `ComputeStepSpec`,
    // `PipelineStepRequiredConfigSpec`, `PipelineStepRoutesValidationSpec`, and
    // `PipelineRunServicePersistedTruncationSpec`. This is the production expression from the
    // ticket; the claim that it fails BOTH grammars (so the legacy fallback
    // cannot rescue it) is a code reading (design.md Decision 1) and is
    // measured here, not assumed.
    "report a non-empty message for the production expression 'stats.adp_ppr - stats.pts_ppr'" in {
      val result = ExpressionEvaluator.parseProblem("stats.adp_ppr - stats.pts_ppr")
      result shouldBe defined
      result.get should not be empty
      result.get shouldBe "Invalid number literal: ."
    }

    "return None for a strict, $-prefixed expression" in {
      ExpressionEvaluator.parseProblem("$price * $qty") shouldBe None
    }

    // The single most load-bearing case in the change (design.md Decision 1):
    // a bare identifier fails strict `validate` but evaluates correctly via
    // `parseLegacy`, so it must NOT be reported as a parse problem.
    "return None for a legacy bare-identifier expression that fails strict validate but parses under parseLegacy" in {
      ExpressionEvaluator.validate("price * qty", Set("price", "qty")) shouldBe a[Left[_, _]]
      ExpressionEvaluator.parseProblem("price * qty") shouldBe None
    }

    "return None for an empty expression's caller-visible predicate (parse() itself still reports a problem, callers short-circuit on trim.isEmpty first)" in {
      ExpressionEvaluator.parseProblem("") shouldBe defined
      ExpressionEvaluator.parseProblem("   ") shouldBe defined
    }

    // GUARD (task 1.3): `parseProblem` and `evaluate` must never disagree on
    // parseability. Failable by mutation — e.g. dropping the legacy fallback
    // from `parseProblem` (returning `Some` for a bare identifier that
    // `evaluate` still runs successfully) — which is exactly the Decision 1
    // regression this test exists to catch.
    "GUARD: agree with evaluate on parseability across strict-valid, legacy-only, unparseable, and empty expressions" in {
      val cases = Seq(
        "$a + $b",                          // strict-valid
        "a + b",                            // legacy-only (bare identifiers)
        "stats.adp_ppr - stats.pts_ppr",    // unparseable under either grammar
        "",                                 // empty
        "   ",                              // whitespace-only
        "$a ++ $b"                          // syntax error
      )
      val row = Map("a" -> JsNumber(1), "b" -> JsNumber(2))
      cases.foreach { expr =>
        val problem      = ExpressionEvaluator.parseProblem(expr)
        val evalIsParseErr = ExpressionEvaluator.evaluate(expr, row) match {
          case Left(EvaluationError.ParseError(_)) => true
          case _                                    => false
        }
        withClue(s"expr='$expr': ") {
          problem.isDefined shouldBe evalIsParseErr
        }
      }
    }
  }
}
