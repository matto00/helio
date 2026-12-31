package com.helio.services.pipelines

import com.helio.domain.model.AuthenticatedUser
import com.helio.testsupport.AutoRunWakeFixture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.concurrent.Executors
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1167 (design.md Verification 2 and 3): two independent instance stacks on one database. The deadline spec splits ten
 *  writes across both within two seconds and asserts one run at the deadline; the exclusivity spec forces the interleaving
 *  that the atomic claim alone must resolve. */
class AutoRunTwoInstanceDeadlineSpec extends AnyWordSpec with Matchers with AutoRunWakeFixture {

  private val DebounceSeconds = 5L

  /** Time between the starts of two side-by-side trials, and so between their deadlines. A tick claims EVERY due row, so the deadlines
   *  are kept further apart than the 300 ms after which a trial's own tick runs: that tick cannot find the next trial's row due, and
   *  each trial still races its own wake against a tick. */
  private val TrialSpacingMillis = 500L

  "two instances sharing one database" should {

    "submit exactly one run at the deadline for ten writes split across both within two seconds (5 trials)" in {
      cleanDb()
      val owner = seedUser()
      val a = newInstance(DebounceSeconds)
      val b = newInstance(DebounceSeconds)
      def runTrial(trial: Int): Unit = {
        val dsId = seedDataset(owner)
        val pid  = seedPipeline(owner, dsId)

        // ten writes alternating B, A, B, A ... ~200 ms apart; the LAST write is on A
        var lastWriteAt = Instant.now()
        (0 until 10).foreach { i =>
          val instance = if (i % 2 == 0) b else a
          lastWriteAt = Instant.now()
          await(instance.trigger.triggerAutoRun(dsId, AuthenticatedUser(owner), lastWriteAt))
          Thread.sleep(180)
        }
        val deadline = lastWriteAt.plusSeconds(DebounceSeconds)
        // B also runs a full tick pass shortly after the deadline + grace, racing the wake
        pollUntil(deadline.plusMillis(300))(false)
        await(b.scheduler.tickAndAwaitRuns())
        pollUntil(deadline.plusMillis(1500))(runCount(pid) >= 1)
        withClue(s"trial $trial: ") {
          runCount(pid) shouldBe 1
        }

        // the run is terminal once any claiming pass returns; a further pass of every kind must add nothing
        pollUntil(Instant.now().plusSeconds(3))(debounceRowCount(pid) == 0)
        await(a.scheduler.tickAndAwaitRuns()); await(b.scheduler.tickAndAwaitRuns())
        await(a.scheduler.fireDueAutoRun(pid, Instant.now())); await(b.scheduler.fireDueAutoRun(pid, Instant.now()))
        withClue(s"trial $trial follow-up passes: ") {
          runCount(pid) shouldBe 1
          debounceRowCount(pid) shouldBe 0
        }
        ()
      }

      // The five trials overlap, each on a thread of its own (they block); all of them finish before any failure is rethrown.
      val threads = Executors.newFixedThreadPool(5)
      try {
        val trials = (1 to 5).map { trial =>
          Future { Thread.sleep((trial - 1) * TrialSpacingMillis); runTrial(trial) }(ExecutionContext.fromExecutor(threads))
        }
        trials.map(Await.ready(_, 60.seconds)).foreach(_.value.get.get)
      } finally threads.shutdown()
    }

    "give exactly one run when a held claim is raced by the other instance's wake pass" in {
      cleanDb()
      val owner = seedUser()
      val pid   = seedPipeline(owner, seedDataset(owner))
      val a = newInstance(DebounceSeconds)
      val b = newInstance(DebounceSeconds)

      await(plainRepo.upsertDebounce(pid, Instant.now().minusSeconds(2), owner))
      val now  = Instant.now()
      val held = await(a.repo.claimDue(now, now.minusSeconds(300)))
      held.map(_.pipelineId) shouldBe Vector(pid)

      withClue("B's wake pass must not claim a row A holds: ") {
        await(b.scheduler.fireDueAutoRun(pid, Instant.now())) shouldBe 0
        runCount(pid) shouldBe 0
      }

      // A hands its claim back (unclaim, not releaseClaim, which would delete the row) and its own wake pass fires it
      await(a.repo.unclaim(pid, held.head.claimedAt))
      await(a.scheduler.fireDueAutoRun(pid, Instant.now())) shouldBe 1
      runCount(pid) shouldBe 1

      await(a.scheduler.tickAndAwaitRuns()); await(b.scheduler.tickAndAwaitRuns())
      await(a.scheduler.fireDueAutoRun(pid, Instant.now())); await(b.scheduler.fireDueAutoRun(pid, Instant.now()))
      runCount(pid) shouldBe 1
      debounceRowCount(pid) shouldBe 0
    }
  }
}
