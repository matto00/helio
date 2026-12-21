package com.helio.domain.engine

import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.InferenceResults.unwrap
import com.helio.testsupport.{BoundaryBatches, LegacyFlattening, RestBatchHarness}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2205: the two limits are exact on both sides, for plain, control and escaped characters, at the last depth level, over rows that share names, and when
 *  the classification pass alone refuses. The costs of the batches are counted in `BoundaryBatches` by plain string building, not by the code under test. */
class FlattenedNameBoundarySpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private val harness                                    = new RestBatchHarness
  private val Refusal                                    = SourceReadLimits.NestedNamesTooLongMessage

  /** The schema, the row and the preview of one accepted object name the same columns. */
  private def shouldAgreeOnColumns(row: JsObject, columns: Int): Unit = {
    val mapPaths = unwrap(JsonFlattener.detectMapPaths(Vector(row)))
    val schema   = unwrap(SchemaInferenceEngine.inferSchemaFromRows(Vector(row))).fields.map(_.name).toSet
    schema should have size columns
    PipelineRowJson.jsRowToRow(row, mapPaths).keySet shouldBe schema
    JsonFlattener.flattenJsObject(row, mapPaths).fields.keySet shouldBe schema
  }

  private def shouldRefuseEverywhere(row: JsObject): Unit = {
    JsonFlattener.detectMapPaths(Vector(row)) shouldBe Left(Refusal)
    SchemaInferenceEngine.inferSchemaFromRows(Vector(row)) shouldBe Left(Refusal)
  }

  private def shouldRefuseOnTheReadPaths(rows: JsValue): Unit = {
    harness.inferred(rows) shouldBe Left(Refusal)
    val load = harness.loaded(rows)
    load.failed.get shouldBe a[SourceReadLimitException]
    // A run reports an exception's message as is: it names the source and quotes no key.
    load.failed.get.getMessage shouldBe SourceReadLimits.forSource("hel2205-src", Refusal)
  }

  private val limit = SourceReadLimits.MaxNestedNameExcessChars

  "The repeated-text limit" should {
    val variants = Seq(
      "plain letters"            -> (("k" * 121), 6),
      "control characters (6)"   -> (("\u0001" * 20), 7),
      "quotes and backslashes (2)" -> (("\"\\" * 30), 7)
    )
    variants.foreach { case (label, (key, width)) =>
      s"be exact at 4,194,304 and refuse one character more: $label" in {
        val atLimit = BoundaryBatches.atRepeatedLimit(key, width)
        val over    = BoundaryBatches.atRepeatedLimit(key, width, extra = 1)
        BoundaryBatches.repeatedCost(Seq(atLimit)) shouldBe limit
        BoundaryBatches.repeatedCost(Seq(over)) shouldBe limit + 1
        shouldAgreeOnColumns(atLimit, BoundaryBatches.FieldsAtLimit)
        shouldRefuseEverywhere(over)
      }
    }
    "refuse one character more through the read paths with the same text" in {
      shouldRefuseOnTheReadPaths(JsArray(BoundaryBatches.atRepeatedLimit("k" * 121, 6, extra = 1)))
    }
    "accept the batch at the limit through the read paths" in {
      val atLimit = JsArray(BoundaryBatches.atRepeatedLimit("k" * 121, 6))
      // Assert on the refusal text first: a wrong result would otherwise be formatted as a 65,536-field value.
      val inferred = harness.inferred(atLimit)
      withClue(s"inference refused: ${inferred.left.toOption}: ")(inferred.isRight shouldBe true)
      inferred.toOption.get.fields.size shouldBe BoundaryBatches.FieldsAtLimit
      val load = harness.loaded(atLimit)
      withClue(s"load failed: ${load.failed.toOption.map(_.getMessage)}: ")(load.isSuccess shouldBe true)
      load.get.head.size shouldBe BoundaryBatches.FieldsAtLimit
    }
    "count the names of rows together, not row by row" in {
      // Two rows each at half the limit are at the limit together; a third character more is over.
      val half = BoundaryBatches.atRepeatedLimit("k" * 121, 6).fields.head._2.asJsObject.fields.take(BoundaryBatches.FieldsAtLimit / 2)
      val row  = JsObject("k" * 121 -> JsObject(half))
      BoundaryBatches.repeatedCost(Seq(row, row)) shouldBe limit
      unwrap(JsonFlattener.detectMapPaths(Vector(row, row))) shouldBe empty
      JsonFlattener.detectMapPaths(Vector(row, row, row)) shouldBe Left(Refusal)
    }
  }

  "The distinct-names limit" should {
    "be exact at 16,777,216 and refuse one character more" in {
      val atLimit = BoundaryBatches.atDistinctLimit()
      BoundaryBatches.distinctCost(Seq(atLimit)) shouldBe SourceReadLimits.MaxDistinctNestedNameChars
      BoundaryBatches.repeatedCost(Seq(atLimit)) shouldBe 0L
      unwrap(JsonFlattener.detectMapPaths(Vector(atLimit))) shouldBe empty
      shouldRefuseEverywhere(BoundaryBatches.atDistinctLimit(extra = 1))
    }
    "count names at the last depth level" in {
      val atLimit = BoundaryBatches.atDistinctLimitDeep()
      BoundaryBatches.distinctCost(Seq(atLimit)) shouldBe SourceReadLimits.MaxDistinctNestedNameChars
      unwrap(JsonFlattener.detectMapPaths(Vector(atLimit))) shouldBe empty
      val over = BoundaryBatches.atDistinctLimitDeep(extra = 1)
      BoundaryBatches.distinctCost(Seq(over)) shouldBe SourceReadLimits.MaxDistinctNestedNameChars + 1
      shouldRefuseEverywhere(over)
    }
    "count rows that share the same names once" in {
      val shared = BoundaryBatches.atDistinctLimit().fields.head._2.asJsObject.fields.take(16384)
      val row    = JsObject("p" * 59 -> JsObject(shared))
      BoundaryBatches.distinctCost(Seq(row)) shouldBe 16384L * 64L
      // 100 rows would be 104 million if each row's names were counted again.
      val rows = Vector.fill(100)(row)
      unwrap(JsonFlattener.detectMapPaths(rows)) shouldBe empty
      unwrap(SchemaInferenceEngine.inferSchemaFromRows(rows)).fields should have size 16384
    }
  }

  "The repeated-text limit at the last depth level" should {
    "refuse many rows whose only long names are fields at depth 9, and accept fewer" in {
      val over  = BoundaryBatches.deepSharedRows(45000)
      val under = BoundaryBatches.deepSharedRows(40000)
      BoundaryBatches.repeatedCost(over) should be > limit
      BoundaryBatches.repeatedCost(under) should be < limit
      BoundaryBatches.distinctCost(over) should be < 10000L
      JsonFlattener.detectMapPaths(over) shouldBe Left(Refusal)
      unwrap(JsonFlattener.detectMapPaths(under)) shouldBe empty
    }
  }

  "The names of objects" should {
    "count like the names of fields: empty-object children alone are refused by the repeated-text limit" in {
      val row = BoundaryBatches.emptyObjectChildren
      BoundaryBatches.repeatedCost(Seq(row)) should be > limit
      BoundaryBatches.distinctCost(Seq(row)) should be < SourceReadLimits.MaxDistinctNestedNameChars
      shouldRefuseEverywhere(row)
    }
  }

  "Classification alone" should {
    "refuse a batch whose walk pass sees almost nothing: a literal a.b hiding a nested a > b" in {
      val rows = BoundaryBatches.classificationOnly
      BoundaryBatches.repeatedCost(rows.map(r => JsObject(r.fields.filter(_._1 != "a")))) shouldBe 0L
      JsonFlattener.detectMapPaths(rows) shouldBe Left(Refusal)
      shouldRefuseOnTheReadPaths(JsArray(rows))
    }
  }

  "A flat batch" should {
    "never be refused, however long its key: one 1,000,000-character key infers in a moment" in {
      val started = System.nanoTime()
      val schema  = unwrap(SchemaInferenceEngine.inferSchemaFromRows(Vector(JsObject(("a" * 1000000) -> JsNumber(1)))))
      schema.fields should have size 1
      schema.fields.head.displayName should have length 1000000
      ((System.nanoTime() - started) / 1000000L) should be < 20000L
    }
  }

  "Removing duplicate paths" should {
    "take time proportional to the row: 80,000 nested fields flatten in a moment, with the same leaves" in {
      val row  = JsObject("p" -> JsObject((0 until 80000).map(i => f"f$i%05d" -> (JsNumber(i): JsValue)).toMap))
      val maps = unwrap(JsonFlattener.detectMapPaths(Vector(row)))
      val t0   = System.nanoTime()
      val out  = JsonFlattener.leaves(row, maps)
      // The quadratic fold took 11.5 s here; the hashed one takes a fraction of a second.
      ((System.nanoTime() - t0) / 1000000L) should be < 4000L
      out should have size 80000
      out.map(_._1) shouldBe out.map(_._1).sorted
      out.head shouldBe ("p.f00000" -> JsNumber(0))
    }
  }

  "A large ordinary nested batch" should {
    "flatten as the unbounded code did: 25,000 rows of 60 fields with 40-character names" in {
      val row  = JsObject("stats" -> JsObject((0 until 60).map(i => (f"field_$i%02d" + "y" * 26) -> (JsNumber(i): JsValue)).toMap))
      val rows = Vector.fill(25000)(row)
      val maps = unwrap(JsonFlattener.detectMapPaths(rows))
      maps shouldBe LegacyFlattening.detectMapPaths(rows)
      val expected = LegacyFlattening.leaves(row, maps)
      expected.head._1 should have length 40
      rows.foreach(r => JsonFlattener.leaves(r, maps) shouldBe expected)
    }
  }
}
