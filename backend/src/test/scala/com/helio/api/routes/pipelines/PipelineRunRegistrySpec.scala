package com.helio.api.routes.pipelines

import com.helio.api.routes.pipelines.RunStatusEvent
import com.helio.api.routes.pipelines.PipelineRunRegistry
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.{Attributes, Materializer}
import org.apache.pekko.stream.scaladsl.Sink
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.annotation.tailrec
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt
import scala.util.{Failure, Success, Try}

/** Unit tests for PipelineRunRegistry publish/subscribe behaviour.
  * These tests exercise the registry in isolation (no HTTP layer).
  */
class PipelineRunRegistrySpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Eventually {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  "PipelineRunRegistry" should {

    "publish events to a subscriber in the order they were sent" in {
      val registry = new PipelineRunRegistry()
      val pid      = "pipe-registry-order"

      // Subscribe BEFORE publishing so the actor ref is stored.
      val eventsFuture = registry
        .subscribe(pid)
        .take(3)
        .runWith(Sink.seq)(Materializer(system))

      // Publish three events; the third is terminal and completes the source.
      registry.publish(pid, RunStatusEvent("queued"))
      registry.publish(pid, RunStatusEvent("running"))
      registry.publish(pid, RunStatusEvent("succeeded", rowCount = Some(7)))

      val events = Await.result(eventsFuture, 5.seconds)

      events should have size 3
      events(0).status   shouldBe "queued"
      events(1).status   shouldBe "running"
      events(2).status   shouldBe "succeeded"
      events(2).rowCount shouldBe Some(7)
    }

    "complete the source stream when a terminal event is published" in {
      val registry = new PipelineRunRegistry()
      val pid      = "pipe-registry-terminal"

      val eventsFuture = registry
        .subscribe(pid)
        .runWith(Sink.seq)(Materializer(system))

      registry.publish(pid, RunStatusEvent("queued"))
      registry.publish(pid, RunStatusEvent("failed", errorLog = Some("boom")))

      val events = Await.result(eventsFuture, 5.seconds)

      events should have size 2
      events(1).status   shouldBe "failed"
      events(1).errorLog shouldBe Some("boom")
    }

    "be a no-op when publishing to a pipeline with no subscriber" in {
      val registry = new PipelineRunRegistry()
      // Should not throw
      registry.publish("no-subscriber", RunStatusEvent("queued"))
    }

    // HEL-1168 task 3.2: closes the pre-fix red (single-slot `put` overwrite silently starved
    // the first of two concurrent subscribers -- demonstrated separately, see files-modified.md,
    // by reverting this file's `refs` map to the old `ConcurrentHashMap[String, ActorRef]` shape
    // and re-running this exact test).
    "deliver a published event to BOTH of two concurrently subscribed clients for the same pipeline" in {
      val registry = new PipelineRunRegistry()
      val pid      = "pipe-registry-multi-subscriber"

      val firstFuture  = registry.subscribe(pid).take(1).runWith(Sink.seq)(Materializer(system))
      val secondFuture = registry.subscribe(pid).take(1).runWith(Sink.seq)(Materializer(system))

      registry.publish(pid, RunStatusEvent("running"))

      Await.result(firstFuture, 5.seconds).map(_.status)  shouldBe Seq("running")
      Await.result(secondFuture, 5.seconds).map(_.status) shouldBe Seq("running")
    }

    // HEL-1168 task 1.3: a terminal event must reach EVERY current subscriber, not just one,
    // before the pipeline's map entry is cleared.
    "deliver a terminal event to both of two subscribed clients before clearing the pipeline entry" in {
      val registry = new PipelineRunRegistry()
      val pid      = "pipe-registry-multi-subscriber-terminal"

      val firstFuture  = registry.subscribe(pid).runWith(Sink.seq)(Materializer(system))
      val secondFuture = registry.subscribe(pid).runWith(Sink.seq)(Materializer(system))

      registry.publish(pid, RunStatusEvent("queued"))
      registry.publish(pid, RunStatusEvent("succeeded", rowCount = Some(4)))

      val firstEvents  = Await.result(firstFuture, 5.seconds)
      val secondEvents = Await.result(secondFuture, 5.seconds)
      firstEvents.map(_.status)  shouldBe Seq("queued", "succeeded")
      secondEvents.map(_.status) shouldBe Seq("queued", "succeeded")
    }

    // HEL-2276 D2 (HEL-2273 G4): a subscriber that arrives while a terminal event is being delivered gets that event or stays
    // registered for the next one; it is never left in a set the delivery then throws away, and never completed without it.
    // The subscribers already there widen the delivery to milliseconds; the late one is started at a different point of it
    // in each round (0 to 3 ms after the delivery began), so several rounds land in the middle.
    "not lose a subscriber that arrives while a terminal event is being delivered" in {
      val registry = new PipelineRunRegistry()
      val mat      = Materializer(system)
      val lost = (0 until 60).count { round =>
        val pid = s"pipe-registry-race-$round"
        (1 to 1000).foreach(_ => registry.subscribe(pid).runWith(Sink.ignore)(mat))
        val publisher = new Thread(() => registry.publish(pid, RunStatusEvent("succeeded")))
        publisher.start()
        val startAt = System.nanoTime() + (round % 30) * 100000L
        while (System.nanoTime() < startAt) Thread.onSpinWait()
        val late = registry.subscribe(pid).runWith(Sink.seq)(mat)
        publisher.join()
        registry.publish(pid, RunStatusEvent("succeeded"))
        !Try(Await.result(late, 1.second)).toOption.exists(_.nonEmpty)
      }
      lost shouldBe 0
    }

    "keep a shared subscription across finished runs, carrying only terminal events, each with its pipeline" in {
      val registry = new PipelineRunRegistry()
      val mat      = Materializer(system)
      val events   = registry.subscribeMany(Seq("shared-a", "shared-b")).source.take(3).runWith(Sink.seq)(mat)
      val single   = registry.subscribe("shared-a").runWith(Sink.seq)(mat)

      registry.publish("shared-a", RunStatusEvent("running"))
      registry.publish("shared-a", RunStatusEvent("succeeded"))
      registry.publish("shared-b", RunStatusEvent("failed"))
      registry.publish("shared-a", RunStatusEvent("dry_run"))

      Await.result(events, 5.seconds).map { case (pid, e) => pid -> e.status } shouldBe
        Seq("shared-a" -> "succeeded", "shared-b" -> "failed", "shared-a" -> "dry_run")
      Await.result(single, 5.seconds).map(_.status) shouldBe Seq("running", "succeeded")
    }

    "take a pipeline out of a shared subscription, then all of them on close, leaving no entry behind" in {
      val registry = new PipelineRunRegistry()
      val shared   = registry.subscribeMany(Seq("gone-a", "gone-b"))
      val events   = shared.source.runWith(Sink.seq)(Materializer(system))

      shared.remove("gone-a")
      registry.subscriberCountForTest("gone-a") shouldBe 0
      registry.publish("gone-a", RunStatusEvent("succeeded"))
      registry.publish("gone-b", RunStatusEvent("succeeded"))
      shared.close()

      Await.result(events, 5.seconds).map(_._1) shouldBe Seq("gone-b")
      eventually(timeout(2.seconds))(registry.subscriberCountForTest("gone-b") shouldBe 0)
    }

    // A silently dropped event would leave a card old for good; a failed stream makes the page reopen and catch up.
    "fail a shared subscription whose reader falls more than 256 events behind" in {
      val registry = new PipelineRunRegistry()
      val shared   = registry.subscribeMany(Seq("slow"))
      val queue    = shared.source.runWith(Sink.queue().withAttributes(Attributes.inputBuffer(1, 1)))(Materializer(system))
      (1 to 400).foreach(i => registry.publish("slow", RunStatusEvent("succeeded", runId = Some(s"r$i"))))

      @tailrec
      def drain(read: Int): Int = Try(Await.result(queue.pull(), 5.seconds)) match {
        case Success(Some(_)) => drain(read + 1)
        case Success(None)    => fail("the stream completed normally")
        case Failure(_)       => read
      }
      drain(0) should be < 400
      eventually(timeout(2.seconds))(registry.subscriberCountForTest("slow") shouldBe 0)
    }

    // HEL-1168 task 1.2: a subscriber whose stream has terminated (client disconnect --
    // simulated here via `take(1)`'s well-established cancel-after-first-element semantics,
    // already relied on elsewhere in this file) must be removed from the pipeline's subscriber
    // set, and its removal must not affect delivery to a still-live subscriber of the same
    // pipeline.
    "remove a disconnected subscriber from the set, without affecting a still-connected one" in {
      val registry = new PipelineRunRegistry()
      val pid      = "pipe-registry-disconnect-cleanup"

      // `take(1)` completes (and so cancels) the "disconnecting" subscriber's stream right after
      // its first element -- this test's simulated client disconnect. `take(2)` keeps the
      // "still-connected" subscriber alive across BOTH publishes below, so it is genuinely still
      // live (not itself completed) at the point the second publish happens.
      val disconnectingFuture  = registry.subscribe(pid).take(1).runWith(Sink.seq)(Materializer(system))
      val stillConnectedFuture = registry.subscribe(pid).take(2).runWith(Sink.seq)(Materializer(system))

      // Both subscribers receive this one.
      registry.publish(pid, RunStatusEvent("queued"))
      Await.result(disconnectingFuture, 5.seconds).map(_.status) shouldBe Seq("queued")

      // Wait deterministically for watchTermination's async removal callback to have actually
      // run, rather than racing it with a fixed sleep -- otherwise this test could pass even
      // with a broken cleanup, purely by timing luck.
      eventually(timeout(2.seconds)) {
        registry.subscriberCountForTest(pid) shouldBe 1
      }

      registry.publish(pid, RunStatusEvent("running"))

      Await.result(stillConnectedFuture, 5.seconds).map(_.status) shouldBe Seq("queued", "running")
    }
  }
}
