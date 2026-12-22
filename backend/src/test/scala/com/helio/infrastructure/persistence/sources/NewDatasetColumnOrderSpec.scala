package com.helio.infrastructure.persistence.sources

import com.helio.testsupport.{CpuTime, SameHashNames}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.ExecutionContext

/** HEL-2212 D8a: working out the columns of a dataset created from a run's rows costs the names once, in first-seen order, whichever names the rows hold.
 *  The action is built (its column order worked out) without a database; it is never run. */
class NewDatasetColumnOrderSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val repo                           = new DataSourceRepository(null)

  private def build(names: Vector[String]): Any =
    repo.newDatasetSourceAction("00000000-0000-0000-0000-000000000001", "from a run", Seq.fill(2)(names.map(_ -> (1: Any)).toMap))

  "newDatasetSourceAction" should {
    "work out the columns of rows of same-bucket names in about the time of ordinary names" in {
      val bucket = SameHashNames.sameBucket(16384)
      val other  = SameHashNames.plain(16384)
      CpuTime.aboutAsFastAs("new dataset column order", floorMs = 150.0)(build(other))(build(bucket))
    }

    "build the action for ordinary rows (guard)" in {
      Option(build(Vector("b", "a", "c"))).isDefined shouldBe true
    }
  }
}
