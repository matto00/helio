package com.helio.services.sources

import com.helio.services.sources.WebhookPayloadReader._
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-604: the pure bytes-to-rows step at its boundaries (the statuses on the wire are `WebhookIngestBoundsSpec`). */
class WebhookPayloadReaderSpec extends AnyWordSpec with Matchers {

  private def read(body: String, selector: Option[String] = None) = WebhookPayloadReader.read(ByteString(body), selector)

  private def deep(levels: Int): String = """{"a":""" * levels + "1" + "}" * levels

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
