package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2215 task 1.2/2.1: the fitted schema charges stay at or above 1.10 x every measured PEAK (C2), for every shape `measurements.md` lists
 *  (`red-evidence/stage4-peak-measurements.txt`), and the planning stage sums for a Sleeper-sized apply fit the 352 MiB pool (C4). The figures are
 *  the harness's MiB, pasted here; changing a coefficient below a measurement fails this spec. */
class SchemaChargeEstimateSpec extends AnyWordSpec with Matchers {

  private val MiB = 1048576L

  // (shape, columns, columnNameChars, held at rest, dry-run/transient peak, save extra) in MiB, from the raw harness output
  private val shapes = Seq(
    ("flat100k", 100000, 400000L, 12.7, 27.4, 16.1),
    ("flat400k", 400000, 1600000L, 50.6, 102.5, 60.3),
    ("flat700k", 700000, 2800000L, 89.0, 124.7, 104.5),
    ("nested100k", 100000, 6400000L, 51.8, 67.8, 42.1),
    ("nested197k", 197000, 16745000L, 126.1, 154.4, 97.9),
    ("cjkNested", 1000, 4005000L, 15.6, 13.9, 20.1),
    ("cjkFlat600", 600, 2400000L, 4.6, 4.5, 14.0),
    ("cjkFlat3k", 3000, 2400000L, 5.0, 5.8, 14.2),
    ("sleeper", 656710, 10721855L, 128.2, 160.9, 109.0)
  )

  "the fitted charges" should {
    "cover 1.10 x the measured peak of every shape, for each of the three charge kinds" in {
      shapes.foreach { case (name, cols, chars, atRest, build, save) =>
        withClue(s"$name held: ") { SchemaReadLimits.heldBytes(cols, chars).toDouble should be >= (atRest * 1.10 * MiB) }
        withClue(s"$name build: ") { SchemaReadLimits.buildBytes(cols, chars).toDouble should be >= (build * 1.10 * MiB) }
        withClue(s"$name save: ") { SchemaReadLimits.saveBytes(cols, chars).toDouble should be >= (save * 1.10 * MiB) }
      }
    }

    "keep a Sleeper apply under the 352 MiB pool at every stage (C4)" in {
      val (cols, chars) = (656710, 10721855L)
      val pool          = 352L * MiB
      val rows          = (128.2 * 1.10 * MiB).toLong
      SchemaReadLimits.buildBytes(cols, chars) should be < pool                                          // dry-run phase, and the write phase's transient
      SchemaReadLimits.heldBytes(cols, chars) + SchemaReadLimits.saveBytes(cols, chars) should be < pool // the save stage
      SchemaReadLimits.heldBytes(cols, chars) + rows should be < pool                                    // after the save, with the in-request run's rows
    }

    "make the up-front claim small and independent of the reply" in {
      SchemaReadLimits.SchemaClaimBytes shouldBe SchemaReadLimits.heldBytes(1000, 1000L * 64L)
      SchemaReadLimits.SchemaClaimBytes should be < (16L * MiB)
    }
  }
}
