package com.helio.domain.steps

import com.helio.domain.steps.ConvertFormatTestSupport.cfg
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.util.Random

/** HEL-1105 (design.md D4/D5): standalone unit-test spec for the `convertformat` op's
 *  conversion logic, mirroring `SplitTextStepSpec`'s "intentionally standalone" precedent --
 *  the conversion functions are tested directly, with one engine-level test (task 4.3)
 *  confirming the failure actually surfaces through `StepExecutionException`. No ScalaCheck
 *  dependency exists in this project's test scope -- the "property-style" tests (task 4.1) are a
 *  hand-rolled seeded-`Random` generator loop instead. */
class ConvertFormatStepSpec extends AnyWordSpec with Matchers {

  // ── D4: CSV <-> JSON round trip ──────────────────────────────────────────

  "ConvertFormatStep.apply (csv -> json)" should {

    "converts simple CSV to a JSON array of string-valued objects, keys in header order" in {
      val rows   = Seq(Map[String, Any]("content" -> "a,b\n1,2\n3,4"))
      val result = ConvertFormatStep.apply(rows, cfg("content", "csv", "json"))
      result.head("content") shouldBe """[{"a":"1","b":"2"},{"a":"3","b":"4"}]"""
    }

    "handles commas, doubled quotes and an embedded newline inside a quoted field" in {
      val csv    = "name,note\n\"Smith, John\",\"He said \"\"hi\"\"\nand left\""
      val rows   = Seq(Map[String, Any]("content" -> csv))
      val result = ConvertFormatStep.apply(rows, cfg("content", "csv", "json"))
      val json   = result.head("content").asInstanceOf[String].parseJson
      json shouldBe JsArray(
        JsObject("name" -> JsString("Smith, John"), "note" -> JsString("He said \"hi\"\nand left"))
      )
    }

    "handles CRLF row separators identically to LF" in {
      val lf   = Seq(Map[String, Any]("content" -> "a,b\n1,2"))
      val crlf = Seq(Map[String, Any]("content" -> "a,b\r\n1,2"))
      ConvertFormatStep.apply(lf, cfg("content", "csv", "json")).head("content") shouldBe
        ConvertFormatStep.apply(crlf, cfg("content", "csv", "json")).head("content")
    }

    "header-only CSV converts to an empty array (documented lossy case)" in {
      val rows   = Seq(Map[String, Any]("content" -> "a,b"))
      val result = ConvertFormatStep.apply(rows, cfg("content", "csv", "json"))
      result.head("content") shouldBe "[]"
    }

    "empty string converts to an empty array" in {
      val rows   = Seq(Map[String, Any]("content" -> ""))
      val result = ConvertFormatStep.apply(rows, cfg("content", "csv", "json"))
      result.head("content") shouldBe "[]"
    }
  }

  "ConvertFormatStep.apply (json -> csv)" should {

    "converts an array of string-valued objects to header + rows, no trailing newline" in {
      val rows   = Seq(Map[String, Any]("content" -> """[{"a":"1","b":"2"},{"a":"3","b":"4"}]"""))
      val result = ConvertFormatStep.apply(rows, cfg("content", "json", "csv"))
      result.head("content") shouldBe "a,b\n1,2\n3,4"
    }

    "quotes a field iff it contains a comma, quote, CR or LF, doubling internal quotes" in {
      val rows   = Seq(Map[String, Any]("content" -> """[{"note":"He said \"hi\", then left\nfor real"}]"""))
      val result = ConvertFormatStep.apply(rows, cfg("content", "json", "csv"))
      result.head("content") shouldBe "note\n\"He said \"\"hi\"\", then left\nfor real\""
    }

    "an empty array converts to an empty string" in {
      val rows   = Seq(Map[String, Any]("content" -> "[]"))
      val result = ConvertFormatStep.apply(rows, cfg("content", "json", "csv"))
      result.head("content") shouldBe ""
    }

    // HEL-1105 skeptic-final-2.md: the header must follow the FIRST object's own key order, not
    // an alphabetically-sorted order. 5 keys (>4) deliberately -- Scala's small-Map
    // specializations (Map1..Map4) happen to preserve insertion order up to 4 entries, which
    // would mask a regression back to an unordered/sorted `Map`-backed implementation.
    "header follows the first object's own key order, not alphabetical, with more than 4 keys" in {
      val rows   = Seq(Map[String, Any]("content" -> """[{"z":"1","m":"2","a":"3","q":"4","b":"5"}]"""))
      val result = ConvertFormatStep.apply(rows, cfg("content", "json", "csv"))
      result.head("content") shouldBe "z,m,a,q,b\n1,2,3,4,5"
    }
  }

  "CSV <-> JSON round trip" should {

    "csv -> json -> csv reproduces the canonical form, every cell byte-identical" in {
      val csv = "name,note\n\"Smith, John\",\"He said \"\"hi\"\"\nand left\"\nJane,plain"
      val toJson = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> csv)), cfg("content", "csv", "json")).head("content").asInstanceOf[String]
      val back   = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> toJson)), cfg("content", "json", "csv")).head("content").asInstanceOf[String]
      // canonical(csv): CRLF-free, LF row separators, quote only where required.
      back shouldBe "name,note\n\"Smith, John\",\"He said \"\"hi\"\"\nand left\"\nJane,plain"
    }

    "json -> csv -> json is structurally equal (same keys, order, string values)" in {
      val json = """[{"a":"1","b":"x,y"},{"a":"2","b":"z"}]"""
      val toCsv = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> json)), cfg("content", "json", "csv")).head("content").asInstanceOf[String]
      val back  = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> toCsv)), cfg("content", "csv", "json")).head("content").asInstanceOf[String]
      back.parseJson shouldBe json.parseJson
    }

    // HEL-1105 skeptic-final-2.md: the exact regression the skeptic's probe found on unmutated
    // code -- `z,y,x,w,v` reordered to `v,w,x,y,z` in BOTH directions, via spray-json's
    // `JsObject`/`JsonParser` both building a `TreeMap` (always alphabetically sorted,
    // unconditionally -- not just a >4-entry small-map artifact). 5 columns (>4), deliberately
    // reverse-alphabetical so any residual sorting is immediately visible.
    "csv -> json -> csv reproduces a non-alphabetical, more-than-4-column header exactly" in {
      val csv    = "z,y,x,w,v\n1,2,3,4,5\n6,7,8,9,10"
      val toJson = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> csv)), cfg("content", "csv", "json")).head("content").asInstanceOf[String]
      val back   = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> toJson)), cfg("content", "json", "csv")).head("content").asInstanceOf[String]
      back shouldBe csv
    }

    "json -> csv -> json preserves a non-alphabetical, more-than-4-key order" in {
      val json  = """[{"z":"1","y":"2","x":"3","w":"4","v":"5"}]"""
      val toCsv = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> json)), cfg("content", "json", "csv")).head("content").asInstanceOf[String]
      toCsv shouldBe "z,y,x,w,v\n1,2,3,4,5"
      val back  = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> toCsv)), cfg("content", "csv", "json")).head("content").asInstanceOf[String]
      back shouldBe json
    }

    "property: round trip holds over generated CSV-safe string cells" in {
      val rnd = new Random(42)
      val candidates = Vector("abc123", "has,comma", "has\"quote", "has\nnewline", "", "plain text", "a\"b\"c", ",,,")
      (1 to 50).foreach { _ =>
        val a = candidates(rnd.nextInt(candidates.length))
        val b = candidates(rnd.nextInt(candidates.length))
        val json  = JsArray(JsObject("x" -> JsString(a), "y" -> JsString(b))).compactPrint
        val toCsv = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> json)), cfg("content", "json", "csv")).head("content").asInstanceOf[String]
        val back  = ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> toCsv)), cfg("content", "csv", "json")).head("content").asInstanceOf[String]
        withClue(s"a=$a b=$b: ") { back.parseJson shouldBe json.parseJson }
      }
    }
  }

  // ── Task 4.4: config validation ──────────────────────────────────────────

  "ConvertFormatConfig.decode" should {
    "tolerantly decode a legacy/unconfigured row without throwing" in {
      noException should be thrownBy ConvertFormatConfig.decode("{}")
      ConvertFormatConfig.decode("{}") shouldBe ConvertFormatConfig("", "", "", "")
    }

    "outputField defaults to field when absent" in {
      ConvertFormatConfig.decode("""{"field":"content","from":"csv","to":"json"}""") shouldBe
        ConvertFormatConfig("content", "csv", "json", "content")
    }

    "outputField is honored when present and distinct" in {
      ConvertFormatConfig.decode("""{"field":"content","from":"csv","to":"json","outputField":"out"}""") shouldBe
        ConvertFormatConfig("content", "csv", "json", "out")
    }
  }

  "ConvertFormatConfig.pairError (write-path)" should {
    "accepts every supported pair" in {
      ConvertFormatStep.SupportedPairs.foreach { case (f, t) =>
        ConvertFormatConfig.pairError(s"""{"field":"c","from":"$f","to":"$t"}""") shouldBe None
      }
    }

    "rejects a cross pair" in {
      ConvertFormatConfig.pairError("""{"field":"c","from":"csv","to":"markdown"}""") shouldBe defined
    }

    "rejects from == to" in {
      ConvertFormatConfig.pairError("""{"field":"c","from":"csv","to":"csv"}""") shouldBe defined
    }

    "does not reject a partially-configured draft (either key absent)" in {
      ConvertFormatConfig.pairError("""{"field":"c","from":"csv"}""") shouldBe None
      ConvertFormatConfig.pairError("""{"field":"c"}""") shouldBe None
      ConvertFormatConfig.pairError("{}") shouldBe None
    }
  }

  "ConvertFormatStep.companion.requiredConfigProblems" should {
    "flags a missing field" in {
      ConvertFormatStep.companion.requiredConfigProblems("""{"from":"csv","to":"json"}""") should not be empty
    }

    "flags an unsupported pair" in {
      val problems = ConvertFormatStep.companion.requiredConfigProblems("""{"field":"c","from":"csv","to":"markdown"}""")
      problems should not be empty
      problems.mkString should include("unsupported from/to pair")
    }

    "is empty for a fully valid config" in {
      ConvertFormatStep.companion.requiredConfigProblems("""{"field":"c","from":"csv","to":"json"}""") shouldBe empty
    }
  }
}
