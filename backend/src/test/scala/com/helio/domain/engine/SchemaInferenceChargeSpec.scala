package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2215 D2/D3: inference reports its counted reply to a [[SchemaCharge]] BEFORE the column list is built, and a refusal stops the build. */
class SchemaInferenceChargeSpec extends AnyWordSpec with Matchers {

  private val rows: Vector[JsValue] = Vector(
    """{"a":1,"b":{"c":"x","d":true}}""".parseJson,
    """{"a":2,"b":{"c":"y","d":false},"e":null}""".parseJson
  )

  private final class Recording extends SchemaCharge {
    var seen: Option[(Int, Long)] = None
    var built                     = false
    def around[A](columns: Int, columnNameChars: Long)(build: => A): Either[String, A] = {
      seen = Some((columns, columnNameChars))
      val a = build
      built = true
      Right(a)
    }
  }

  "inference with a charge" should {
    "report the counted columns and name characters, then return the same schema as the uncharged call" in {
      val charge = new Recording
      val out    = SchemaInferenceEngine.inferSchemaFromRows(rows, charge)
      out shouldBe SchemaInferenceEngine.inferSchemaFromRows(rows)
      charge.seen shouldBe Some((out.toOption.get.fields.size, out.toOption.get.fields.map(_.name.length.toLong).sum))
    }

    "return the charge's refusal as is" in {
      val refuse = new SchemaCharge {
        def around[A](columns: Int, columnNameChars: Long)(build: => A): Either[String, A] = Left("refused")
      }
      SchemaInferenceEngine.inferSchemaFromRows(rows, refuse) shouldBe Left("refused")
    }

    "never call the charge when the column cap refuses first" in {
      var called = false
      val charge = new SchemaCharge {
        def around[A](columns: Int, columnNameChars: Long)(build: => A): Either[String, A] = { called = true; Right(build) }
      }
      val wide = JsObject((0 until SchemaReadLimits.MaxReplyColumns + 1).map(i => s"f$i" -> JsNumber(1)).toMap)
      SchemaInferenceEngine.inferSchemaFromRows(Vector(wide), charge) shouldBe Left(SchemaReadLimits.TooManyColumnsMessage)
      called shouldBe false
    }
  }
}
