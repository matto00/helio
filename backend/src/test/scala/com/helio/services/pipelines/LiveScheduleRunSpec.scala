package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.domain.steps.LimitConfig
import com.helio.domain.util.ScheduleCadence
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.pipelines.{OutputHistoryRepository, OutputRepository, PipelineRunRepository, PipelineScheduleRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.alerts.AlertEvaluationService
import com.helio.spark.PipelineRunCache
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsNumber, JsObject, JsString}

import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.collection.mutable
import scala.concurrent.Future

/** HEL-2258 D2/D5/D11 against a real database: the admission of a live run, what it leaves alone (the owner's budget,
 *  the audit log, other runs' history) and the claim statement. */
class LiveScheduleRunSpec extends AnyWordSpec with Matchers with FireTimeRunConfigGateSupport {

  import PipelineRunRepository.ConcurrencyCapResult._

  private val guard = bigGuard.copy(rateLimitPerWindow = 2, maxConcurrent = 1)

  private def runService(): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null,
      new LocalFileSystem(Paths.get("/")), auditService = auditService, pipelineRunGuardRepo = guardRepo,
      guardConfig = guard, outputRepo = new OutputRepository(ctx)
    )

  private def setTier(owner: UserId, tier: String): Unit = {
    val _ = await(db.run(sqlu"UPDATE users SET tier = $tier WHERE id = ${owner.value}::uuid"))
  }

  private def schedule(s: Scenario, expression: String = "5s", enabled: Boolean = true, created: Instant = t0, next: Option[Instant] = Some(t0)): PipelineScheduleId = {
    val id = PipelineScheduleId(UUID.randomUUID().toString)
    await(scheduleRepo.upsert(PipelineSchedule(id, s.pid, ScheduleKind.Interval, expression, enabled, "UTC", next, None, created, created), s.user))
    id
  }

  /** A second pipeline of the same owner, over the same source. */
  private def sibling(s: Scenario): Scenario = {
    val pid = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${s.owner.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES (${UUID.randomUUID().toString}, $pid, ${s.dsId.value}, 0)"""
    )))
    s.copy(pid = PipelineId(pid))
  }

  private def admit(s: Scenario, config: LiveScheduleConfig = LiveScheduleConfig.Defaults): PipelineRunRepository.ConcurrencyCapResult =
    await(pipelineRunRepo.insertLiveRun(PipelineRunId(UUID.randomUUID().toString), s.pid, t0, s.user, config.minIntervalSeconds, config.maxLiveByTier))

  private def liveScenario(tier: String = "owner"): Scenario = {
    cleanDb()
    val s = seedScenario()
    setTier(s.owner, tier)
    s
  }

  private def countRuns(s: Scenario, source: String, status: String): Int =
    await(db.run(sql"SELECT count(*) FROM pipeline_runs WHERE pipeline_id = ${s.pid.value} AND trigger_source = $source AND status = $status".as[Int].head))

  private def submit(service: PipelineRunService, s: Scenario, trigger: String) =
    await(service.submit(s.pid, isDry = false, s.user, triggerSource = trigger))

  "A live run" should {

    "neither use nor be limited by the owner's rate limit, and add no audit entry" in {
      val s = liveScenario()
      schedule(s)
      val service = runService()

      (1 to 4).foreach(_ => submit(service, s, TriggerSource.Live).isRight shouldBe true)

      countRuns(s, "live", "succeeded") shouldBe 4
      // The whole budget of 2 is still there.
      submit(service, s, TriggerSource.Manual).isRight shouldBe true
      submit(service, s, TriggerSource.Scheduled).isRight shouldBe true
      submit(service, s, TriggerSource.Manual).isLeft shouldBe true
      // And with the budget spent, live runs go on.
      submit(service, s, TriggerSource.Live).isRight shouldBe true
      // One entry for each of the three submits that were not live (the refused one is audited too), none for the five live.
      Thread.sleep(300) // the audit write is not awaited by submit
      submitAuditCount(s) shouldBe 3
    }

    "not count towards the owner's concurrent runs, nor be held by them" in {
      val s      = liveScenario()
      val second = sibling(s)
      schedule(s)
      schedule(second, created = t0.plusSeconds(1))

      admit(s) shouldBe Inserted // left open
      await(pipelineRunRepo.countOwnerInFlightRealRunsInternal(s.owner)) shouldBe 0
      await(pipelineRunRepo.insertRunIfUnderConcurrencyCap(PipelineRunId(UUID.randomUUID().toString), second.pid, t0, s.user, "manual", None, 1)) shouldBe Inserted
      // The owner is now at the cap of 1 with that manual run; another pipeline's live run is still admitted.
      val third = sibling(s)
      schedule(third, created = t0.plusSeconds(2))
      admit(third) shouldBe Inserted
    }

    "be admitted only with no open run, at 5 s or slower, on an enabled schedule of the owner" in {
      val s = liveScenario()
      schedule(s, expression = "1s")
      admit(s) shouldBe CapExceeded
      val off = sibling(s)
      schedule(off, enabled = false)
      admit(off) shouldBe CapExceeded
      val ok = sibling(s)
      schedule(ok)
      admit(ok) shouldBe Inserted
      admit(ok) shouldBe CapExceeded // that run is still open
      admit(ok.copy(owner = seedScenario().owner)) shouldBe NotAuthorized
    }

    "be admitted only to the owner tier's oldest places" in {
      val s      = liveScenario("beta")
      val owned  = Vector(s, sibling(s), sibling(s), sibling(s))
      owned.zipWithIndex.foreach { case (p, i) => schedule(p, created = t0.plusSeconds(i.toLong)) }

      owned.map(admit(_)) shouldBe Vector(Inserted, Inserted, Inserted, CapExceeded)

      val free = liveScenario("free")
      schedule(free)
      admit(free) shouldBe CapExceeded
      admit(free, LiveScheduleConfig.Defaults.copy(maxFree = 1)) shouldBe Inserted
    }
  }

  "Repeated breaches by live runs" should {

    "raise one alert event, not one a run" in {
      val s = liveScenario()
      schedule(s)
      val outputs = new OutputRepository(ctx)
      val rules   = new AlertRuleRepository(ctx)
      val step    = await(pipelineStepRepo.insertInternal(s.pid, "limit", LimitConfig(10), enabled = true, parentStepId = None, explicitRootId = None))
      val output  = await(outputs.insertInternal(s.pid, Some(step.id), s.owner, "rows", OutputKind.Table, explicitRootId = None, actor = s.user))
      val rule = await(rules.insert(AlertRule(
        id = AlertRuleId(UUID.randomUUID().toString), ownerId = s.owner, targetOutputId = output.id, metric = "*", // the row count
        condition = JsObject("comparator" -> JsString("gt"), "threshold" -> JsNumber(0)), name = "any rows", enabled = true,
        severity = Severity.Warning, createdAt = t0, updatedAt = t0
      ), s.user))
      val service = new PipelineRunService(
        pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null,
        new LocalFileSystem(Paths.get("/")), outputRepo = outputs,
        alertEvaluationService = new AlertEvaluationService(rules, new AlertEventRepository(ctx), new OutputHistoryRepository(ctx))
      )

      (1 to 3).foreach(_ => submit(service, s, TriggerSource.Live).isRight shouldBe true)

      countRuns(s, "live", "succeeded") shouldBe 3
      await(db.run(sql"SELECT count(*) FROM alert_events WHERE alert_rule_id = ${rule.id.value}".as[Int].head)) shouldBe 1
    }
  }

  "Live run history" should {

    /** `n` finished runs, one a second, the newest `ageSeconds` old. */
    def seedRuns(s: Scenario, n: Int, source: String, status: String, ageSeconds: Int): Unit = {
      val _ = await(db.run(
        sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, trigger_source)
               SELECT gen_random_uuid()::text, ${s.pid.value}, $status, now() - make_interval(secs => $ageSeconds + i),
                      now() - make_interval(secs => $ageSeconds + i), $source
               FROM generate_series(0, $n - 1) AS i"""
      ))
    }

    "keep the 50 newest and the 10 newest failed live runs, and leave other runs" in {
      val s = liveScenario()
      seedRuns(s, 2, "manual", "succeeded", ageSeconds = 100000)
      seedRuns(s, 15, "live", "failed", ageSeconds = 5000)
      seedRuns(s, 300, "live", "succeeded", ageSeconds = 10)

      await(pipelineRunRepo.deleteOldLiveRunsInternal(s.pid))

      countRuns(s, "live", "succeeded") shouldBe 50
      countRuns(s, "live", "failed") shouldBe 10
      countRuns(s, "manual", "succeeded") shouldBe 2
    }

    "not be counted or deleted by the retention of other runs" in {
      val s = liveScenario()
      seedRuns(s, 15, "manual", "succeeded", ageSeconds = 200000)
      seedRuns(s, 320, "live", "succeeded", ageSeconds = 10)

      await(pipelineRunRepo.deleteOldRunsInternal(s.pid))

      countRuns(s, "manual", "succeeded") shouldBe 10
      countRuns(s, "live", "succeeded") shouldBe 320
    }

    "be trimmed as live runs are admitted, the recorded unrunnable ones too" in {
      val s = liveScenario()
      schedule(s)
      seedRuns(s, 80, "live", "succeeded", ageSeconds = 10)
      val service = runService()

      await(service.recordUnrunnable(s.pid, "step not set up", s.user, TriggerSource.Live, pruneOldRuns = true))

      countRuns(s, "live", "failed") shouldBe 1
      countRuns(s, "live", "succeeded") shouldBe 49
    }
  }

  "The database" should {

    "call a schedule live exactly when the code does" in {
      val s  = liveScenario()
      val id = schedule(s)
      val expressions = Seq("0s", "1s", "5s", "05s", "0005s", "59s", "60s", "99s", "100s", "600s", "1m", "59m", "1h", "1d", "* * * * *")
      for (kind <- Seq(ScheduleKind.Interval, ScheduleKind.Cron); expression <- expressions) {
        val kindText = ScheduleKind.asString(kind)
        await(db.run(sqlu"UPDATE pipeline_schedules SET kind = $kindText, expression = $expression WHERE id = ${id.value}"))
        val column = await(db.run(sql"SELECT is_live FROM pipeline_schedules WHERE id = ${id.value}".as[Boolean].head))
        withClue(s"$kindText $expression")(column shouldBe ScheduleCadence.isLive(kind, expression))
      }
    }

    "claim one occurrence once, not while a run is open, and return the time as stored" in {
      val s  = liveScenario()
      val id = schedule(s)
      // Finer than the column keeps.
      val next = t0.plusSeconds(5).plusNanos(1234)

      val stored = await(scheduleRepo.claimDue(id, t0, t0, Some(next))).flatten.get
      stored shouldBe t0.plusSeconds(5).plusNanos(1000)
      await(scheduleRepo.claimDue(id, t0, t0, Some(next))) shouldBe None

      admit(s) shouldBe Inserted
      await(scheduleRepo.claimDue(id, stored, stored, Some(stored.plusSeconds(5)))) shouldBe None
      await(db.run(sqlu"UPDATE pipeline_runs SET completed_at = now() WHERE pipeline_id = ${s.pid.value}"))
      await(scheduleRepo.claimDue(id, stored, stored, Some(stored.plusSeconds(5)))) shouldBe defined
    }

    "give a never-computed schedule one first time, and report each write of a schedule" in {
      val s       = liveScenario()
      val changed = mutable.Buffer.empty[PipelineId]
      val repo    = new PipelineScheduleRepository(ctx, onChanged = changed += _)
      val id      = PipelineScheduleId(UUID.randomUUID().toString)
      val row     = PipelineSchedule(id, s.pid, ScheduleKind.Interval, "5s", enabled = true, "UTC", None, None, t0, t0)
      await(repo.upsert(row, s.user))
      val port = new RepositoryLiveSchedulePort(repo, _ => Future.unit)

      await(port.arm(row, t0.plusSeconds(5))).flatMap(_.schedule.nextRunAt) shouldBe Some(t0.plusSeconds(5))
      await(port.arm(row, t0.plusSeconds(9))).flatMap(_.schedule.nextRunAt) shouldBe Some(t0.plusSeconds(5))
      await(repo.delete(s.pid, s.user)) shouldBe true
      await(port.read(s.pid)) shouldBe None
      changed shouldBe Seq(s.pid, s.pid)
    }
  }
}
