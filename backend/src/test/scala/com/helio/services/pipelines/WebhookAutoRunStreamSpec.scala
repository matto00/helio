package com.helio.services.pipelines

import com.helio.domain.model.PipelineId
import com.helio.testsupport.{SimClock, SimulatedAutoRunSupport}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import scala.concurrent.Future

/** HEL-604 task 4.6 (design D7a): a sender posting every 2 seconds, through the real debounce repository, scheduler tick,
 *  run service and guard on a simulated clock. */
class WebhookAutoRunStreamSpec extends AnyWordSpec with Matchers with SimulatedAutoRunSupport {

  /** Start times of the pipeline's runs of `trigger`, in seconds from t0. */
  private def starts(pid: PipelineId, trigger: String = "auto-run"): Vector[Long] =
    await(db.run(sql"""SELECT started_at FROM pipeline_runs WHERE pipeline_id = ${pid.value} AND trigger_source = $trigger
                       ORDER BY started_at""".as[Timestamp])).map(_.toInstant.getEpochSecond - t0.getEpochSecond)

  "a delivery every 2 seconds for five minutes" should {
    "start runs 60 seconds apart, and run again after the last delivery" in {
      cleanDb()
      val owner    = seedUser()
      val pid      = seedPipeline(owner, seedWebhook(owner))
      val instance = new SimInstance(new SimClock(t0))
      try {
        (0L until 420L by 2L).foreach { s =>
          instance.clock.instant = at(s)
          instance.finishRunsOlderThan(2L)
          if (s < 300L) await(instance.repo.armForDelivery(pid, owner, owner, instance.clock.now _))
          instance.tick()
        }
      } finally instance.drain()
      // The last delivery is at 298, so the run at 306 reads it; nothing follows.
      starts(pid) shouldBe Vector(6L, 66L, 126L, 186L, 246L, 306L)
      row(pid) shouldBe None
    }
  }

  "ten pipelines of one owner fed by one source, armed by two instances at once" should {
    "take at most 4 runs per window, each run at least every 330 seconds, and leave the owner's manual run room" in {
      cleanDb()
      val owner     = seedUser()
      val source    = seedWebhook(owner)
      val pipelines = Vector.fill(10)(seedPipeline(owner, source))
      val manualOwn = seedPipeline(owner, seedDataset(owner))
      val instance  = new SimInstance(new SimClock(t0))
      val second    = plainRepo
      var manual    = Vector.empty[Boolean]
      try {
        (0L until 720L by 2L).foreach { s =>
          instance.clock.instant = at(s)
          instance.finishRunsOlderThan(4L)
          await(Future.traverse(pipelines.zipWithIndex) { case (pid, i) =>
            val repo = if (i % 2 == 0) instance.repo else second
            repo.armForDelivery(pid, owner, owner, instance.clock.now _)
          })
          instance.tick()
          if (s % 60L == 50L)
            manual :+= instance.submitManual(manualOwn, owner)
        }
      } finally instance.drain()
      manual should have size 12
      all(manual) shouldBe true
      // 4 delivery runs and 1 manual run per window at most.
      all(slotsPerWindow(owner).map(_._2)) should be <= 5
      pipelines.foreach { pid =>
        val own = starts(pid)
        own.head should be <= 140L
        own.sliding(2).foreach { case Vector(a, b) => (b - a) should (be >= 60L and be <= 332L) }
        own.last should be >= (718L - 332L)
      }
      info(s"gaps of the first pipeline: ${starts(pipelines.head).sliding(2).map(p => p(1) - p(0)).mkString(",")}")
    }
  }

  "manual runs during a stream" should {
    "cancel the pending run they read, and the next delivery arms again" in {
      cleanDb()
      val owner    = seedUser()
      val pid      = seedPipeline(owner, seedWebhook(owner))
      val instance = new SimInstance(new SimClock(t0))
      var cancelled = 0
      try {
        (0L until 420L by 2L).foreach { s =>
          instance.clock.instant = at(s)
          instance.finishRunsOlderThan(2L)
          if (s < 200L) await(instance.repo.armForDelivery(pid, owner, owner, instance.clock.now _))
          instance.tick()
          if (s % 40L == 20L && s <= 180L) {
            if (row(pid).isDefined) cancelled += 1
            // The manual run is admitted and reads the source; its pending auto-run goes with it.
            instance.submitManual(pid, owner) shouldBe true
            row(pid) shouldBe None
          }
        }
      } finally instance.drain()
      cancelled should be > 0
      val auto = starts(pid)
      auto.sliding(2).foreach { case Vector(a, b) => (b - a) should be >= 60L }
      // A delivery arrived after the last manual run (at 180), and a run read it.
      auto.last should be > 198L
      row(pid) shouldBe None
    }
  }
}
