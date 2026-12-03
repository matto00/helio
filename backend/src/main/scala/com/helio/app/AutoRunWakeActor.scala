package com.helio.app

import com.helio.domain.model.PipelineId
import com.helio.domain.util.Clock
import org.apache.pekko.actor.typed.Behavior
import org.apache.pekko.actor.typed.scaladsl.{ActorContext, Behaviors, TimerScheduler}

import java.time.{Duration, Instant}
import scala.concurrent.Future
import scala.concurrent.duration.{DurationLong, FiniteDuration}
import scala.util.{Failure, Success, Try}

/** HEL-1167 (design.md D3): one-shot, per-pipeline deadline wakes for dataset-write auto-runs.
 *
 *  A write that arms a debounce row sends [[WakeAt]]; the actor starts a single timer keyed by pipeline id (a later arm
 *  for the same pipeline replaces it) and, when it fires, runs `fire` -- the write-scoped claim-and-fire pass
 *  (`PipelineSchedulerService.fireDueAutoRun`), the SAME atomic claim and per-row handling the scheduler tick uses. This
 *  actor submits nothing itself, so exclusivity rests on that claim alone. Timers are in memory; the tick is the backstop.
 *
 *  Per pipeline at most one pass is in flight. A pass that submitted a run stays open for that run's duration (the same as
 *  on the tick), so a [[Fire]] arriving meanwhile is queued -- coalesced into ONE re-run that starts, with a fresh `now`,
 *  when the pass completes. No blocking and no `Thread.sleep`: timers plus `pipeToSelf`. */
object AutoRunWakeActor {

  sealed trait Command
  /** A write armed `pipelineId`'s debounce row to fire at `fireAt`. */
  final case class WakeAt(pipelineId: PipelineId, fireAt: Instant)        extends Command
  final case class Fire(pipelineId: PipelineId)                           extends Command
  private final case class PassDone(pipelineId: PipelineId, result: Try[Int]) extends Command

  /** Absorbs DB timestamp truncation so the pass is not a hair early. */
  val Grace: FiniteDuration = 100.millis

  /** @param fire  the write-scoped pass for one pipeline at `now`, completing with how many rows it claimed
   *  @param clock the REAL system clock in production: the write path's `fireAt` comes from `Instant.now()` */
  def apply(fire: (PipelineId, Instant) => Future[Int], clock: Clock): Behavior[Command] =
    Behaviors.setup { context =>
      Behaviors.withTimers { timers =>
        new Runner(context, timers, fire, clock).running(inFlight = Set.empty, pending = Set.empty)
      }
    }

  private final class Runner(
      context: ActorContext[Command],
      timers: TimerScheduler[Command],
      fire: (PipelineId, Instant) => Future[Int],
      clock: Clock
  ) {

    def running(inFlight: Set[PipelineId], pending: Set[PipelineId]): Behavior[Command] =
      Behaviors.receiveMessage {
        case WakeAt(pipelineId, fireAt) =>
          val untilFire = Duration.between(clock.now(), fireAt).toMillis.max(0L)
          timers.startSingleTimer(pipelineId.value, Fire(pipelineId), untilFire.millis + Grace)
          Behaviors.same

        case Fire(pipelineId) =>
          if (inFlight.contains(pipelineId)) running(inFlight, pending + pipelineId)
          else { startPass(pipelineId); running(inFlight + pipelineId, pending) }

        case PassDone(pipelineId, result) =>
          result match {
            case Success(claimed) =>
              if (claimed > 0) context.log.info("AutoRunWakeActor: deadline pass claimed auto-run for pipeline {}", pipelineId.value)
            case Failure(ex) =>
              context.log.error(s"AutoRunWakeActor: deadline pass failed for pipeline ${pipelineId.value}", ex)
          }
          if (pending.contains(pipelineId)) { startPass(pipelineId); running(inFlight, pending - pipelineId) }
          else running(inFlight - pipelineId, pending)
      }

    private def startPass(pipelineId: PipelineId): Unit = {
      val pass = Try(fire(pipelineId, clock.now())).fold(Future.failed, identity)
      context.pipeToSelf(pass)(PassDone(pipelineId, _))
    }
  }
}
