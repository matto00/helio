package com.helio.testsupport

import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines._
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.pipelines._
import com.helio.spark.PipelineRunCache
import org.scalatest.Suite
import slick.jdbc.PostgresProfile.api._

import java.nio.file.Paths
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.jdk.CollectionConverters._

/** A clock a spec moves by hand. */
final class SimClock(@volatile var instant: Instant) extends Clock {
  override def now(): Instant = instant
}

/** The run repository on simulated time, with runs that stay in flight until released: `started_at` is the simulated
 *  time (production stamps `Instant.now()`), and an admitted run waits in the post-admission retention step, so it
 *  holds its slot of the owner's concurrency cap. Counts the refusals of that cap, each of which already took a rate
 *  slot. */
final class GatedRunRepository(ctx: DbContext, clock: Clock)(implicit ec: ExecutionContext) extends PipelineRunRepository(ctx)(ec) {

  private val gates = new ConcurrentHashMap[String, (Instant, Promise[Unit])]()
  val capRefusals   = new AtomicInteger(0)
  @volatile var holding = true

  override def insertRunIfUnderConcurrencyCap(
      runId: PipelineRunId,
      pipelineId: PipelineId,
      startedAt: Instant,
      user: AuthenticatedUser,
      triggerSource: String,
      triggeredByTokenId: Option[String],
      maxConcurrent: Int,
      triggeredByUserId: Option[String]
  ): Future[PipelineRunRepository.ConcurrencyCapResult] =
    super
      .insertRunIfUnderConcurrencyCap(runId, pipelineId, clock.now(), user, triggerSource, triggeredByTokenId, maxConcurrent, triggeredByUserId)
      .map { result =>
        if (result == PipelineRunRepository.ConcurrencyCapResult.CapExceeded) capRefusals.incrementAndGet()
        result
      }

  override def deleteOldRuns(pipelineId: PipelineId, user: AuthenticatedUser, keepN: Int): Future[Unit] =
    if (!holding) Future.successful(())
    else {
      val gate = Promise[Unit]()
      gates.put(pipelineId.value, clock.now() -> gate)
      gate.future
    }

  /** Lets every run admitted at or before `admittedBy` finish; returns their pipeline ids. */
  def release(admittedBy: Instant): Vector[String] =
    gates.asScala.toVector.collect { case (pid, (at, gate)) if !at.isAfter(admittedBy) =>
      gates.remove(pid)
      gate.trySuccess(())
      pid
    }
}

/** One backend instance on a [[SimClock]]: the real debounce repository, scheduler tick, firer, run service and HEL-505
 *  guard (10 runs per 60 s, 3 at once), with gated runs. */
trait SimulatedAutoRunSupport extends WebhookAutoRunSupport { this: Suite =>

  protected final class SimInstance(val clock: SimClock) {
    val repo: PipelineAutoRunDebounceRepository = plainRepo
    val runs: GatedRunRepository                = new GatedRunRepository(ctx, clock)
    val trigger = new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, repo)
    private val guard = PipelineRunGuardConfig(
      rateLimitPerWindow = 10, rateWindowSeconds = 60, maxConcurrent = 3, concurrencyRetryAfterSeconds = 15,
      sourceFetchRateLimitPerWindow = 30, staleRunAfterSeconds = 1000000L
    )
    val runService = new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, runs, new PipelineRunCache(), registry = null,
      new LocalFileSystem(Paths.get("/")), pipelineRunGuardRepo = guardRepo, guardConfig = guard,
      outputRepo = new OutputRepository(ctx), guardClock = clock, autoRunDebounceRepo = repo
    )

    /** A manual run that finishes at once, whatever is gated. */
    def submitManual(pid: PipelineId, owner: UserId): Boolean = {
      runs.holding = false
      try await(runService.submit(pid, isDry = false, AuthenticatedUser(owner))).isRight
      finally runs.holding = true
    }
    val scheduler = new PipelineSchedulerService(
      scheduleRepo, pipelineRepo, pipelineStepRepo, runs, runService, clock,
      autoRunDebounceRepo = repo, autoRunTriggerService = trigger
    )

    private var ticks = Vector.empty[Future[Unit]]

    /** One scheduler tick, returning once every due row it claimed is either handed on to a run or given back. */
    def tick(): Unit = {
      ticks :+= scheduler.tickAndAwaitRuns()
      settle(afterTick = true)
    }

    /** Ends the runs that have been in flight for `seconds`. */
    def finishRunsOlderThan(seconds: Long): Unit =
      if (runs.release(clock.now().minusSeconds(seconds)).nonEmpty) settle(afterTick = false)

    def drain(): Unit = {
      runs.holding = false
      runs.release(clock.now().plusSeconds(1000000L))
      ticks.foreach(await(_))
    }

    /** No row is between its claim and its run record, or between its run's end and the claim's release; after a tick,
     *  also no due row of an idle pipeline is still waiting for the claim. */
    private def settle(afterTick: Boolean): Unit = {
      val now = Timestamp.from(clock.now())
      def unsettled: Int = await(db.run(
        sql"""SELECT count(*) FROM pipeline_auto_run_debounce d
              WHERE (d.claimed_at IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pipeline_runs r
                       WHERE r.pipeline_id = d.pipeline_id AND r.completed_at IS NULL AND r.trigger_source = 'auto-run'))
                 OR ($afterTick AND d.claimed_at IS NULL AND d.fire_at <= $now AND NOT EXISTS (SELECT 1 FROM pipeline_runs r
                       WHERE r.pipeline_id = d.pipeline_id AND r.completed_at IS NULL))""".as[Int].head))
      val deadline = Instant.now().plusSeconds(20)
      while (unsettled > 0) {
        if (Instant.now().isAfter(deadline)) throw new AssertionError(s"$unsettled debounce rows did not settle at ${clock.now()}")
        Thread.sleep(2)
      }
    }
  }

  /** The owner's rate slots taken per 60 s window, in seconds from [[t0]]. */
  protected def slotsPerWindow(owner: UserId): Vector[(Long, Int)] =
    await(db.run(sql"""SELECT window_start, request_count FROM pipeline_run_rate_window
                       WHERE user_id = ${owner.value}::uuid ORDER BY window_start""".as[(Timestamp, Int)]))
      .map { case (start, count) => (start.toInstant.getEpochSecond - t0.getEpochSecond) -> count }
}
