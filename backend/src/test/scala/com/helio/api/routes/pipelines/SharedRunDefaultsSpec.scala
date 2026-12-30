package com.helio.api.routes.pipelines

import com.helio.api.protocols.pipelines.RunSharingRequests
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration.DurationInt
import scala.io.Source
import scala.util.Using

/** HEL-2276: the default numbers that carry promises of the specs `dashboard-run-event-stream` and `joint-run-reads`. The
 *  behaviour at each is tested with shortened values; here, the values the server really runs with. */
class SharedRunDefaultsSpec extends AnyWordSpec with Matchers {

  "the run stream's defaults" should {
    "hold access to at most 5 s old and check it every 12 s, comment every 15 s, reopen at 240 s and end at 270 s" in {
      val run = RunEventsSettings()
      Seq(run.staleAfter, run.checkEvery, run.heartbeat, run.reopenAfter, run.endAfter) shouldBe
        Seq(5.seconds, 12.seconds, 15.seconds, 240.seconds, 270.seconds)
    }

    "allow 20 streams per account" in {
      DashboardRunEventsRoutes.MaxStreamsPerAccount shouldBe 20
    }
  }

  "the joint read's defaults" should {
    "allow 2 requests and 3 reads at once, 20 s a read, 200 rows a read and one more read per full 10,000 saved rows" in {
      val limits = JointReadLimits()
      (limits.requests.max, limits.places.max) shouldBe ((2, 3))
      JointReadSettings(maxUriLength = 1).readTimeout shouldBe 20.seconds
      RunSharingRequests.MaxRowLimit shouldBe 200
      JointReadPrice.RowsPerRead shouldBe 10000L
    }

    "allow 1,200 reads a minute with room for 200" in {
      val budget = JointReadLimits().budget
      budget.tryTake("account", 200) shouldBe Right(())
      // An empty bucket holds 200 again after 10 s, so it refills at 20 a second.
      budget.tryTake("account", 200) shouldBe Left(10L)
      budget.tryTake("other", 201) shouldBe Right(()) // a dearer request passes a full bucket
      budget.tryTake("other", 200) shouldBe Left(11L) // and its 201 are owed first
    }
  }

  "the route group" should {
    "run the streams and the joint reads with those defaults" in {
      val source = Using.resource(Source.fromFile("src/main/scala/com/helio/api/routes/pipelines/DashboardRunRouteGroup.scala", "UTF-8"))(_.mkString)
      source should include("new AccountSlots(DashboardRunEventsRoutes.MaxStreamsPerAccount)")
      source should include("JointReadLimits()")
      source should include("JointReadSettings(maxUriLength = ServerSettings(system.classicSystem).parserSettings.maxUriLength)")
      source should include("pipelines.pipelineRunService.latestFinishedInternal, core.runRegistry, streams\n      ).routes")
      source should not include "RunEventsSettings"
    }
  }
}
