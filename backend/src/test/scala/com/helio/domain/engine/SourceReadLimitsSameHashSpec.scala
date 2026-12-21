package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** `tooManySameHash` judges names the user picks, so it must not hash them into a set (names that share a hash code make a set quadratic).
 *  The clock is not used: the first test counts how many names the check pulls before it answers. */
class SourceReadLimitsSameHashSpec extends AnyWordSpec with Matchers {

  /** The `i`th name of 65,536 different names with one hash code: each bit of `i` picks `Aa` or `BB` (the two strings hash alike). */
  private def colliding(i: Int): String = (0 until 16).map(b => if (((i >> b) & 1) == 0) "Aa" else "BB").mkString

  /** A lazy `Iterable` of `total` names that counts how many it has handed out. */
  private final class Counting(total: Int, name: Int => String) extends Iterable[String] {
    var pulled = 0
    override def iterator: Iterator[String] = Iterator.range(0, total).map { i => pulled += 1; name(i) }
  }

  "tooManySameHash" should {
    "answer as soon as the ninth different name with one hash code is seen, not after reading every name" in {
      colliding(0).hashCode shouldBe colliding(65535).hashCode
      val names = new Counting(20000, colliding)
      SourceReadLimits.tooManySameHash(names) shouldBe true
      withClue(s"pulled ${names.pulled} of 20000 names: ")(names.pulled should be <= 9)
    }

    "accept thousands of repeats of one name (guard: repeats are not different names)" in {
      SourceReadLimits.tooManySameHash(Vector.fill(20000)(colliding(7))) shouldBe false
      SourceReadLimits.tooManySameHash(Vector.tabulate(20000)(i => colliding(i % 8))) shouldBe false
    }

    "accept eight different names with one hash code and refuse nine (the boundary: guard)" in {
      SourceReadLimits.tooManySameHash((0 until 8).map(colliding)) shouldBe false
      SourceReadLimits.tooManySameHash((0 until 9).map(colliding)) shouldBe true
    }

    "accept thousands of names with different hash codes (guard)" in {
      SourceReadLimits.tooManySameHash((1 to 20000).map(i => s"c$i")) shouldBe false
    }
  }
}
