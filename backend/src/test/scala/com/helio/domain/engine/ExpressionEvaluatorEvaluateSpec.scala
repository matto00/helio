package com.helio.domain.engine

import com.helio.domain.engine.ExpressionEvaluatorTestSupport.row
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** ExpressionEvaluator.evaluate (split out of ExpressionEvaluatorSpec). */
class ExpressionEvaluatorEvaluateSpec extends AnyWordSpec with Matchers {

  "ExpressionEvaluator.evaluate" should {

    "evaluate addition of two numbers" in {
      val result = ExpressionEvaluator.evaluate("1 + 2", Map.empty)
      result shouldBe Right(JsNumber(3.0))
    }

    "evaluate subtraction" in {
      ExpressionEvaluator.evaluate("10 - 3", Map.empty) shouldBe Right(JsNumber(7.0))
    }

    "evaluate multiplication" in {
      ExpressionEvaluator.evaluate("4 * 5", Map.empty) shouldBe Right(JsNumber(20.0))
    }

    "evaluate division" in {
      ExpressionEvaluator.evaluate("10 / 4", Map.empty) shouldBe Right(JsNumber(2.5))
    }

    "evaluate nested parenthesised expression" in {
      ExpressionEvaluator.evaluate("(2 + 3) * 4", Map.empty) shouldBe Right(JsNumber(20.0))
    }

    "evaluate operator precedence (* before +)" in {
      ExpressionEvaluator.evaluate("2 + 3 * 4", Map.empty) shouldBe Right(JsNumber(14.0))
    }


    "resolve a numeric $-prefixed field reference" in {
      val r = row("price" -> JsNumber(5.0), "quantity" -> JsNumber(3.0))
      ExpressionEvaluator.evaluate("$price * $quantity", r) shouldBe Right(JsNumber(15.0))
    }

    "resolve multi-column arithmetic with a numeric constant" in {
      val r = row("amount" -> JsNumber(100.0))
      ExpressionEvaluator.evaluate("$amount * 1.05", r) shouldBe Right(JsNumber(105.0))
    }

    "resolve a string $-prefixed field reference" in {
      val r = row("first" -> JsString("Hello"), "last" -> JsString("World"))
      ExpressionEvaluator.evaluate("""$first + " " + $last""", r) shouldBe Right(JsString("Hello World"))
    }


    "concatenate two string literals with +" in {
      ExpressionEvaluator.evaluate(""""foo" + "bar"""", Map.empty) shouldBe Right(JsString("foobar"))
    }

    "concatenate a number and a string" in {
      ExpressionEvaluator.evaluate("""42 + " items"""", Map.empty) shouldBe Right(JsString("42 items"))
    }

    "coerce a number to string when the other + operand is a string ($-prefixed)" in {
      val r = row("amount" -> JsNumber(5.0))
      ExpressionEvaluator.evaluate(""""Total: " + $amount""", r) shouldBe Right(JsString("Total: 5"))
    }

    "keep + numeric when both operands are numbers (not string concatenation)" in {
      val r = row("a" -> JsNumber(1.0), "b" -> JsNumber(2.0))
      ExpressionEvaluator.evaluate("$a + $b", r) shouldBe Right(JsNumber(3.0))
    }


    "concat joins multiple $-prefixed arguments as strings" in {
      val r = row("first_name" -> JsString("Ada"), "last_name" -> JsString("Lovelace"))
      ExpressionEvaluator.evaluate("""concat($first_name, " ", $last_name)""", r) shouldBe
        Right(JsString("Ada Lovelace"))
    }

    "substring extracts a range" in {
      val r = row("sku" -> JsString("ABC-1234"))
      ExpressionEvaluator.evaluate("substring($sku, 0, 3)", r) shouldBe Right(JsString("ABC"))
    }

    "substring clamps an out-of-range end index rather than erroring" in {
      val r = row("sku" -> JsString("AB"))
      ExpressionEvaluator.evaluate("substring($sku, 0, 999)", r) shouldBe Right(JsString("AB"))
    }

    "substring clamps an out-of-range start index to the string length (empty result, no error)" in {
      val r = row("sku" -> JsString("AB"))
      ExpressionEvaluator.evaluate("substring($sku, 10, 20)", r) shouldBe Right(JsString(""))
    }

    "substring on a non-string first argument is a TypeError" in {
      val r = row("amount" -> JsNumber(5.0))
      ExpressionEvaluator.evaluate("substring($amount, 0, 1)", r) match {
        case Left(_: EvaluationError.TypeError) => succeed
        case other                              => fail(s"Expected TypeError, got $other")
      }
    }

    "lower and upper change case" in {
      val r = row("code" -> JsString("ab12"))
      ExpressionEvaluator.evaluate("upper($code)", r) shouldBe Right(JsString("AB12"))
      ExpressionEvaluator.evaluate("lower($code)", row("code" -> JsString("AB12"))) shouldBe Right(JsString("ab12"))
    }

    "lower on a non-string argument is a TypeError" in {
      val r = row("amount" -> JsNumber(5.0))
      ExpressionEvaluator.evaluate("lower($amount)", r) match {
        case Left(_: EvaluationError.TypeError) => succeed
        case other                              => fail(s"Expected TypeError, got $other")
      }
    }

    "length returns the character count as a number" in {
      val r = row("name" -> JsString("Ada"))
      ExpressionEvaluator.evaluate("length($name)", r) shouldBe Right(JsNumber(3.0))
    }

    "length on a non-string argument is a TypeError" in {
      val r = row("amount" -> JsNumber(5.0))
      ExpressionEvaluator.evaluate("length($amount)", r) match {
        case Left(_: EvaluationError.TypeError) => succeed
        case other                              => fail(s"Expected TypeError, got $other")
      }
    }

    // ── numeric-strict / +-permissive coercion (design.md Decision 3/Decision in spec) ──

    "subtracting a string field is a TypeError (numeric ops are strict)" in {
      val r = row("amount" -> JsNumber(10.0), "label" -> JsString("x"))
      ExpressionEvaluator.evaluate("$amount - $label", r) match {
        case Left(_: EvaluationError.TypeError) => succeed
        case other                              => fail(s"Expected TypeError, got $other")
      }
    }

    "multiplying a string field is a TypeError" in {
      val r = row("qty" -> JsNumber(2.0), "label" -> JsString("x"))
      ExpressionEvaluator.evaluate("$qty * $label", r) match {
        case Left(_: EvaluationError.TypeError) => succeed
        case other                              => fail(s"Expected TypeError, got $other")
      }
    }

    "dividing by a string field is a TypeError" in {
      val r = row("amount" -> JsNumber(10.0), "label" -> JsString("x"))
      ExpressionEvaluator.evaluate("$amount / $label", r) match {
        case Left(_: EvaluationError.TypeError) => succeed
        case other                              => fail(s"Expected TypeError, got $other")
      }
    }


    "return DivisionByZero error for division by zero" in {
      ExpressionEvaluator.evaluate("10 / 0", Map.empty) match {
        case Left(EvaluationError.DivisionByZero(_)) => succeed
        case other => fail(s"Expected DivisionByZero, got $other")
      }
    }

    "return UnknownField error for missing $-prefixed field reference" in {
      ExpressionEvaluator.evaluate("$missing_field + 1", Map.empty) match {
        case Left(EvaluationError.UnknownField("missing_field", _)) => succeed
        case other => fail(s"Expected UnknownField, got $other")
      }
    }

    "return ParseError for malformed expression" in {
      ExpressionEvaluator.evaluate("* invalid", Map.empty) match {
        case Left(_: EvaluationError.ParseError) => succeed
        case other => fail(s"Expected ParseError, got $other")
      }
    }

    "return ParseError for empty expression" in {
      ExpressionEvaluator.evaluate("", Map.empty) match {
        case Left(_: EvaluationError.ParseError) => succeed
        case other => fail(s"Expected ParseError, got $other")
      }
    }

    "return TypeError when subtracting a string from a number" in {
      val r = row("s" -> JsString("hello"))
      ExpressionEvaluator.evaluate("$s - 1", r) match {
        case Left(_: EvaluationError.TypeError) => succeed
        case other => fail(s"Expected TypeError, got $other")
      }
    }

    "propagate null from a field as JsNull" in {
      val r = row("x" -> JsNull)
      ExpressionEvaluator.evaluate("$x + 1", r) shouldBe Right(JsNull)
    }

    "propagate null through a function call argument" in {
      val r = row("name" -> JsNull)
      ExpressionEvaluator.evaluate("upper($name)", r) shouldBe Right(JsNull)
    }

    // ── legacy fallback (design.md Decision 4) ──────────────────────────────

    "evaluate a stored bare-identifier expression identically to its pre-change output" in {
      val r = row("price" -> JsNumber(9.99), "qty" -> JsNumber(3.0))
      ExpressionEvaluator.evaluate("price * qty", r) shouldBe Right(JsNumber(29.97))
    }

    "still reject the same bare-identifier expression under strict validate()" in {
      // Proves the split: evaluate() tolerates it, validate() still flags it.
      ExpressionEvaluator.validate("price * qty", Set("price", "qty")) shouldBe
        Left("Column references require a '$' prefix")
    }

    "evaluate a legacy bare-identifier string-concat expression" in {
      val r = row("first" -> JsString("Ada"), "last" -> JsString("Lovelace"))
      ExpressionEvaluator.evaluate("""first + " " + last""", r) shouldBe Right(JsString("Ada Lovelace"))
    }
  }
}
