package com.helio.app

import com.helio.domain.util.Clock
import com.helio.services.pipelines.{LiveScheduleConfig, LiveScheduleEngine, LiveSchedulePort}
import org.apache.pekko.actor.typed.Behavior
import org.apache.pekko.actor.typed.scaladsl.Behaviors

import java.time.Duration
import scala.concurrent.duration.{DurationLong, FiniteDuration}
import scala.util.{Failure, Success}

/** HEL-2258 D4: one per backend. A thin wrapper that gives [[LiveScheduleEngine]] one thread and one timer, armed for
 *  the earliest time any of its schedules is due. */
object LiveScheduleActor {

  /** So the database does not see a claim a hair before the due time it stored. */
  private val Grace: FiniteDuration = 50.millis

  def apply(port: LiveSchedulePort, clock: Clock, config: LiveScheduleConfig): Behavior[LiveScheduleEngine.Event] =
    Behaviors.setup { context =>
      Behaviors.withTimers { timers =>
        val engine = new LiveScheduleEngine(port, clock, config, work =>
          context.pipeToSelf(work) {
            case Success(event) => event
            case Failure(ex) =>
              context.log.error("LiveScheduleActor: work failed outside the engine", ex)
              LiveScheduleEngine.Wake
          }
        )(context.executionContext)

        Behaviors.receiveMessage { event =>
          engine.handle(event)
          engine.nextWakeAt match {
            case Some(at) =>
              val delay = Duration.between(clock.now(), at).toMillis.max(0L)
              timers.startSingleTimer(LiveScheduleEngine.Wake, delay.millis + Grace)
            case None => timers.cancel(LiveScheduleEngine.Wake)
          }
          Behaviors.same
        }
      }
    }
}
