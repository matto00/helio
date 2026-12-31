package com.helio.app

import com.helio.domain.model.PipelineId
import com.helio.domain.util.SystemClock
import com.helio.infrastructure.persistence.pipelines.{PipelineScheduleRepository, TickCandidate}
import com.helio.services.pipelines.{LiveScheduleConfig, LiveScheduleEngine, LiveScheduleSink, PipelineSchedulerService, RepositoryLiveSchedulePort}
import org.apache.pekko.actor.typed.ActorRef
import org.apache.pekko.actor.typed.scaladsl.ActorContext

import java.util.concurrent.atomic.AtomicReference

/** HEL-2258 D4: the late-bound target of the schedule repository's write listener and of the tick, the same shape as
 *  [[AutoRunDeadlineWake]]. Before [[start]] a message is dropped (the next tick is the backstop). Never blocks. */
final class LiveScheduleWake extends LiveScheduleSink {
  private val target = new AtomicReference[Option[ActorRef[LiveScheduleEngine.Event]]](None)

  /** Spawns this backend's live scheduler and binds it. */
  def start(context: ActorContext[_], schedules: PipelineScheduleRepository, scheduler: PipelineSchedulerService): Unit = {
    val port = new RepositoryLiveSchedulePort(schedules, scheduler.runClaimed _)(context.executionContext)
    target.set(Some(context.spawn(LiveScheduleActor(port, SystemClock, LiveScheduleConfig.fromEnv()), "live-schedules")))
  }

  def changed(pipelineId: PipelineId): Unit = target.get().foreach(_ ! LiveScheduleEngine.Changed(pipelineId))

  def sync(live: Vector[TickCandidate]): Unit = target.get().foreach(_ ! LiveScheduleEngine.Sync(live))
}
