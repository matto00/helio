package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRunRepository, PipelineScheduleRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.spark.PipelineRunCache
import com.helio.testsupport.Rendezvous
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** HEL-2258 D2: two backends, one database. Each "backend" is its own `PipelineSchedulerService` with its own repositories and
 *  its own in-process guard; a rendezvous holds both at the same point, so both hold the same stale due schedule. */
class PipelineSchedulerClaimSpec extends AnyWordSpec with Matchers with PipelineSchedulerServiceFixture {

  private def backend(listed: Rendezvous, checked: Rendezvous): PipelineSchedulerService = {
    val schedules = new PipelineScheduleRepository(historyCtx) {
      override def listTickCandidatesInternal(now: Instant) =
        super.listTickCandidatesInternal(now).flatMap(found => listed.arrive().map(_ => found))
    }
    val runs = new PipelineRunRepository(historyCtx) {
      override def hasActiveRunInternal(pipelineId: PipelineId) =
        super.hasActiveRunInternal(pipelineId).flatMap(active => checked.arrive().map(_ => active))
    }
    // Room for every run at once, so the owner's cap of concurrent runs cannot stand in for the claim.
    val runService = new PipelineRunService(
      pipelineRepo, pipelineStepRepo, new DataSourceRepository(historyCtx), runRepo, new PipelineRunCache(), registry = null,
      fakeFileSystem, guardConfig = PipelineRunGuardConfig.fromEnv().copy(maxConcurrent = 100), outputRepo = new OutputRepository(historyCtx)
    )
    new PipelineSchedulerService(schedules, pipelineRepo, pipelineStepRepo, runs, runService, fakeClock)
  }

  "Two schedulers on one database" should {

    "start one due schedule once" in {
      cleanDb(); seedUser()
      val pid = seedStaticPipeline()
      fakeClock.set(Instant.parse("2026-03-01T00:00:00Z"))
      seedSchedule(pid, nextRunAt = Some(fakeClock.now().minusSeconds(60)), expression = "30m")
      val listed  = new Rendezvous(2)
      val checked = new Rendezvous(2)
      val first   = backend(listed, checked)
      val second  = backend(listed, checked)

      await(first.tickAndAwaitRuns().zip(second.tickAndAwaitRuns()))

      await(runRepo.listByPipelineInternal(pid)) should have size 1
    }

    "start each of many due schedules once, cron and interval, live and not" in {
      cleanDb(); seedUser()
      fakeClock.set(Instant.parse("2026-03-01T00:02:00Z"))
      val due = fakeClock.now().minusSeconds(60)
      val cron = Vector.fill(3)(seedStaticPipeline())
      cron.foreach(seedSchedule(_, nextRunAt = Some(due), kind = ScheduleKind.Cron, expression = "*/5 * * * *"))
      val interval = Vector.fill(3)(seedStaticPipeline())
      interval.foreach(seedSchedule(_, nextRunAt = Some(due), expression = "30m"))
      // A live schedule on an owner-tier account: claimed by the same statement, its run recorded as live.
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"UPDATE users SET tier = 'owner' WHERE id = $ownerId::uuid"))
      val live = seedStaticPipeline()
      seedSchedule(live, nextRunAt = Some(due), expression = "5s")
      val listed  = new Rendezvous(2)
      val checked = new Rendezvous(2)

      await(backend(listed, checked).tickAndAwaitRuns().zip(backend(listed, checked).tickAndAwaitRuns()))

      (cron ++ interval).foreach { pid =>
        await(runRepo.listByPipelineInternal(pid)).map(_.triggerSource) shouldBe Seq("scheduled")
      }
      await(runRepo.listByPipelineInternal(live)).map(_.triggerSource) shouldBe Seq("live")
      // The missed times are not replayed: the live schedule's next time is counted from now.
      await(scheduleRepo.findByPipelineIdInternal(live)).flatMap(_.nextRunAt) shouldBe Some(fakeClock.now().plusSeconds(5))
    }
  }
}
