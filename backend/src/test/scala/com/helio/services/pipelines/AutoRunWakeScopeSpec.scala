package com.helio.services.pipelines

import com.helio.app.AutoRunWakeActor
import com.helio.domain.model.PipelineId
import com.helio.infrastructure.persistence.pipelines.RearmOutcome
import com.helio.testsupport.AutoRunWakeFixture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile

import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Future, Promise}

/** HEL-1167 (design.md D3, Verification 1): a deadline wake claims ONLY the notified pipeline's write-armed row. These are
 *  GUARDS (green against the no-op skeleton by design); each is proven failable by a named mutation. */
class AutoRunWakeScopeSpec extends AnyWordSpec with Matchers with AutoRunWakeFixture {

  import PostgresProfile.api._

  /** Time for a delivered wake to run its pass: grace (100 ms) + the pass + slack. */
  private val SettleMillis = 1500L

  private def settle(): Unit = Thread.sleep(SettleMillis)

  private def rowState(pid: PipelineId): Option[(Int, Option[Timestamp], Timestamp)] =
    await(db.run(sql"SELECT guard_retry_count, claimed_at, fire_at FROM pipeline_auto_run_debounce WHERE pipeline_id = ${pid.value}"
      .as[(Int, Option[Timestamp], Timestamp)].headOption))

  "the retry spacing of a guard re-armed row" should {

    "not be shortened by a wake for an unrelated pipeline, nor by a wake for the re-armed pipeline itself" in {
      cleanDb()
      val owner = seedUser()
      val x = seedPipeline(owner, seedDataset(owner))
      val y = seedPipeline(owner, seedDataset(owner))
      val instance = newInstance(debounceSeconds = 1)

      await(plainRepo.upsertDebounce(y, Instant.now().minusSeconds(10), owner))
      val now = Instant.now()
      val claimed = await(plainRepo.claimDue(now, now.minusSeconds(300)))
      claimed.map(_.pipelineId) shouldBe Vector(y)
      // Y's Retry-After has already elapsed: the row is re-armed (guard_retry_count = 1) and due.
      await(plainRepo.rearmAfterGuardRejection(y, claimed.head.claimedAt, now.minusSeconds(1), maxRetries = 3)) shouldBe RearmOutcome.Rearmed(1)
      val before = rowState(y)

      instance.actor ! AutoRunWakeActor.WakeAt(x, Instant.now())
      instance.actor ! AutoRunWakeActor.WakeAt(y, Instant.now())
      settle()

      withClue("Y's re-armed row must stay tick-owned: ") {
        rowState(y) shouldBe before
        runCount(y) shouldBe 0
      }
    }
  }

  "a wake for another pipeline" should {

    "not claim a due, eligible, write-armed row of an unrelated pipeline" in {
      cleanDb()
      val owner = seedUser()
      val x = seedPipeline(owner, seedDataset(owner))
      val z = seedPipeline(owner, seedDataset(owner))
      val instance = newInstance(debounceSeconds = 1)

      await(plainRepo.upsertDebounce(z, Instant.now().minusSeconds(10), owner))
      val before = rowState(z)

      instance.actor ! AutoRunWakeActor.WakeAt(x, Instant.now())
      settle()

      withClue("Z's row must not be claimed or fired by a wake for X: ") {
        runCount(z) shouldBe 0
        rowState(z) shouldBe before
      }
    }
  }

  "the wake actor" should {

    "queue a Fire that arrives during an in-flight pass and run exactly one follow-up pass after it completes" in {
      val pid = PipelineId("11111111-1111-1111-1111-111111111111")
      val started = new AtomicInteger(0)
      val maxConcurrent = new AtomicInteger(0)
      val concurrent = new AtomicInteger(0)
      var gate = Promise[Int]()
      val first = Promise[Unit]()
      val actor = spawnWake { (_, _) =>
        val n = started.incrementAndGet()
        val c = concurrent.incrementAndGet()
        maxConcurrent.updateAndGet(m => math.max(m, c))
        val result: Future[Int] = if (n == 1) { first.trySuccess(()); gate.future } else Future.successful(0)
        result.andThen { case _ => concurrent.decrementAndGet() }
      }

      actor ! AutoRunWakeActor.Fire(pid)
      await(first.future)
      // two further Fires while the first pass is still open: they coalesce into ONE queued re-run
      actor ! AutoRunWakeActor.Fire(pid)
      actor ! AutoRunWakeActor.Fire(pid)
      Thread.sleep(500)
      started.get() shouldBe 1

      gate.success(1)
      pollUntil(Instant.now().plusSeconds(5))(started.get() >= 2)
      Thread.sleep(500)

      withClue("a queued re-run runs exactly once, never overlapping the first pass: ") {
        started.get() shouldBe 2
        maxConcurrent.get() shouldBe 1
      }
    }
  }
}
