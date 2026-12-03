package com.helio.services.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId}
import com.helio.infrastructure.persistence.pipelines.RearmOutcome
import com.helio.testsupport.AutoRunWakeFixture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/** HEL-1167 (design.md Verification 1): the deadline wake submits a write's auto-run at its debounce deadline WITHOUT any
 *  scheduler tick (the tick is never started here), and the armed-row listener is invoked only on the write path and can
 *  never fail the write. The latency spec is the red-first spec; the other two are guards proven failable by mutation. */
class AutoRunDeadlineWakeLatencySpec extends AnyWordSpec with Matchers with AutoRunWakeFixture {

  private val DebounceSeconds = 1L

  "the deadline wake" should {

    "submit a write's auto-run within debounce + 1.5 s of the write, with no scheduler tick (5 trials)" in {
      cleanDb()
      val owner    = seedUser()
      val instance = newInstance(DebounceSeconds)
      (1 to 5).foreach { trial =>
        val dsId = seedDataset(owner)
        val pid  = seedPipeline(owner, dsId)

        val writeAt = Instant.now()
        await(instance.trigger.triggerAutoRun(dsId, AuthenticatedUser(owner), writeAt))
        val deadline = writeAt.plusMillis(DebounceSeconds * 1000 + 1500)
        pollUntil(deadline)(runCount(pid) >= 1)

        withClue(s"trial $trial: no auto-run was submitted within debounce + 1.5 s of the write (the tick is not running): ") {
          runCount(pid) shouldBe 1
        }
      }
    }
  }

  "the armed-row listener" should {

    "never fail upsertDebounce when it throws" in {
      cleanDb()
      val owner = seedUser()
      val pid   = seedPipeline(owner, seedDataset(owner))
      val instance = newInstance(DebounceSeconds, onArmed = Some((_, _) => throw new RuntimeException("listener boom")))

      noException should be thrownBy await(instance.repo.upsertDebounce(pid, Instant.now().plusSeconds(5), owner))
      debounceRowCount(pid) shouldBe 1
    }

    "be invoked by a write but NOT by a guard-rejection re-arm" in {
      cleanDb()
      val owner = seedUser()
      val pid   = seedPipeline(owner, seedDataset(owner))
      val armed = new AtomicInteger(0)
      val instance = newInstance(DebounceSeconds, onArmed = Some((_: PipelineId, _: Instant) => { armed.incrementAndGet(); () }))

      await(instance.repo.upsertDebounce(pid, Instant.now().minusSeconds(1), owner))
      val now     = Instant.now()
      val claimed = await(instance.repo.claimDue(now, now.minusSeconds(300)))
      claimed.map(_.pipelineId) shouldBe Vector(pid)
      await(instance.repo.rearmAfterGuardRejection(pid, claimed.head.claimedAt, now.plusSeconds(15), maxRetries = 3)) shouldBe
        RearmOutcome.Rearmed(1)

      // exactly the one write-time notification; the re-arm added none
      armed.get() shouldBe 1
    }
  }
}
