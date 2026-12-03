package com.helio.domain.steps

import com.helio.domain.steps.ConvertFormatTestSupport.cfg
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.util.Random

/** The text <-> Markdown conversions of the `convertformat` op (split out of ConvertFormatStepSpec). */
class ConvertFormatStepMarkdownSpec extends AnyWordSpec with Matchers {

  // ── D5: text <-> Markdown round trip ─────────────────────────────────────

  private def toMarkdown(t: String): String =
    ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> t)), cfg("content", "text", "markdown")).head("content").asInstanceOf[String]

  "text -> markdown -> text round trip" should {

    def roundTrip(t: String): String = {
      val md = toMarkdown(t)
      ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> md)), cfg("content", "markdown", "text")).head("content").asInstanceOf[String]
    }

    "plain text with no special characters" in {
      roundTrip("hello world") shouldBe "hello world"
    }

    "Markdown-significant characters survive (headings, emphasis, links, leading spaces)" in {
      val t = "# not a heading\n*stars*\n[brackets](x)\n  leading spaces\nsingle line breaks"
      roundTrip(t) shouldBe t
    }

    "leading and trailing spaces and tabs" in {
      val t = "  \tleading and trailing\t  "
      roundTrip(t) shouldBe t
    }

    "blank lines are preserved as paragraph breaks" in {
      val t = "para one\n\npara two"
      roundTrip(t) shouldBe t
    }

    "a line of only spaces and tabs is fully encoded and round-trips" in {
      val t = "before\n   \t \nafter"
      roundTrip(t) shouldBe t
    }

    "a literal &#32; and &#9; in the input survive" in {
      val t = "value is &#32; and &#9; literally"
      roundTrip(t) shouldBe t
    }

    "a line ending in one literal backslash before a newline" in {
      val t = "line one\\\nline two"
      roundTrip(t) shouldBe t
    }

    "a line ending in two literal backslashes before a newline" in {
      val t = "line one\\\\\nline two"
      roundTrip(t) shouldBe t
    }

    "a line ending in three literal backslashes before a newline" in {
      val t = "line one\\\\\\\nline two"
      roundTrip(t) shouldBe t
    }

    "a text that is exactly one backslash" in {
      roundTrip("\\") shouldBe "\\"
    }

    "CRLF and CR line endings normalize to LF" in {
      roundTrip("a\r\nb\rc") shouldBe "a\nb\nc"
    }

    "property: round trip holds over generated strings (normalized to LF)" in {
      val rnd = new Random(7)
      val chars = ('a' to 'z').toVector ++ ('0' to '9').toVector ++
        Vector(' ', '\t', '\n', '\\', '&', '#', ';', '*', '_', '`', '[', ']', '(', ')', '>', '-', '.', '!')
      (1 to 100).foreach { _ =>
        val len = rnd.nextInt(20)
        val s   = (1 to len).map(_ => chars(rnd.nextInt(chars.length))).mkString
        val normalized = s.replace("\r\n", "\n").replace("\r", "\n")
        withClue(s"s=${s.map(c => if (c == '\n') "\\n" else c.toString).mkString}: ") {
          roundTrip(s) shouldBe normalized
        }
      }
    }
  }

  // ── D5: assertions on the INTERMEDIATE Markdown string itself ────────────
  // skeptic-final-1.md non-blocking note 1 (promoted to required, cycle 2): the round-trip
  // tests above are all blind to whether `textToMarkdown` actually emits valid hard-break/
  // escape syntax, because `markdownToText`'s generic fallback decodes a bare `\n` back to
  // `\n` identically to how it decodes an escaped hard break -- a mutation that always joined
  // lines with a bare `\n` (never the documented `\` + `\n` hard break) left all 15 round-trip
  // tests green. These tests assert on `toMarkdown`'s OUTPUT directly, proving the capability
  // spec's own "text->markdown output SHALL render as the literal text" requirement and
  // design.md D5's join rule, independent of whether the decode side happens to tolerate the
  // mutation. Mutation evidence for both rules recorded in files-modified.md.
  "textToMarkdown (intermediate Markdown output)" should {

    "two adjacent non-empty lines are joined with a backslash hard break (\\ + \\n)" in {
      toMarkdown("a\nb") shouldBe "a\\\nb"
    }

    "a blank line between two lines is preserved as bare newlines, not a hard break" in {
      toMarkdown("a\n\nb") shouldBe "a\n\nb"
    }

    "three non-empty lines each get their own hard break" in {
      toMarkdown("a\nb\nc") shouldBe "a\\\nb\\\nc"
    }

    "leading and trailing spaces become &#32; tokens" in {
      toMarkdown(" a ") shouldBe "&#32;a&#32;"
    }

    "leading and trailing tabs become &#9; tokens" in {
      toMarkdown("\ta\t") shouldBe "&#9;a&#9;"
    }

    "a Markdown-significant character is backslash-escaped" in {
      toMarkdown("*a*") shouldBe "\\*a\\*"
    }

    "a heading-like line is escaped, not rendered as a real ATX heading" in {
      toMarkdown("# not a heading") shouldBe "\\# not a heading"
    }
  }
}
