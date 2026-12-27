package com.helio.app

import com.helio.services.twitch.TwitchValidationPass
import org.apache.pekko.actor.typed.ActorSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2257 D6: the timer behind the hourly rule. A guard: the first pass waits for the interval, and a failed pass still arms the next. */
class TwitchTokenValidationActorSpec extends AnyWordSpec with Matchers {

  "the validation actor" should {
    "run first after the interval, not at boot, and again after a pass that failed" in {
      val runs  = new LinkedBlockingQueue[java.lang.Long]()
      val calls = new AtomicInteger(0)
      val pass = new TwitchValidationPass(null, null, () => Set.empty)(ExecutionContext.global) {
        override def run(): Future[Int] = {
          runs.add(System.nanoTime())
          if (calls.incrementAndGet() == 1) Future.failed(new RuntimeException("database down")) else Future.successful(0)
        }
      }
      val started = System.nanoTime()
      val system  = ActorSystem(TwitchTokenValidationActor(pass, 500.millis), "twitch-validation-spec")
      try {
        val first = runs.poll(10, TimeUnit.SECONDS)
        first should not be null
        (first.longValue - started).nanos.toMillis should be >= 450L
        val second = runs.poll(10, TimeUnit.SECONDS)
        second should not be null
        (second.longValue - first.longValue).nanos.toMillis should be >= 450L
      } finally {
        system.terminate()
        Await.result(system.whenTerminated, 10.seconds)
        ()
      }
    }
  }
}
