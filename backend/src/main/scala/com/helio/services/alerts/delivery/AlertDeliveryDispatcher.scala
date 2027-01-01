package com.helio.services.alerts.delivery

import org.apache.pekko.actor.typed.ActorSystem
import org.slf4j.LoggerFactory

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.{Failure, Success}

/** HEL-517 D4: tells every channel about a newly fired alert. Nothing waits for it, and one channel's failure or slowness
 *  does not reach another. A failing channel is tried three times, then logged. `wait` is the delay between tries. */
class AlertDeliveryDispatcher(channels: Seq[AlertDeliveryChannel], wait: FiniteDuration => Future[Unit])(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[AlertDeliveryDispatcher])

  def newlyFired(notification: AlertNotification): Unit =
    channels.foreach(attempt(_, notification, AlertDeliveryDispatcher.RetryDelays))

  private def attempt(channel: AlertDeliveryChannel, notification: AlertNotification, delays: List[FiniteDuration]): Unit =
    Future.delegate(channel.deliver(notification)).onComplete {
      case Success(_) => ()
      case Failure(e) =>
        delays match {
          case next :: rest => wait(next).onComplete(_ => attempt(channel, notification, rest))
          case Nil          =>
            log.error(
              "AlertDeliveryDispatcher: delivery failed channel={} event={} rule={} error={}",
              channel.name, notification.event.id.value, notification.rule.id.value, e.getClass.getName
            )
        }
    }
}

object AlertDeliveryDispatcher {

  val RetryDelays: List[FiniteDuration] = List(1.second, 5.seconds)

  /** No channel: for callers that only evaluate. */
  val none: AlertDeliveryDispatcher = new AlertDeliveryDispatcher(Nil, _ => Future.unit)(ExecutionContext.parasitic)

  /** Waits between tries on the actor system's scheduler. */
  def apply(channels: Seq[AlertDeliveryChannel])(implicit system: ActorSystem[_]): AlertDeliveryDispatcher = {
    val ec = system.executionContext
    new AlertDeliveryDispatcher(
      channels,
      delay => {
        val done = Promise[Unit]()
        system.scheduler.scheduleOnce(delay, () => { done.success(()); () })(ec)
        done.future
      }
    )(ec)
  }
}
