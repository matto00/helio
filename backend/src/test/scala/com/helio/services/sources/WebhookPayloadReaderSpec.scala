package com.helio.services.sources

import com.helio.services.sources.WebhookPayloadReader._
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.util.Try

/** HEL-604: the pure bytes-to-rows step at its boundaries (the statuses on the wire are `WebhookIngestBoundsSpec`). */
class WebhookPayloadReaderSpec extends AnyWordSpec with Matchers {

  private def read(body: String, selector: Option[String] = None) = WebhookPayloadReader.read(ByteString(body), selector)

  private def deep(levels: Int): String = """{"a":""" * levels + "1" + "}" * levels

  /** Stored text as the engine reads it. */
  private def stored(rows: String): JsValue = JsonParser(ParserInput(rows), StoredParserSettings)

  "WebhookPayloadReader" should {
    "accept 64 levels and refuse 65" in {
      read(deep(64)).isRight shouldBe true
      read(deep(65)) shouldBe Left(NotJson)
    }

    "accept a surrogate pair and refuse either half alone or in the wrong order" in {
      read("""[{"a":"😀"}]""").isRight shouldBe true
      for (bad <- Vector("\\ud83d", "\\ude00", "\\ude00\\ud83d", "\\ud83d\\ud83d"))
        read(s"""[{"a":"x${bad}y"}]""") shouldBe Left(BadCharacters)
    }

    // The invariant behind the refusals: what is accepted is stored as text and parsed again by every preview and run
    // (`JsonParser` with `StoredParserSettings`, as `EnginePreReadOps` does), so it must come back as it was sent.
    "parse every accepted character back from the stored text, sent as an escape in a name and in a value" in {
      // The escape of one BMP code (a lone surrogate included), between two letters.
      def escaped(code: Int): String = "a\\u%04xb".format(code)
      val positions = Vector[(String, Int => String, String => JsObject)](
        ("name", c => s"""[{"${escaped(c)}":1}]""", s => JsObject(s -> JsNumber(1))),
        ("value", c => s"""[{"v":"${escaped(c)}"}]""", s => JsObject("v" -> JsString(s)))
      )
      for ((position, body, row) <- positions) withClue(s"in a $position: ") {
        val results = (0 to 0xffff).map { code =>
          code -> read(body(code)).map(p => Try(stored(p.rows)).toOption.contains(JsArray(row("a" + code.toChar + "b"))))
        }
        results.collect { case (code, Right(false)) => f"U+$code%04X" } shouldBe empty
        val refused = results.collect { case (code, Left(rejection)) => code -> rejection }
        refused.map(_._2).distinct shouldBe Vector(BadCharacters)
        refused.map(_._1) shouldBe (0 +: (0xd800 to 0xdfff) :+ 0xffff)
      }
      val pair = read("""[{"a\ud83d\ude00":"b\ud83d\ude00"}]""").map(p => stored(p.rows))
      pair shouldBe Right(JsArray(JsObject("a\ud83d\ude00" -> JsString("b\ud83d\ude00"))))
    }

    // Sent as the character itself, not an escape. spray reads U+FFFF as end of input, so a body that is complete before one would be
    // accepted with whatever follows it silently dropped.
    "refuse a raw U+FFFF wherever it sits, and never store what came before it" in {
      val raw = 0xffff.toChar.toString
      for (body <- Vector(
          s"""[{"a":1}]$raw,{"a":2}]""",
          s"""{"a":1}$raw{"a":2}""",
          s"""[{"a":1}]$raw""",
          s"""$raw[{"a":1}]""",
          s"""[{"a":"x${raw}y"}]""",
          s"""[{"a${raw}":1}]"""
        )) withClue(body.replace(raw, "<FFFF>") + ": ")(read(body) shouldBe Left(BadCharacters))
    }

    // `StoredParserSettings` against the worst an accepted body can become: the longest canonical numbers, and the deepest single object.
    "read back the longest numbers it accepts, and a single object at the depth limit" in {
      // The last one's exponent is past 32 bits once printed in canonical form; Java still reads it.
      val longest = Vector("-" + "1" * 97 + "e9", "1" * 96 + "e-99", "-" + "9" * 88 + "e999999999", "9" * 87 + "e-999999999", "11e2147483647")
      val printed = longest.map { number =>
        withClue(s"$number: ") {
          number.length should be <= MaxNumberChars
          val payload = read(s"""[{"v":$number}]""")
          payload.map(p => stored(p.rows)) shouldBe Right(JsArray(JsObject("v" -> JsNumber(BigDecimal(number)))))
          payload.toOption.get.rows.length - """[{"v":}]""".length
        }
      }
      printed.max should (be > MaxNumberChars and be <= MaxNumberChars + 14)
      read(deep(64)).map(p => stored(p.rows)).isRight shouldBe true
    }

    // The parse-back check itself. No body is known to reach it with the settings above, so it is driven with a text that differs.
    "accept stored text only when it parses to the rows it came from" in {
      val rows     = Vector[JsValue](JsObject("v" -> JsNumber(1), "s" -> JsString("a")))
      val expected = JsonValueDigest.of(rows)
      readsBack("""[{"s":"a","v":1}]""", expected) shouldBe true
      for (other <- Vector(
          """[{"s":"a","v":2}]""",
          """[{"s":"a","v":1.0}]""",
          """[{"s":"a","v":"1"}]""",
          """[{"s":"a"}]""",
          """[{"s":"a","v":1},{}]""",
          """{"s":"a","v":1}""",
          """[{"s":"a","v":1}""",
          s"""[{"v":${"1" * (MaxNumberChars + 15)}}]"""
        )) withClue(other)(readsBack(other, expected) shouldBe false)
    }

    "refuse every parse failure, whatever its class, without quoting the body" in {
      read("""[{"a":1e99999999999}]""") shouldBe Left(NotJson)
      NotJson.message should not include "1e99999999999"
    }

    "store the selected rows compactly and infer their columns" in {
      val Right(payload) = read("""{"data":{"items":[ {"o":{"n":1}} , {"o":{"n":2}} ]}}""", Some("data.items")): @unchecked
      payload.rows.parseJson shouldBe """[{"o":{"n":1}},{"o":{"n":2}}]""".parseJson
      payload.rowCount shouldBe 2
      payload.byteCount shouldBe payload.rows.length
      payload.schema.map(_.map(_.name)) shouldBe Some(Vector("o.n"))
    }

    "keep the columns (no schema) for an empty delivery" in {
      read("[]").map(p => (p.rowCount, p.schema)) shouldBe Right((0, None))
    }

    "say the selector did not match, in fixed words" in {
      read("""{"a":1}""", Some("a.b")) shouldBe Left(SelectorMiss)
      read("""{"a":1}""", Some("zz")) shouldBe Left(SelectorMiss)
      read("""{"a":null}""", Some("a")) shouldBe Left(NotRows)
    }
  }
}
