package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.testsupport.{SimClock, SimulatedAutoRunSupport}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-604 task 4.6 (design D7a, the design gate's round 5 and 6 cases): a disturbance piles refused or overdue
 *  delivery runs up while a sender keeps posting. Afterwards at most one of the owner's rate windows is
 *  full, and every other one takes at most 4 of the 10 runs. The sender posts every [[StepSeconds]], which must stay under the 5 second
 *  debounce so that each post finds the one before it still pending. */
class WebhookAutoRunPileupSpec extends AnyWordSpec with Matchers with SimulatedAutoRunSupport {

  private val RunSeconds  = 20L
  private val StepSeconds = 4L

  private final case class Outcome(before: Vector[Int], after: Vector[Int], capRefusals: Int)

  /** Simulates up to `until` seconds in steps of [[StepSeconds]]. `posting` and `ticking` say whether the sender posts and the
   *  instance ticks at a second; `onStep` runs first, to start or end the disturbance. */
  private def simulate(n: Int, disturbance: (Long, Long), until: Long)(
      posting: Long => Boolean = _ => true,
      ticking: Long => Boolean = _ => true,
      onStep: (Long, UserId, Vector[PipelineId]) => Unit = (_, _, _) => ()
  ): Outcome = {
    cleanDb()
    val owner     = seedUser()
    val source    = seedWebhook(owner)
    val pipelines = Vector.fill(n)(seedPipeline(owner, source))
    val instance  = new SimInstance(new SimClock(t0))
    try {
      (0L until until by StepSeconds).foreach { s =>
        instance.clock.instant = at(s)
        onStep(s, owner, pipelines)
        instance.finishRunsOlderThan(RunSeconds)
        if (posting(s)) pipelines.foreach(pid => await(instance.repo.armForDelivery(pid, owner, owner, instance.clock.now _)))
        if (ticking(s)) instance.tick()
      }
    } finally instance.drain()
    val (from, to) = disturbance
    val windows    = slotsPerWindow(owner)
    Outcome(
      before = windows.collect { case (w, c) if w + 60 <= from => c },
      after = windows.collect { case (w, c) if w >= to => c },
      capRefusals = instance.runs.capRefusals.get()
    )
  }

  private def holdsTheBound(outcome: Outcome): Unit = {
    info(s"rate slots per window before: ${outcome.before.mkString(",")}; after: ${outcome.after.mkString(",")}; cap refusals: ${outcome.capRefusals}")
    outcome.before.foreach(_ should be <= 4)
    outcome.after.size should be >= 3
    outcome.after.count(_ > 4) should be <= 1
    all(outcome.after) should be > 0
  }

  "twelve pipelines whose owner's run slots are held for three minutes" should {
    "take at most one full rate window afterwards, then at most 4 per window" in {
      var held = Vector.empty[String]
      var manual: Option[PipelineId] = None
      val outcome = simulate(12, disturbance = (60L, 240L), until = 480L)(onStep = (s, owner, _) => {
        if (s == 60L) {
          val own = seedPipeline(owner, seedDataset(owner))
          manual = Some(own)
          held = Vector.fill(3)(insertRun(own, at(s), trigger = "manual", open = true))
        }
        if (s == 240L) held.foreach(deleteRun)
      })
      holdsTheBound(outcome)
    }
  }

  "twenty pipelines whose instance is down for five minutes" should {
    "take at most one full rate window afterwards, then at most 4 per window" in {
      val down    = (s: Long) => s >= 60L && s < 360L
      val outcome = simulate(20, disturbance = (60L, 360L), until = 600L)(posting = s => !down(s), ticking = s => !down(s))
      outcome.capRefusals should be > 0
      holdsTheBound(outcome)
    }
  }

  "thirty pipelines whose delivery runs all fall overdue together" should {
    "take at most one full rate window afterwards, then at most 4 per window" in {
      var held = Vector.empty[String]
      // Every pipeline has a manual run in flight, so its delivery run waits, due, until they all end at once.
      val outcome = simulate(30, disturbance = (60L, 360L), until = 600L)(onStep = (s, _, pipelines) => {
        if (s == 60L) held = pipelines.map(pid => insertRun(pid, at(s), trigger = "manual", open = true))
        if (s == 360L) held.foreach(deleteRun)
      })
      outcome.capRefusals should be > 0
      holdsTheBound(outcome)
    }
  }
}
