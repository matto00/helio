package com.helio.domain.steps

import com.helio.testsupport.{CpuTime, SameHashNames, ValueKeyedSites}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2222: the steps that key a map or set by a cell value take about the time for cell values chosen to share one hash code as for the same number of
 *  ordinary values. Each case goes through the step's public entry point (see [[ValueKeyedSites]]) and compares the CPU time of the thread (see [[CpuTime]]), not
 *  a wall clock. The size is where today's code is several times too slow for every step (16,000 values: 0.4 to 3 seconds each), and the whole red run is under a
 *  minute. */
class ValueKeyedSameHashSpec extends AnyWordSpec with Matchers {

  private val n                      = 16000
  private val sameHash: Vector[Any]  = SameHashNames.sameHash(n, 14)
  private val ordinary: Vector[Any]  = SameHashNames.plain(n)
  private val sameBucket: Vector[Any] = SameHashNames.sameBucket(16384)
  private val ordinary2: Vector[Any] = SameHashNames.plain(16384)

  "the values themselves" should {
    "be distinct and share one hash code (guard)" in {
      sameHash.toSet should have size n.toLong
      sameHash.map(_.##).toSet should have size 1
    }

    "be distinct, at most two to a hash code, and share one bucket of a hashed collection (guard)" in {
      sameBucket.toSet should have size 16384L
      sameBucket.groupBy(_.##).values.map(_.size).max should be <= 2
    }
  }

  "each value-keyed step" should {
    ValueKeyedSites.sites.foreach { site =>
      s"run ${site.name} over values that share one hash code in about the time of ordinary values" in {
        CpuTime.aboutAsFastAs(site.name, floorMs = 50.0)(site.run(ordinary))(site.run(sameHash))
      }
    }

    "group by Long values that share one hash code in about the time of ordinary values" in {
      val longs: Vector[Any] = Vector.tabulate(n)(i => ((i + 1).toLong << 32) | (i + 1).toLong)
      longs.map(_.##).toSet should have size 1
      val aggregate = ValueKeyedSites.sites.find(_.name == "aggregate group by").get
      CpuTime.aboutAsFastAs("aggregate Long", floorMs = 50.0)(aggregate.run(ordinary))(aggregate.run(longs))
    }
  }

  "a join" should {
    "match values whose hash codes are different but share one bucket in about the time of ordinary values" in {
      val join = ValueKeyedSites.sites.find(_.name == "join inner").get
      CpuTime.aboutAsFastAs("join, one bucket", floorMs = 50.0)(join.run(ordinary2))(join.run(sameBucket))
    }
  }
}
