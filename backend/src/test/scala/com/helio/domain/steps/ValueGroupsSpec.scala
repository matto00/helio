package com.helio.domain.steps

import com.helio.testsupport.SameHashNames
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.{Double => JDouble, Long => JLong}
import java.math.{BigDecimal => JBigDecimal}

/** HEL-2222 task 2.1: [[ValueGroups]] and [[ValueCanon]] group keys as `==` does, below the point where a hash code is crowded and past it (9 or more keys
 *  with one `##`, made here by adding strings forced to the `##` of the keys under test). */
class ValueGroupsSpec extends AnyWordSpec with Matchers {

  /** Ten different strings for every distinct `##` among `keys`: each of those hash codes is crowded. */
  private def crowd(keys: Seq[Any]): Seq[Any] =
    keys.map(_.##).distinct.flatMap(h => Vector.tabulate(10)(i => SameHashNames.withHash(h, SameHashNames.colliding(i, 4))))

  private def groups(keys: Seq[Any]): Vector[(Any, Vector[Int])] =
    ValueGroups(keys.zipWithIndex)(_._1).inFirstSeenOrder.map(g => (g.key, g.rows.map(_._2).toVector))

  /** The groups of `keys` alone and, with its hash codes crowded, the groups of `keys` among ten strings per hash code (the strings dropped again). */
  private def bothWays(keys: Vector[Any]): Vector[Vector[(Any, Vector[Int])]] = {
    val offset  = crowd(keys).size
    val crowded = groups(crowd(keys) ++ keys).filter(_._2.exists(_ >= offset))
    Vector(groups(keys), crowded.map { case (k, ix) => (k, ix.map(_ - offset)) })
  }

  private def forBoth(keys: Vector[Any])(check: Vector[(Any, Vector[Int])] => Unit): Unit = bothWays(keys).foreach(check)

  "a group" should {
    "hold the keys that are == (an Int, a Long, a Double and a BigDecimal of one value)" in forBoth(Vector(1, "a", 2L, "a", 1.0, BigDecimal(1))) { g =>
      g.map(_._2) shouldBe Vector(Vector(0, 4, 5), Vector(1, 3), Vector(2))
    }

    "be keyed by the first instance seen (a Long, then a Double of one value)" in forBoth(Vector[Any](1L, 1.0)) { g =>
      g should have size 1
      g.head._1 shouldBe a[JLong]
    }

    "be keyed by the first instance seen when the Double comes first" in forBoth(Vector[Any](1.0, 1L)) { g =>
      g.head._1 shouldBe a[JDouble]
    }

    "hold null keys" in forBoth(Vector(null, 1, null)) { g =>
      g.map(_._2) shouldBe Vector(Vector(0, 2), Vector(1))
    }

    "keep a NaN box apart from every other NaN box, and find a box again" in {
      val (a, b, c) = (Double.NaN: Any, Double.NaN: Any, Double.NaN: Any)
      forBoth(Vector(a, b, c, a)) { g => g.map(_._2) shouldBe Vector(Vector(0, 3), Vector(1), Vector(2)) }
      val found = new ValueGroups[Int](keepRows = false)
      Vector(a, b, c).zipWithIndex.foreach { case (k, i) => found.add(k, i) }
      crowd(Vector(a)).foreach(s => found.add(s, -1))
      found.get(a).first shouldBe 0
      found.get(c).first shouldBe 2
      found.get(Double.NaN: Any) shouldBe null
    }

    "hold BigDecimal(\"0.1\") with 0.1d, and keep 1.1f apart from 1.1d" in {
      forBoth(Vector(BigDecimal("0.1"), 0.1d)) { g => g should have size 1 }
      forBoth(Vector[Any](1.1f, 1.1d)) { g => g should have size 2 }
    }

    "hold a Float and a Double of one value, and BigDecimal of a fraction" in forBoth(Vector[Any](0.5f, 0.5d, BigDecimal("0.50"))) { g => g should have size 1 }

    "keep a java.math.BigDecimal apart from every other number, and apart from other scales" in {
      forBoth(Vector(new JBigDecimal("1"), new JBigDecimal("1.0"), 1, 1.0, BigDecimal(1), new JBigDecimal("1"))) { g =>
        g.map(_._2) shouldBe Vector(Vector(0, 5), Vector(1), Vector(2, 3, 4))
      }
    }

    "hold 1, 1L, 1.0 and BigDecimal(1) in one group among strings of the same ##, in input order" in {
      val keys    = Vector[Any](1, "x1", 1L, 1.0, BigDecimal(1), BigDecimal("1.00"), 1.0f)
      val strings = crowd(Vector(1))
      strings.map(_.##).toSet shouldBe Set(1)
      val g = groups(strings ++ keys)
      g.find(_._1 == 1).get._2 shouldBe Vector(10, 12, 13, 14, 15, 16)
      g should have size (10 + 2)
    }

    "hold a List and a Vector of one content, and keep a Tuple1 apart" in forBoth(Vector(List(1), Vector(1), Tuple1(1), Vector(1L), List(1.0))) { g =>
      g.map(_._2) shouldBe Vector(Vector(0, 1, 3, 4), Vector(2))
    }

    "hold -0.0 with 0.0 and 0" in forBoth(Vector[Any](-0.0, 0.0, 0, 0L)) { g => g should have size 1 }

    "hold maps and sets that are == however they were built" in
      forBoth(Vector(Map("a" -> 1, "b" -> 2), Map("b" -> 2L, "a" -> 1.0), Set(1, 2), Set(2.0, 1.0), Seq(Map("a" -> 1)), Vector(Map("a" -> 1.0)))) { g =>
        g.map(_._2) shouldBe Vector(Vector(0, 1), Vector(2, 3), Vector(4, 5))
      }

    "hold whole doubles beyond 2^53 with the Long of the same value (one ##)" in {
      val keys = Vector[Any](math.pow(2, 60), 1L << 60, BigDecimal(BigInt(1) << 60).toDouble)
      keys.map(_.##).toSet should have size 1
      forBoth(keys) { g => g should have size 1 }
    }

    "keep a Long beyond 2^53 apart from a different Double" in forBoth(Vector[Any](9007199254740993L, 9007199254740992.0)) { g => g should have size 2 }
  }

  "the groups past the point where a hash code is crowded" should {
    "give the same groups as before it, 8 keys and 9 keys of one ## (guard at the boundary)" in {
      for (n <- Seq(7, 8, 9, 10)) {
        val keys = SameHashNames.sameHash(n, 4).flatMap(s => Vector[Any](s, s))
        val g    = groups(keys)
        g.map(_._2) shouldBe Vector.tabulate(n)(i => Vector(2 * i, 2 * i + 1))
      }
    }
  }

  "ValueGroups" should {
    "give the groups in the order groupBy iterates them" in {
      val keys = Vector.tabulate(300)(i => if (i % 3 == 0) s"k${i % 70}" else (i % 50): Any)
      val old  = keys.zipWithIndex.groupBy(_._1).toVector.map { case (k, v) => (k, v.map(_._2)) }
      ValueGroups(keys.zipWithIndex)(_._1).inGroupByOrder.map(g => (g.key, g.rows.map(_._2).toVector)) shouldBe old
    }

    "count distinct values as a Set does, and leave null out" in {
      val counted = ValueGroups.counted(Vector[Any](1, 1L, 1.0, "a", "a", BigDecimal(2), 2, null))(identity)
      counted.size shouldBe 3
      counted.total shouldBe 7
    }

    "count each value and keep the first among equal counts" in {
      val counted = ValueGroups.counted(Vector[Any]("b", "a", "b", "a", 1, 1.0))(identity)
      counted.inFirstSeenOrder.map(g => (g.key, g.count)) shouldBe Vector(("b", 2), ("a", 2), (1, 2))
    }

    "hold the rows of a group in the kind of Seq the input is, as groupBy did (a sum of negative zeros depends on it)" in {
      val ints = Seq(1, 2, 1, 3, 1)
      ValueGroups(ints.toVector)(identity).inFirstSeenOrder.map(_.rows).foreach(_ shouldBe a[Vector[_]])
      ValueGroups(ints.toList)(identity).inFirstSeenOrder.map(_.rows).foreach(_ shouldBe a[List[_]])
      ValueGroups(List(-0.0, -0.0))(_ => 1).inFirstSeenOrder.head.rows shouldBe a[List[_]]
      // the groups themselves: a List, so that a step's `map` over them gives the List the `groupBy(...).map` gave
      ValueGroups(ints.toVector)(identity).inGroupByOrder shouldBe a[List[_]]
      val old = ints.toVector.groupBy(identity).map { case (k, v) => k -> v.sum }
      old shouldBe a[Iterable[_]]
      ValueGroups(ints.toVector)(identity).inGroupByOrder.map(g => g.key -> g.rows.sum).toMap shouldBe old
    }

    "give the groups in first-seen order across crowded and single hash codes" in {
      val keys = Vector[Any]("zz", 1, "Aa", "BB", 2, "AaAa", "AaBB", "BBAa", "BBBB", "Aa", 1L)
      ValueGroups(keys)(identity).inFirstSeenOrder.map(_.key) shouldBe Vector("zz", 1, "Aa", "BB", 2, "AaAa", "AaBB", "BBAa", "BBBB")
    }

    "find a key that is not there as null, and find one that is" in {
      val g = new ValueGroups[Int](keepRows = false)
      g.add("a", 1)
      g.get("b") shouldBe null
      g.get("a").first shouldBe 1
      g.get("a").last shouldBe 1
    }
  }
}
