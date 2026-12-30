package com.helio.api.routes.pipelines

import com.helio.api.protocols.pipelines.{OutputHistoryRead, RowsRead, RunRead}
import com.helio.domain.model.PipelineId
import com.helio.infrastructure.persistence.pipelines.SnapshotNode
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-2276 D13: what a joint request costs the read budget. */
class JointReadPriceSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val sizes = Map("small" -> 9999L, "full" -> 10000L, "large" -> 50000L, "foreign" -> 50000L)
  private val asked = new AtomicInteger(0)

  private val lookups = JointReadPrice.Lookups(
    nodes = ids => {
      asked.incrementAndGet()
      Future.successful(ids.filter(sizes.contains).map(id => id -> SnapshotNode(s"p-$id", Some(s"s-$id"), None)).toMap)
    },
    accessible = ids => Future.successful(ids.filterNot(_ == PipelineId("p-foreign"))),
    sizes = nodes => {
      nodes.map(_.pipelineId) should not contain "p-foreign" // a size the caller may not see is not even read
      Future.successful(nodes.map(n => n -> sizes(n.pipelineId.drop(2))).toMap)
    }
  )

  private def sorted(id: String)   = RowsRead(id, 0, 200, Some("a:asc"), None)
  private def filtered(id: String) = RowsRead(id, 0, 200, None, Some("{}"))
  private def price(reads: RunRead*): Int = Await.result(JointReadPrice.of(reads.toVector, lookups), 5.seconds)

  "a joint request" should {
    "count a sorted or filtered rows read once more for each full 10,000 saved rows" in {
      price(sorted("small")) shouldBe 1
      price(sorted("full")) shouldBe 2
      price(filtered("large")) shouldBe 6
      price(sorted("large"), filtered("large"), sorted("full")) shouldBe 14
    }

    "count every other read as one, without weighing anything" in {
      val before = asked.get
      price(RowsRead("large", 0, 200, None, None), OutputHistoryRead("large")) shouldBe 2
      asked.get shouldBe before
    }

    "count an Output the caller cannot access, or that does not exist, as one" in {
      price(sorted("foreign"), sorted("nothing")) shouldBe 2
    }
  }
}
