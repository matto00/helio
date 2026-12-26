package com.helio.app

import com.helio.services.twitch.TwitchValidationPass
import org.apache.pekko.actor.typed.Behavior
import org.apache.pekko.actor.typed.scaladsl.{Behaviors, TimerScheduler}

import scala.concurrent.duration._
import scala.util.{Failure, Try}

/** HEL-2257 D6: thin self-arming timer around [[TwitchValidationPass]], shaped like [[RunHeartbeatActor]]: the next pass is armed 60 s after the
 *  last one ended. The first is armed at boot, not run at once. */
object TwitchTokenValidationActor {

  sealed trait Command
  private case object Run                       extends Command
  private case class Ran(result: Try[Int])      extends Command

  val Interval: FiniteDuration = 60.seconds

  def apply(pass: TwitchValidationPass, interval: FiniteDuration = Interval): Behavior[Command] =
    Behaviors.withTimers { timers =>
      timers.startSingleTimer(Run, interval)
      active(pass, timers, interval)
    }

  private def active(pass: TwitchValidationPass, timers: TimerScheduler[Command], interval: FiniteDuration): Behavior[Command] =
    Behaviors.receive { (context, message) =>
      message match {
        case Run =>
          context.pipeToSelf(pass.run())(Ran)
          Behaviors.same
        case Ran(result) =>
          result match {
            case Failure(ex) => context.log.error("The Twitch validation pass failed ({})", ex.getClass.getName)
            case _           => ()
          }
          timers.startSingleTimer(Run, interval)
          Behaviors.same
      }
    }
}
