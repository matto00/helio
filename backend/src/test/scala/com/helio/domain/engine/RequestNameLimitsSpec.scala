package com.helio.domain.engine

import com.helio.testsupport.{RequestCpu, SameHashNames}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.collection.immutable.SortedMap

/** HEL-2221: the shared same-hash name check and the map reader/writer that never build a hashed map of colliding names. */
class RequestNameLimitsSpec extends AnyWordSpec with Matchers {

  private def strings(names: Seq[String]): JsObject =
    RequestCpu.jsonObject(names.map(n => n -> (JsString("v"): JsValue)))

  "problem" should {
    "accept eight same-hash names and refuse nine, without quoting a name" in {
      RequestNameLimits.problem(SameHashNames.sameHash(8)) shouldBe None
      val refused = RequestNameLimits.problem(SameHashNames.sameHash(9))
      refused shouldBe Some(RequestNameLimits.Message)
      SameHashNames.sameHash(9).foreach(n => refused.get should not include n)
    }
    "accept many names that do not share a hash code" in {
      RequestNameLimits.problem(SameHashNames.plain(5000)) shouldBe None
    }
  }

  "jsonProblem" should {
    "count keys and string leaves together, at any depth" in {
      val names = SameHashNames.sameHash(9)
      val keys  = JsObject("a" -> JsObject("b" -> strings(names.take(5))), "c" -> JsArray(strings(names.slice(5, 7))))
      val leaf  = JsObject("x" -> JsArray(names.drop(7).map(n => JsString(n): JsValue): _*))
      RequestNameLimits.jsonProblem(JsObject("k" -> keys, "l" -> leaf)) shouldBe Some(RequestNameLimits.Message)
      RequestNameLimits.jsonProblem(keys) shouldBe None
    }
  }

  "readStringMap" should {
    "read like the default map format for ordinary names" in {
      val m = RequestNameLimits.readStringMap(JsObject("a" -> JsString("1"), "b" -> JsString("2")))
      m shouldBe Map("a" -> "1", "b" -> "2")
      m should not be a[SortedMap[_, _]]
    }
    "build a sorted map for same-hash names and write it back unchanged" in {
      val names = SameHashNames.sameHash(2000)
      val m     = RequestNameLimits.readStringMap(strings(names))
      m shouldBe a[SortedMap[_, _]]
      m.keySet shouldBe names.toSet
      RequestNameLimits.writeStringMap(m).fields.keySet shouldBe names.toSet
    }
    "refuse a non-string value as the default format does" in {
      an[DeserializationException] should be thrownBy RequestNameLimits.readStringMap(JsObject("a" -> JsNumber(1)))
    }
  }

  "DistinctNames.repeatedInOrder" should {
    "list the repeats in the order each is first repeated, exactly as `diff(distinct).distinct` did" in {
      val names = Vector("b", "a", "b", "a", "c", "c", "b")
      DistinctNames.repeatedInOrder(names) shouldBe Vector("b", "a", "c")
      DistinctNames.repeatedInOrder(names) shouldBe names.diff(names.distinct).distinct
      DistinctNames.repeatedInOrder(SameHashNames.sameHash(1000)) shouldBe empty
    }
  }

  "DistinctNames.duplicates" should {
    "list the repeated names sorted, once each" in {
      DistinctNames.duplicates(Vector("b", "a", "b", "c", "a", "b")) shouldBe Vector("a", "b")
      DistinctNames.duplicates(SameHashNames.sameHash(1000)) shouldBe empty
    }
  }
}
