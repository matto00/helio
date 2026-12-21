package com.helio.domain.engine

import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{AllocationProbe, NestedNameBatches, RestBatchHarness}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.util.Try

/** HEL-2205: a small reply whose flattened names are huge is refused by every read path that flattens (REST inference and a run's engine load here; the
 *  preview route is in [[com.helio.api.FlattenedNameBoundPreviewSpec]]), and a refused batch builds almost none of the text. Each await is long: one
 *  inference of the 17,000-field batch takes about 16 s on unbounded code, and the specs must fail on the assertion, not on a timeout. */
class FlattenedNameBoundSeamSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private val harness                                    = new RestBatchHarness

  private def shouldRefuse(result: Either[String, _], key: String): Unit = {
    withClue("the batch must be refused with a read-limit message: ")(result.isLeft shouldBe true)
    val message = result.left.toOption.get
    SourceReadLimits.isLimitError(message) shouldBe true
    message should not include key
  }

  private def shouldRefuseLoad(result: Try[_], key: String): Unit = {
    withClue("a run's load must fail with the read-limit exception: ")(result.failed.toOption.exists(_.isInstanceOf[SourceReadLimitException]) shouldBe true)
    result.failed.get.getMessage should not include key
  }

  "REST schema inference" should {
    "refuse one 2,000-character key over 17,000 fields" in {
      shouldRefuse(harness.inferred(JsArray(NestedNameBatches.longKeyOverManyFields)), NestedNameBatches.longKey)
    }
    "refuse thousands of empty-object children under one long key" in {
      shouldRefuse(harness.inferred(JsArray(NestedNameBatches.longKeyOverEmptyObjects)), NestedNameBatches.longKey)
    }
    "refuse many rows that are each small but together over the limit" in {
      shouldRefuse(harness.inferred(JsArray(NestedNameBatches.manyRowsSharingALongKey)), "p" * 200)
    }
    "not refuse a flat row of very many long keys" in {
      harness.inferred(JsArray(NestedNameBatches.flatManyLongKeys)).isRight shouldBe true
    }
  }

  "A run's engine load of a REST source" should {
    "refuse one 2,000-character key over 17,000 fields" in {
      shouldRefuseLoad(harness.loaded(JsArray(NestedNameBatches.longKeyOverManyFields)), NestedNameBatches.longKey)
    }
    "refuse thousands of empty-object children under one long key" in {
      shouldRefuseLoad(harness.loaded(JsArray(NestedNameBatches.longKeyOverEmptyObjects)), NestedNameBatches.longKey)
    }
    "refuse many rows that are each small but together over the limit" in {
      shouldRefuseLoad(harness.loaded(JsArray(NestedNameBatches.manyRowsSharingALongKey)), "p" * 200)
    }
  }

  "Allocation" should {
    "stay a fraction of the name text for a refused batch" in {
      val rows           = Vector[JsValue](NestedNameBatches.longKeyOverManyFields)
      val nameChars      = NestedNameBatches.LongKeyLength.toLong * NestedNameBatches.ManyFields
      val (_, allocated) = AllocationProbe.onThisThread(Try(SchemaInferenceEngine.inferSchemaFromRows(rows)))
      withClue(s"allocated $allocated bytes for $nameChars characters of names: ")(allocated should be < (nameChars / 4))
    }
    "give a 4,000-character key's display name in under 1 MB" in {
      val (name, allocated) = AllocationProbe.onThisThread(SchemaInferenceEngine.displayName("a" * 4000))
      name.length shouldBe 4000
      withClue(s"allocated $allocated bytes: ")(allocated should be < (1024L * 1024L))
    }
  }
}
