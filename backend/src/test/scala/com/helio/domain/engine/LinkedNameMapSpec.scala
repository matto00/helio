package com.helio.domain.engine

import com.helio.testsupport.SameHashNames
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.collection.immutable.{HashMap, VectorMap}

/** HEL-2234 task 3.1: the insertion-ordered map the wide-row consumers build. */
class LinkedNameMapSpec extends AnyWordSpec with Matchers {

  private val pairs = Seq("zeta" -> 1, "alpha" -> 2, "mid" -> 3, "beta" -> 4, "omega" -> 5, "kappa" -> 6)

  "LinkedNameMap" should {
    "iterate in insertion order, whatever the keys hash to" in {
      LinkedNameMap.from(pairs).toSeq shouldBe pairs
      LinkedNameMap.from(pairs).keys.toSeq shouldBe pairs.map(_._1)
      val same = SameHashNames.sameHash(40)
      LinkedNameMap.from(same.reverse.map(_ -> 1)).keys.toSeq shouldBe same.reverse
    }
    "let a later duplicate key overwrite the value and keep the first position, as VectorMap does" in {
      val dup = Seq("a" -> 1, "b" -> 2, "a" -> 3)
      LinkedNameMap.from(dup).toSeq shouldBe VectorMap.from(dup).toSeq
      LinkedNameMap.from(dup).toSeq shouldBe Seq("a" -> 3, "b" -> 2)
    }
    "answer a present null cell with Some(null) and true, and an absent key with None and false" in {
      val m = LinkedNameMap.from(Seq("n" -> (null: Any), "x" -> (1: Any)))
      m.get("n") shouldBe Some(null)
      m.contains("n") shouldBe true
      (m.getOrElse("n", "default") == null) shouldBe true
      m.get("absent") shouldBe None
      m.contains("absent") shouldBe false
      m.getOrElse("absent", "default") shouldBe "default"
    }
    "stay a LinkedNameMap through updated, removed, transform, map, ++ and filter" in {
      val m = LinkedNameMap.from(pairs)
      (m.updated("new", 7): Any) shouldBe a[LinkedNameMap[_, _]]
      m.updated("new", 7).toSeq shouldBe pairs :+ ("new" -> 7)
      m.updated("alpha", 9).toSeq shouldBe pairs.map { case ("alpha", _) => "alpha" -> 9; case p => p }
      (m.removed("mid"): Any) shouldBe a[LinkedNameMap[_, _]]
      m.removed("mid").toSeq shouldBe pairs.filterNot(_._1 == "mid")
      m.removed("absent") should be theSameInstanceAs m
      (m.transform((_, v) => v * 10): Any) shouldBe a[LinkedNameMap[_, _]]
      m.transform((_, v) => v * 10).toSeq shouldBe pairs.map { case (k, v) => k -> v * 10 }
      val mapped: Any = m.map { case (k, v) => k.toUpperCase -> v }
      mapped shouldBe a[LinkedNameMap[_, _]]
      ((m ++ Seq("q" -> 0)): Any) shouldBe a[LinkedNameMap[_, _]]
      (m ++ Seq("q" -> 0, "zeta" -> 8)).toSeq shouldBe pairs.map { case ("zeta", _) => "zeta" -> 8; case p => p } :+ ("q" -> 0)
      (m.filter(_._2 % 2 == 0): Any) shouldBe a[LinkedNameMap[_, _]]
      m.filter(_._2 % 2 == 0).toSeq shouldBe pairs.filter(_._2 % 2 == 0)
    }
    "be equal to a HashMap and a VectorMap with the same entries, with the same hash code" in {
      val m = LinkedNameMap.from(pairs)
      m shouldBe HashMap.from(pairs)
      m shouldBe VectorMap.from(pairs)
      HashMap.from(pairs) shouldBe m
      m.hashCode shouldBe HashMap.from(pairs).hashCode
      m should not be HashMap.from(pairs.take(5))
    }
    "be empty when built from nothing" in {
      LinkedNameMap.empty[String, Int] shouldBe empty
      LinkedNameMap.from(Seq.empty[(String, Int)]).size shouldBe 0
    }
  }
}
