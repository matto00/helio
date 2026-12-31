package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, PipelineRootRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Promise}

/** HEL-2258 D3: a tick completes when its claims are made, not when the runs it started have ended. The actor arms the next tick
 *  only on completion, so a tick that waits for a slow run delays every other schedule. */
class PipelineSchedulerTickSpec extends AnyWordSpec with Matchers with PipelineSchedulerServiceFixture with Eventually {

  /** A CSV pipeline whose source read does not return until `release` is called. */
  private def heldPipeline(): (PipelineId, HangEntry) = {
    val path  = s"hang-${UUID.randomUUID()}.csv"
    val pid   = seedCsvPipeline(path)
    val entry = HangEntry(Promise[Array[Byte]](), Promise[Unit]())
    hangingReads.put(path, entry)
    (pid, entry)
  }

  /** Lets the held run finish, and waits for it so that it cannot reach into the next test. */
  private def release(pid: PipelineId, entry: HangEntry): Unit = {
    entry.bytes.trySuccess("col\n1\n".getBytes(StandardCharsets.UTF_8))
    val _ = eventually(timeout(10.seconds), interval(20.millis)) {
      await(runRepo.listByPipelineInternal(pid)).map(_.completedAt.isDefined) shouldBe Seq(true)
    }
  }

  "A scheduler tick" should {

    "complete while a scheduled run it started is still executing" in {
      cleanDb(); seedUser()
      val (pid, entry) = heldPipeline()
      fakeClock.set(Instant.parse("2026-03-01T00:00:00Z"))
      seedSchedule(pid, nextRunAt = Some(fakeClock.now().minusSeconds(60)))

      val tick = service.tick()
      try {
        await(entry.reached.future)
        Await.ready(tick, 5.seconds)
      } finally {
        release(pid, entry)
        await(tick)
      }
    }

    "complete while an auto-run it started is still executing" in {
      cleanDb(); seedUser()
      val (pid, entry)   = heldPipeline()
      val dataSourceRepo = new DataSourceRepository(historyCtx)
      val debounceRepo   = new PipelineAutoRunDebounceRepository(historyCtx)
      val trigger        = new AutoRunTriggerService(new PipelineRootRepository(historyCtx), pipelineRepo, pipelineStepRepo, dataSourceRepo, debounceRepo)
      val scheduler      = new PipelineSchedulerService(
        scheduleRepo, pipelineRepo, pipelineStepRepo, runRepo, runServiceForHistory, fakeClock,
        autoRunDebounceRepo = debounceRepo, autoRunTriggerService = trigger
      )
      fakeClock.set(Instant.parse("2026-03-01T00:00:00Z"))
      // An auto-run needs a row estimate: a last run that read one row.
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"""UPDATE pipelines SET last_run_row_count = 1 WHERE id = ${pid.value}"""))
      await(debounceRepo.upsertDebounce(pid, fakeClock.now().minusSeconds(60), owner))

      val tick = scheduler.tick()
      try {
        await(entry.reached.future)
        Await.ready(tick, 5.seconds)
      } finally {
        release(pid, entry)
        await(tick)
      }
    }
  }
}
