package com.helio.domain.engine

import com.helio.domain.steps.{DedupeConfig, DedupeStep}
import com.helio.services.sources.WebhookPayloadReader
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.Arrays
import scala.util.Random

/** HEL-609 D2: the key of a row against the pipeline dedupe step on the same rows. */
class RowKeyHashSpec extends AnyWordSpec with Matchers {

  private val cols = Vector("k", "o.i")

  private def obj(json: String): JsObject = json.parseJson.asJsObject

  private def same(a: String, b: String, columns: Vector[String] = cols, maps: Set[String] = Set.empty): Boolean =
    Arrays.equals(RowKeyHash.of("s", columns, obj(a), maps), RowKeyHash.of("s", columns, obj(b), maps))

  private def stepSame(a: String, b: String, columns: Vector[String] = cols, maps: Set[String] = Set.empty): Boolean =
    DedupeStep.apply(Seq(a, b).map(r => PipelineRowJson.jsRowToRow(obj(r), maps)), DedupeConfig(columns, "first")).size == 1

  "the key of a row" should {
    "be equal exactly where the dedupe step sees one key" in {
      val equal = Vector(
        """{"k":1}""" -> """{"k":1.0}""", """{"k":1}""" -> """{"k":1e0}""", """{"k":0}""" -> """{"k":-0.00}""",
        """{"k":100}""" -> """{"k":1E+2}""", """{"k":"a","x":1}""" -> """{"x":2,"k":"a"}""", """{"k":null,"o":{"i":1}}""" -> """{"o":{"i":1}}""",
        """{"k":[1,2]}""" -> """{"k":"[1,2]"}""", """{"o":{"i":"é"}}""" -> """{"o":{"i":"é"}}"""
      )
      val different = Vector(
        """{"k":1}""" -> """{"k":"1"}""", """{"k":"a"}""" -> """{"k":"A"}""", """{"k":"a"}""" -> """{"k":"a "}""",
        """{"k":""}""" -> """{"k":null,"o":{"i":0}}""", """{"k":true}""" -> """{"k":"true"}""", """{"k":true}""" -> """{"k":false}""",
        """{"k":1.5}""" -> """{"k":1.25}""", """{"k":"a","o":{"i":"b"}}""" -> """{"k":"b","o":{"i":"a"}}""",
        """{"k":"ab","o":{"i":""}}""" -> """{"k":"a","o":{"i":"b"}}""", """{"k":[1,2]}""" -> """{"k":[1,3]}"""
      )
      equal.foreach { case (a, b) => withClue(s"$a = $b")(same(a, b) shouldBe true); withClue(s"step $a = $b")(stepSame(a, b) shouldBe true) }
      different.foreach { case (a, b) => withClue(s"$a != $b")(same(a, b) shouldBe false); withClue(s"step $a != $b")(stepSame(a, b) shouldBe false) }
    }

    "take a map column as its text" in {
      val maps = Set("m")
      same("""{"m":{"x":1}}""", """{"m":{"x":1}}""", Vector("m"), maps) shouldBe true
      same("""{"m":{"x":1}}""", """{"m":{"y":1}}""", Vector("m"), maps) shouldBe false
    }

    "differ from the step in two ways only: rows with no key, and numbers past floating point" in {
      val none = RowKeyHash.of("s", cols, obj("""{"a":1}"""), Set.empty)
      none shouldBe new Array[Byte](RowKeyHash.Bytes)
      RowKeyHash.of("s", cols, obj("""{"k":null,"o":{}}"""), Set.empty) shouldBe none
      stepSame("""{"a":1}""", """{"a":2}""") shouldBe true
      same("""{"k":9007199254740992}""", """{"k":9007199254740993}""") shouldBe false
      stepSame("""{"k":9007199254740992}""", """{"k":9007199254740993}""") shouldBe true
    }

    "differ between sources, and never fail on an extreme exponent" in {
      RowKeyHash.of("s", cols, obj("""{"k":1}"""), Set.empty) should not be RowKeyHash.of("t", cols, obj("""{"k":1}"""), Set.empty)
      same("""{"k":100e2147483647}""", """{"k":1000e2147483646}""") shouldBe true
    }

    "be the same at ingest and from the stored text under the stored shape" in {
      val random = new Random(609)
      def value(): String = random.nextInt(8) match {
        case 0 => "null"
        case 1 => random.nextBoolean().toString
        case 2 => s"${random.nextInt(50)}.${random.nextInt(10)}0"
        case 3 => s"${random.nextInt(9) + 1}e${random.nextInt(30)}"
        case 4 => JsString(random.alphanumeric.take(random.nextInt(4)).mkString + "é\"\\\n").compactPrint
        case 5 => s"[${random.nextInt(9)}.00,{\"z\":1e3,\"a\":\"x\"}]"
        case 6 => s"""{"q${random.nextInt(1000)}":1E2}"""
        case _ => "-0.000"
      }
      val body = (1 to 200).map(_ => s"""{"k":${value()},"o":{"i":${value()}}}""").mkString("[", ",", "]")
      val bytes = ByteString(body)
      val Right(payload) = WebhookPayloadReader.readIncremental(bytes, None, JsonFlattener.KnownPaths(Set.empty, Set.empty), Some("s" -> cols)): @unchecked
      val facts  = payload.incremental.get
      val stored = WebhookPayloadReader.parseStored(payload.rows).asInstanceOf[JsArray].elements
      facts.rowKeys.get shouldBe RowKeyHash.ofRows("s", cols, stored, facts.mapPaths).keys
      facts.rowKeys.get.length shouldBe 200 * RowKeyHash.Bytes
      // The sender's own text gives the same keys: the canonical stored form changes none.
      facts.rowKeys.get shouldBe RowKeyHash.ofRows("s", cols, body.parseJson.asInstanceOf[JsArray].elements, facts.mapPaths).keys
    }

    // HEL-2320: what counts as a value for a column is what the key compares.
    "name the columns a value was found in, over the rows not skipped" in {
      val rows = Vector("""{"a":"x","b":null}""", """{"b":"","c":{}}""", """{"d":false,"e":0}""").map(obj)
      val all  = Vector("a", "b", "c", "d", "e", "f")
      RowKeyHash.ofRows("s", all, rows, Set.empty).columnsWithValue.toSet shouldBe Set("a", "b", "d", "e")
      RowKeyHash.ofRows("s", all, rows, Set.empty, skipped = 2).columnsWithValue.toSet shouldBe Set("d", "e")
    }
  }
}
