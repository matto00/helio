package com.helio.domain.engine

import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{RestBatchHarness, SameHashNames}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.util.Try

/** HEL-2212: a batch in which more than 8 different column names share one hash code is refused, before any hashed map is built from them. No clock is used:
 *  every input has nine to a few dozen names, and the answer is the refusal itself. The boundary, the names that are not columns and the unchanged
 *  ordinary reads are guards (they pass on today's code and must keep passing). */
class SameHashFlatteningSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private val harness                                    = new RestBatchHarness

  import SameHashNames._

  private val names9: Vector[String] = sameHash(9)
  private val names8: Vector[String] = sameHash(8)

  private def detect(rows: JsObject*): Either[String, Set[String]] = JsonFlattener.detectMapPaths(rows.toVector)

  private def refused(result: Either[String, _]): Unit = {
    withClue("the batch must be refused: ")(result.isLeft shouldBe true)
    val message = result.left.toOption.get
    SourceReadLimits.isLimitError(message) shouldBe true
    message should startWith(SourceReadLimits.HeaderSameHashPrefix)
    names9.foreach(n => message should not include n)
  }

  "detectMapPaths" should {
    "refuse one object with nine names that share a hash code" in refused(detect(obj(names9)))

    "refuse names that clash over the rows although no row has more than 8" in {
      val rows = names9.grouped(3).map(g => obj(g)).toSeq
      refused(detect(rows: _*))
    }

    "refuse nine clashing names inside a nested object" in refused(detect(JsObject("outer" -> obj(names9))))

    "refuse names that clash only as full dotted names" in {
      val names = dotted(4).take(9)
      names.map(_.hashCode).distinct should have size 1
      refused(detect(names.map(nested): _*))
    }

    "refuse the same, spread over a nested level" in refused(detect(JsObject("a" -> obj(names9.take(5))), JsObject("a" -> obj(names9.drop(5)))))

    "refuse nine clashing names at the last level the flattener reads, scalars or objects (the depth bound makes those leaves)" in {
      def underParents(inner: JsObject): JsObject = (0 until JsonFlattener.MaxDepth - 1).foldLeft(inner)((o, i) => JsObject(s"p$i" -> o))
      refused(detect(underParents(obj(names9))))
      refused(detect(underParents(JsObject(names9.map(n => n -> (JsObject("z" -> JsNumber(1)): JsValue)).toMap))))
      detect(underParents(JsObject(names9.take(8).map(n => n -> (JsObject("z" -> JsNumber(1)): JsValue)).toMap))).isRight shouldBe true
    }

    "give the same message for every route in" in {
      detect(obj(names9)) shouldBe detect(JsObject("outer" -> obj(names9)))
    }

    "accept exactly 8 names that share a hash code, in every row (the boundary: guard)" in {
      detect(Seq.fill(5)(obj(names8)): _*).isRight shouldBe true
      detect(JsObject("outer" -> obj(names8))).isRight shouldBe true
    }

    "accept nine clashing parents that each hold a differently named field (guard: a parent is not a column)" in {
      val rows = names9.zipWithIndex.map { case (parent, i) => JsObject(parent -> JsObject(s"field_$i" -> JsNumber(i))) }
      detect(rows: _*).isRight shouldBe true
    }

    "accept clashing keys that are data under a map path (guard)" in {
      // 40 rows whose `byId` object holds a few keys of their own: a map, so its keys are one JSON text, never columns
      val rows = (0 until 40).map(i => JsObject("byId" -> obj(Vector(names9(i % 9) + "x", s"id_$i"))))
      detect(rows: _*).isRight shouldBe true
    }

    "accept clashing keys inside an array (guard)" in {
      detect(JsObject("items" -> JsArray(obj(names9)))).isRight shouldBe true
    }

    "flatten an ordinary wide object exactly as before (guard)" in {
      val wide = obj(plain(5000))
      detect(wide).map(_.size) shouldBe Right(0)
      JsonFlattener.leaves(wide, Set.empty).map(_._1) shouldBe plain(5000).sorted
    }
  }

  "REST schema inference and a run's engine load" should {
    "refuse nine names that share a hash code, with the same fixed message" in {
      val reply = JsArray(obj(names9))
      refused(harness.inferred(reply))
      val loaded = harness.loaded(reply)
      loaded.failed.toOption.exists(_.isInstanceOf[SourceReadLimitException]) shouldBe true
      loaded.failed.get.getMessage should include(SourceReadLimits.HeaderSameHashPrefix)
      names9.foreach(n => loaded.failed.get.getMessage should not include n)
    }

    "refuse clashing names spread over rows, nested, and clashing as full names only" in {
      refused(harness.inferred(JsArray(names9.grouped(3).map(g => obj(g): JsValue).toVector)))
      refused(harness.inferred(JsArray(JsObject("outer" -> obj(names9)))))
      refused(harness.inferred(JsArray(dotted(4).take(9).map(n => nested(n): JsValue))))
      Try(harness.loaded(JsArray(dotted(4).take(9).map(n => nested(n): JsValue)))).get.failed.get shouldBe a[SourceReadLimitException]
    }

    "read exactly 8 clashing names as before (guard)" in {
      val inferred = harness.inferred(JsArray(obj(names8)))
      inferred.isRight shouldBe true
      inferred.toOption.get.fields.map(_.name).toSet shouldBe names8.toSet
      harness.loaded(JsArray(obj(names8))).get.head.keySet shouldBe names8.toSet
    }
  }
}
