package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.PutPipelineScheduleRequest
import com.helio.domain.model._
import com.helio.domain.steps.{AssertConfig, AssertRule, LimitConfig}
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.testsupport.{LiveScheduleSeeds, LiveScheduleServices}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.Paths
import java.util.UUID

/** HEL-2258 D17: a live pipeline saves at most 1 MB of rows per run -- the rows of all its saved tables together, as the
 *  database stores them. Real runs, ticks and saves on a real database. */
class LiveScheduleDataLimitSpec extends AnyWordSpec with Matchers with FireTimeRunConfigGateSupport {

  private val Limit = 1048576L

  private def seeds = new LiveScheduleSeeds(db)

  private def runService(): PipelineRunService =
    new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo, new PipelineRunCache(), registry = null,
      new LocalFileSystem(Paths.get("/")), auditService = auditService, pipelineRunGuardRepo = guardRepo,
      guardConfig = bigGuard, outputRepo = new OutputRepository(ctx), nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    )

  private def scheduler(clock: FakeClock): PipelineSchedulerService =
    new PipelineSchedulerService(scheduleRepo, pipelineRepo, pipelineStepRepo, pipelineRunRepo, runService(), clock)

  /** A pipeline over a dataset of `rows` rows of about `bytes` each. */
  private def pipeline(rows: Int, bytes: Int): (AuthenticatedUser, String, PipelineId) = {
    val owner  = seeds.owner("owner")
    val source = seeds.dataset(owner, 0)
    seeds.setWideRows(source, rows, bytes)
    (owner, source, seeds.pipeline(owner, source))
  }

  private def output(pid: PipelineId, owner: AuthenticatedUser, step: Option[PipelineStepId] = None): Unit = {
    val _ = await(new OutputRepository(ctx).insertInternal(pid, step, owner.id, s"o-${UUID.randomUUID()}", OutputKind.Table,
      JsObject.empty, explicitRootId = None, actor = owner))
  }

  private def limitStep(pid: PipelineId): PipelineStepId =
    await(pipelineStepRepo.insertInternal(pid, "limit", LimitConfig(1000), enabled = true, parentStepId = None, explicitRootId = None)).id

  private def run(pid: PipelineId, owner: AuthenticatedUser): Unit = {
    await(runService().submit(pid, isDry = false, owner)) shouldBe a[Right[_, _]]
    ()
  }

  /** A run stopped by an assertion: it reads its source and saves nothing. */
  private def blockedRun(pid: PipelineId, owner: AuthenticatedUser): Unit = {
    val rule = AssertRule("notNull", Some("missing"), JsObject.empty, "error")
    val step = await(pipelineStepRepo.insertInternal(pid, "assert", AssertConfig(Vector(rule)), enabled = true, parentStepId = None, explicitRootId = None))
    val _    = await(runService().submit(pid, isDry = false, owner))
    await(db.run(sqlu"DELETE FROM pipeline_steps WHERE id = ${step.id.value}"))
    ()
  }

  private def save(pid: PipelineId, owner: AuthenticatedUser): Either[String, String] =
    await(LiveScheduleServices(ctx, scheduleRepo, pipelineRepo).put(pid, PutPipelineScheduleRequest("interval", "5s", None, "UTC"), owner))
      .fold(error => Left(error.message), saved => Right(saved.expression))

  private def stored(pid: PipelineId, owner: AuthenticatedUser): Unit = {
    val _ = await(scheduleRepo.upsert(PipelineSchedule(PipelineScheduleId(UUID.randomUUID().toString), pid, ScheduleKind.Interval,
      "5s", enabled = true, "UTC", Some(t0), None, t0, t0), owner))
  }

  private def schedule(pid: PipelineId): PipelineSchedule = await(scheduleRepo.findByPipelineIdInternal(pid)).get

  private def runsOf(pid: PipelineId): Vector[String] = await(pipelineRunRepo.listByPipelineInternal(pid)).map(_.triggerSource)

  private def refusal(size: String): String =
    s"The pipeline saves $size MB per run; a live schedule allows 1 MB. After reducing the rows or columns, run the pipeline once."

  "A live schedule's pipeline" should {

    "be allowed with exactly 1 MB of saved rows and refused with one byte more" in {
      cleanDb()
      val (owner, _, pid) = pipeline(1, 32)
      // Rows under 2 KB are stored as they are, each `length + overhead` bytes.
      seeds.savedRows(pid, 0, 999, 1000)
      val overhead = seeds.savedBytes(pid) / 1000 - 1000
      val room     = Limit - seeds.savedBytes(pid)
      val full     = (room / (1000 + overhead)).toInt - 1
      seeds.savedRows(pid, 1000, 999 + full, 1000)
      val last = (Limit - seeds.savedBytes(pid) - overhead).toInt
      seeds.savedRows(pid, 1000 + full, 1000 + full, last)
      seeds.savedBytes(pid) shouldBe Limit
      seeds.setMaxRows(pid, 10) // the row limit is another rule

      save(pid, owner) shouldBe Right("5s")

      seeds.dropSavedRow(pid, 1000 + full)
      seeds.savedRows(pid, 1000 + full, 1000 + full, last + 1)
      seeds.savedBytes(pid) shouldBe Limit + 1
      save(pid, owner).left.getOrElse("") should include(refusal("1.1"))
    }

    "be refused for few but very wide rows, with the size and the limit" in {
      cleanDb()
      val (owner, _, pid) = pipeline(300, 5000)
      output(pid, owner)
      run(pid, owner)
      seeds.savedBytes(pid) should be > 1400000L // random text is not stored compressed

      save(pid, owner) shouldBe Left(s"This pipeline cannot have a live schedule. ${refusal("1.5")} Use 1 minute or slower.")
    }

    "add up the rows of its saved tables" in {
      cleanDb()
      val (owner, _, pid) = pipeline(300, 2500)
      output(pid, owner)
      run(pid, owner)
      save(pid, owner) shouldBe Right("5s")
      val step = limitStep(pid)
      output(pid, owner, Some(step))
      run(pid, owner)

      save(pid, owner).left.getOrElse("") should include(refusal("1.5"))
    }

    // GUARD: green without D17 as well.
    "be told of the row limit first, and not of the size too" in {
      cleanDb()
      val (owner, _, pid) = pipeline(1, 32)
      seeds.savedRows(pid, 0, 999, 1500)
      seeds.setMaxRows(pid, 5000)

      val message = save(pid, owner).left.getOrElse("")

      message should include("5000 rows")
      message should not include "per run"
    }
  }

  "A live pipeline that grows past 1 MB" should {

    "save once more, then run once a minute with a notice until a smaller run has succeeded" in {
      cleanDb()
      val (owner, source, pid) = pipeline(300, 200)
      output(pid, owner)
      run(pid, owner)
      stored(pid, owner)
      seeds.setWideRows(source, 300, 5000)
      val clock = new FakeClock(t0)
      val s     = scheduler(clock)

      await(s.tickAndAwaitRuns())
      schedule(pid).expression shouldBe "5s"
      clock.set(t0.plusSeconds(5))
      await(s.tickAndAwaitRuns())

      (schedule(pid).expression, schedule(pid).slowedFrom) shouldBe (("1m", Some("5s")))
      schedule(pid).slowedReason shouldBe Some(s"${refusal("1.5")} The schedule was set to 1 minute.")
      runsOf(pid).count(_ == "live") shouldBe 1

      seeds.setWideRows(source, 300, 200)
      blockedRun(pid, owner) // saves nothing: the big rows are still there
      save(pid, owner).left.getOrElse("") should include("per run")
      run(pid, owner)
      save(pid, owner) shouldBe Right("5s")
    }

    // GUARD: green without D17 as well.
    "keep its speed through a failed run that read more and saved nothing" in {
      cleanDb()
      val (owner, source, pid) = pipeline(300, 200)
      output(pid, owner)
      run(pid, owner)
      seeds.setWideRows(source, 300, 5000)
      blockedRun(pid, owner)

      save(pid, owner) shouldBe Right("5s")
    }

    "be judged by its saved rows before its next run, also one stored before this change" in {
      cleanDb()
      val (owner, _, pid) = pipeline(1, 32)
      seeds.savedRows(pid, 0, 999, 1500)
      stored(pid, owner)

      await(scheduler(new FakeClock(t0)).tickAndAwaitRuns())

      schedule(pid).expression shouldBe "1m"
      schedule(pid).slowedReason.getOrElse("") should include(refusal("1.5"))
      runsOf(pid) shouldBe empty
    }

    "be slowed when an Output added to it saves the rows a second time" in {
      cleanDb()
      val (owner, _, pid) = pipeline(300, 2500)
      output(pid, owner)
      run(pid, owner)
      stored(pid, owner)
      val step = limitStep(pid)
      output(pid, owner, Some(step))
      await(runService().backfillOutputNode(pid, Some(step), owner, explicitRootId = None))

      await(scheduler(new FakeClock(t0)).tickAndAwaitRuns())

      schedule(pid).slowedReason.getOrElse("") should include(refusal("1.5"))
    }
  }
}
