package com.helio.domain.connectors

import com.helio.testsupport.EchoSpellings
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-595: a protected value is redacted in any of its JSON or URL spellings, and a text without one is left as it was. */
class RestTokenRedactionSpec extends AnyWordSpec with Matchers {

  private val Value = "tk\"AA\\BB/CC+DD==<e>&'f %g"

  private def scrub(text: String, value: String = Value, more: Vector[String] = Vector.empty): String =
    RestTokenRedaction.scrub(RestTokenRedaction.attach(HttpRequest(), value, more), text)

  "RestTokenRedaction.scrub" should {

    EchoSpellings.all.foreach { case (label, spell) =>
      s"redact a value written $label" in {
        scrub(s"""{"m":"x ${spell(Value)} y ${spell(Value)}"}""") shouldBe """{"m":"x [redacted] y [redacted]"}"""
      }
    }

    "redact a value whose own characters look like escapes, written either way" in {
      val odd = """a\\b%25c\n-d"""
      scrub(s"<$odd>", odd) shouldBe "<[redacted]>"
      scrub(s"<${odd.replace("\\", "\\\\")}>", odd) shouldBe "<[redacted]>"
    }

    "redact every value, one inside or across another included" in {
      scrub("p abcdefgh-ijkl q ijkl-mnop r", "abcdefgh-ijkl", Vector("ijkl-mnop")) shouldBe "p [redacted] q [redacted] r"
      scrub("abcdefgh-ijkl-mnop.", "abcdefgh-ijkl", Vector("ijkl-mnop")) shouldBe "[redacted]."
    }

    "redact a value cut off at the very end, inside an escape included" in {
      val long = "abcdefgh/ij+kl"
      scrub("t abcdefgh", long) shouldBe "t [redacted]"
      scrub("t abcdefg", long) shouldBe "t abcdefg"
      Seq("\\", "\\u00", "%", "%2").foreach(tail => withClue(tail)(scrub(s"t abcdefgh$tail", long) shouldBe "t [redacted]"))
      scrub("t abcdefgh\\/ij\\u002", long) shouldBe "t [redacted]"
    }

    "leave a text without a value as it was" in {
      val text = """HTTP 400: {"error":"a\/b \u0041 %41 + tk\"AA other", "n":"ünï 😀"}"""
      scrub(text) shouldBe text
      RestTokenRedaction.scrub(HttpRequest(), text) shouldBe text
    }

    "leave a text as it was for a value that has no bytes to search for, and still redact the others" in {
      scrub("x \uFFFD y", "\uFFFD\uFFFD") shouldBe "x \uFFFD y"
      scrub("x abcdefgh y", "\uFFFD", Vector("abcdefgh")) shouldBe "x [redacted] y"
    }

    "take a long repetition cut off at the end, and leave one that cannot be the value" in {
      scrub("a" * 4096, "a" * 16383 + "b") shouldBe "[redacted]"
      scrub("a" * 4096, "b" + "a" * 16383) shouldBe "a" * 4096
      scrub("\\" * 4096, "\\" * 16383 + "b") shouldBe "[redacted]"
    }
  }
}
