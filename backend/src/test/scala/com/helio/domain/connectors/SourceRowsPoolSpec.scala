package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-1987 task 2.1 (design D1, D4, D5, standing constraint C1): the rows pool's hold, with an injected capacity and an injected clock. */
class SourceRowsPoolSpec extends AnyWordSpec with Matchers {

  private val Cap = 100L
  private val long = ClaimBudget.perClaim(5.seconds)

  private def pool(fairnessMillis: Long = 0L, clock: () => Long = () => System.nanoTime()) = new WeightedReadPool(Cap, fairnessMillis, clock)
  private def hold(p: WeightedReadPool, budget: ClaimBudget = long) = new RowsHold(p, budget)
  private def granted(f: Future[Boolean]): Boolean = Await.result(f, 3.seconds)

  "A RowsHold" should {
    "never grant more than the capacity under concurrent claims" in {
      val p     = pool()
      val holds = (1 to 8).map(_ => hold(p, ClaimBudget.perClaim(300.millis)))
      val got   = holds.map(_.claim(30)).map(f => Await.result(f, 3.seconds))
      got.count(identity) shouldBe 3
      p.inUse shouldBe 90L
      holds.foreach(_.close())
      p.inUse shouldBe 0L
    }

    "grant a small claim while a large one waits" in {
      val p      = pool()
      val holder = hold(p); granted(holder.claim(80)) shouldBe true
      val big    = hold(p); val bigF = big.claim(50)
      val small  = hold(p); granted(small.claim(10)) shouldBe true
      bigF.isCompleted shouldBe false
      holder.close(); granted(bigF) shouldBe true
      big.close(); small.close(); p.inUse shouldBe 0L
    }

    "answer a timed-out claim false and leak nothing" in {
      val p      = pool()
      val holder = hold(p); granted(holder.claim(90)) shouldBe true
      val w      = hold(p, ClaimBudget.perClaim(100.millis))
      granted(w.claim(50)) shouldBe false
      p.waiting shouldBe 0
      p.inUse shouldBe 90L
      holder.close(); p.inUse shouldBe 0L
    }

    "make grow non-waiting: granted when it fits, refused at once when not" in {
      val p = pool()
      val h = hold(p); granted(h.claim(60)) shouldBe true
      val a = h.open(60)
      a.charge(60) shouldBe true
      val t0 = System.nanoTime()
      a.charge(40) shouldBe true // grows by 40 from the free 40
      a.charge(1) shouldBe false // pool full, refused at once
      ((System.nanoTime() - t0) / 1e6) should be < 500.0
      p.waiting shouldBe 0
    }

    "refuse a grow larger than the capacity as a busy refusal, never an IllegalArgumentException" in {
      val p = pool()
      val h = hold(p); granted(h.claim(10)) shouldBe true
      val a = h.open(10)
      noException should be thrownBy a.charge(Cap * 5)
      a.charge(Cap * 5) shouldBe false
    }

    "reject a second waiting claim on a holding unit" in {
      val p = pool()
      val h = hold(p); granted(h.claim(10)) shouldBe true
      an[IllegalStateException] should be thrownBy h.claim(10)
    }

    "treat close as idempotent, cancel a pending waiter and refuse everything after it" in {
      val p      = pool()
      val holder = hold(p); granted(holder.claim(100)) shouldBe true
      val w      = hold(p); val f = w.claim(50)
      w.close()
      granted(f) shouldBe false
      p.waiting shouldBe 0
      w.close() // idempotent
      granted(w.claim(1)) shouldBe false
      holder.close(); holder.close()
      p.inUse shouldBe 0L
      val a = holder.open(1)
      a.charge(1) shouldBe false
      noException should be thrownBy a.settle() // a no-op after close
      p.inUse shouldBe 0L
    }

    "release a grant that races close" in {
      val p      = pool()
      val holder = hold(p); granted(holder.claim(100)) shouldBe true
      val w      = hold(p); val f = w.claim(50)
      w.close()          // close first ...
      holder.close()     // ... then the capacity frees: the closed waiter must not be granted
      granted(f) shouldBe false
      p.inUse shouldBe 0L
    }

    "release exactly once on success, failure and exception" in {
      val p = pool()
      def unit(body: RowsAccount => Unit): Unit = {
        val h = hold(p); granted(h.claim(40)) shouldBe true
        val a = h.open(40)
        try body(a) catch { case _: RuntimeException => () } finally { a.settle(); h.close(); h.close() }
      }
      unit(_.charge(10))
      unit(a => { a.charge(10); throw new RuntimeException("boom") })
      p.inUse shouldBe 0L
    }

    "settle an account's surplus back to the pool while the unit holds the rest" in {
      val p = pool()
      val h = hold(p); granted(h.claim(60)) shouldBe true
      val a = h.open(60); a.charge(20) shouldBe true
      a.settle()
      p.inUse shouldBe 20L // the claim shrank to the charged estimate
      h.close(); p.inUse shouldBe 0L
    }

    "grant a zero-weight claim at once even with an aged waiter" in {
      val now = new AtomicLong(0L)
      val p   = pool(fairnessMillis = 1000L, clock = () => now.get())
      val holder = hold(p); granted(holder.claim(90)) shouldBe true
      val aged = hold(p); val agedF = aged.claim(50)
      now.addAndGet(2.seconds.toNanos)
      granted(hold(p).claim(0)) shouldBe true
      aged.close(); holder.close(); granted(agedF) shouldBe false
    }
  }

  "The rows pool fairness" should {
    "queue a new small claim behind an aged waiter and keep it ungranted across a release that frees less than the aged waiter needs" in {
      val now    = new AtomicLong(0L)
      val p      = pool(fairnessMillis = 1000L, clock = () => now.get())
      val a      = hold(p); granted(a.claim(60)) shouldBe true
      val b      = hold(p); granted(b.claim(30)) shouldBe true
      val aged   = hold(p); val agedF = aged.claim(50) // does not fit (10 free)
      now.addAndGet(2.seconds.toNanos) // aged
      val small  = hold(p); val smallF = small.claim(5) // would fit the 10 free, but queues behind the aged waiter
      smallF.isCompleted shouldBe false
      b.close() // frees 30: 40 free, still less than the aged waiter's 50
      Thread.sleep(100)
      smallF.isCompleted shouldBe false
      a.close() // frees 60: the aged waiter fits and goes first
      granted(agedF) shouldBe true
      granted(smallF) shouldBe true
      aged.close(); small.close(); p.inUse shouldBe 0L
    }

    "grant a small claim queued behind an aged waiter at once when that waiter TIMES OUT (final-gate CR1)" in {
      val now    = new AtomicLong(0L)
      val p      = pool(fairnessMillis = 1000L, clock = () => now.get())
      val holder = hold(p); granted(holder.claim(60)) shouldBe true
      val aged   = hold(p, ClaimBudget.perClaim(600.millis)); val agedF = aged.claim(80) // does not fit the 40 free
      now.addAndGet(2.seconds.toNanos) // aged
      val small  = hold(p); val smallF = small.claim(10) // fits, queues behind the aged waiter
      smallF.isCompleted shouldBe false
      granted(agedF) shouldBe false // the aged waiter times out and leaves ...
      Await.result(smallF, 400.millis) shouldBe true // ... and the small claim it blocked is granted at once, not at its own bound
      small.close(); holder.close(); p.inUse shouldBe 0L
    }

    "grant a small claim queued behind an aged waiter at once when that waiter is CANCELLED by close (final-gate CR1)" in {
      val now    = new AtomicLong(0L)
      val p      = pool(fairnessMillis = 1000L, clock = () => now.get())
      val holder = hold(p); granted(holder.claim(60)) shouldBe true
      val aged   = hold(p, ClaimBudget.perClaim(30.seconds)); val agedF = aged.claim(80)
      now.addAndGet(2.seconds.toNanos)
      val small  = hold(p, ClaimBudget.perClaim(30.seconds)); val smallF = small.claim(10)
      smallF.isCompleted shouldBe false
      aged.close()
      granted(agedF) shouldBe false
      Await.result(smallF, 400.millis) shouldBe true
      small.close(); holder.close(); p.inUse shouldBe 0L
    }

    "not treat a waiter as aged before the ruled 10 s threshold: a small claim that fits is granted at once past 2 s, queues past 10 s (owner ruling, option 2)" in {
      val now    = new AtomicLong(0L)
      val p      = pool(fairnessMillis = SourceReadLimits.SourceRowsFairnessMillis, clock = () => now.get())
      val holder = hold(p); granted(holder.claim(60)) shouldBe true
      val large  = hold(p); large.claim(80) // does not fit the 40 free
      now.addAndGet(2.seconds.toNanos) // waited 2 s: past the old 1 s candidate, not past 10 s
      granted(hold(p).claim(10)) shouldBe true
      now.addAndGet(9.seconds.toNanos) // 11 s: aged
      val late = hold(p).claim(10)
      late.isCompleted shouldBe false
    }

    "grant the same small claim at once when fairness is off" in {
      val now  = new AtomicLong(0L)
      val p    = pool(fairnessMillis = 0L, clock = () => now.get())
      val a    = hold(p); granted(a.claim(90)) shouldBe true
      val big  = hold(p); big.claim(50)
      now.addAndGet(60.seconds.toNanos)
      granted(hold(p).claim(5)) shouldBe true
    }

    "let a holder's grow that fits bypass the aged waiter" in {
      val now    = new AtomicLong(0L)
      val p      = pool(fairnessMillis = 1000L, clock = () => now.get())
      val holder = hold(p); granted(holder.claim(60)) shouldBe true
      val acct   = holder.open(60)
      val aged   = hold(p); aged.claim(50)
      now.addAndGet(2.seconds.toNanos)
      acct.charge(60) shouldBe true
      acct.charge(30) shouldBe true // 40 free, grow 30 fits: granted although an aged waiter is queued
      p.inUse shouldBe 90L
    }
  }

  "The claim budget" should {
    "give every claim of one request the same absolute deadline" in {
      val now = new AtomicLong(0L)
      val b   = ClaimBudget.requestDeadline(10.seconds, () => now.get())
      b.remaining() shouldBe 10.seconds
      now.addAndGet(4.seconds.toNanos)
      b.remaining() shouldBe 6.seconds
      now.addAndGet(20.seconds.toNanos)
      b.remaining() shouldBe Duration.Zero
    }
    "give a background claim its own wait each time" in {
      val b = ClaimBudget.perClaim(30.seconds)
      b.remaining() shouldBe 30.seconds
      b.remaining() shouldBe 30.seconds
    }
    "carry the ruled limits" in {
      SourceReadLimits.SourceRowsPoolMb shouldBe 352L
      SourceReadLimits.SourceRowsRequestWaitSeconds shouldBe 10
      SourceReadLimits.SourceRowsBackgroundWaitSeconds shouldBe 30
      SourceReadLimits.SourceRowsFairnessMillis shouldBe 10000L // owner ruling 2026-12-06T17:29Z, option 2: the request bound
    }
    "build the shared rows pool at the ruled capacity with fairness on, and HEL-1961's pools with fairness off" in {
      SourceRowsPool.shared.capacity shouldBe SourceReadLimits.SourceRowsPoolBytes
      SourceRowsPool.shared.fairnessMillis shouldBe SourceReadLimits.SourceRowsFairnessMillis
      new DefaultReadPools().body.fairnessMillis shouldBe 0L
      new DefaultReadPools().parse.fairnessMillis shouldBe 0L
    }
  }
}
