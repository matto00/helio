package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicLong, AtomicReferenceArray}
import java.util.concurrent.{Callable, CyclicBarrier, ExecutorService, Executors, Future => JFuture, TimeUnit}
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-1987 task 2.2 (skeptic round 1 CR1), made deterministic by HEL-2004: readers whose combined growth passes the capacity, each fitting alone.
 *  The round-1 design (grow by waiting) is reproduced as a test double and parks every reader; the shipped design (grow never waits) refuses at once.
 *
 *  No outcome depends on timing. Every reader grows a fixed prefix (it fits alone and together), all readers meet at a barrier, and NOTHING is
 *  released until every reader has returned, so the most the pool can hold is fixed by the prefixes:
 *   - 4 readers: 4 x 20 = 80 held, 20 free, each still needs 40: `Cap - (n-1) x prefix = 40 < Need = 60`, so no reader can finish.
 *   - 2 readers: 2 x 20 = 40 held, but nothing is released, so the two can hold at most `Cap = 100 < 2 x Need = 120`: at least one is refused.
 *  Time appears only as a ceiling on waiting for a state (so a defect fails instead of hanging), never as the thing asserted. */
class SourceRowsDeadlockSpec extends AnyWordSpec with Matchers {

  private val Cap         = 100L
  private val Step        = 10L
  private val Need        = 60L
  private val PrefixSteps = 2
  private val Ceiling     = 10.seconds
  private val LongBound   = 60.seconds // the round-1 grow's own bounds: far above Ceiling, so only a cancel ends its wait

  /** A pool that counts the `acquire` calls made once `claimOver` is set: the shipped growth path must make none. */
  private final class CountingPool extends WeightedReadPool(Cap) {
    val claimOver        = new AtomicBoolean(false)
    val postClaimAcquire = new AtomicInteger(0)
    override def acquire(weight: Long, maxWait: FiniteDuration): Acquisition = {
      if (claimOver.get()) postClaimAcquire.incrementAndGet()
      super.acquire(weight, maxWait)
    }
  }

  /** `n` readers on their own threads: grow the prefix through `grow` (true = granted), meet at the barrier, then grow toward `Need`. A reader
   *  returns whether it reached `Need`; it releases nothing. `atBarrier` is `pool.inUse` read while every reader is held at the barrier. */
  private final class Rig(n: Int, pool: WeightedReadPool, grow: Int => Long => Boolean) {
    val atBarrier = new AtomicLong(-1L)
    private val barrier = new CyclicBarrier(n, new Runnable { def run(): Unit = atBarrier.set(pool.inUse) })
    val ex: ExecutorService = Executors.newFixedThreadPool(n)
    val futs: Seq[JFuture[Boolean]] = (0 until n).map { i =>
      ex.submit(new Callable[Boolean] {
        def call(): Boolean = {
          var got = 0L
          for (_ <- 0 until PrefixSteps) {
            if (!grow(i)(Step)) throw new IllegalStateException(s"reader $i was refused inside its prefix")
            got += Step
          }
          barrier.await(Ceiling.toSeconds, TimeUnit.SECONDS)
          var ok = true
          while (ok && got < Need) { ok = grow(i)(Step); if (ok) got += Step }
          ok
        }
      })
    }
    def results(): Seq[Boolean] = futs.map(_.get(Ceiling.toSeconds, TimeUnit.SECONDS))
  }

  "Readers whose combined growth passes the capacity" should {
    "park every reader on a waiting grow once their prefixes fill the pool (the round-1 stall), and end only when cancelled" in {
      val n       = 4
      val pool    = new WeightedReadPool(Cap)
      val held    = Array.fill(n)(0L) // each slot is written by its own reader and read by the test thread only after `Future.get`
      val handles = new AtomicReferenceArray[Acquisition](n)
      def waitingGrow(i: Int)(by: Long): Boolean = {
        val a = pool.acquire(by, LongBound)
        handles.set(i, a) // published before the wait, so the test thread can see exactly which handles are pending
        val ok = Await.result(a.future, LongBound)
        if (ok) held(i) += by
        ok
      }
      val rig = new Rig(n, pool, waitingGrow)
      try {
        // The stall as a published fact: every reader holds a pending acquisition (a null slot is not pending), the pool queues exactly those n,
        // and no reader has returned. Nothing is released and fairness is off, so a queued acquisition can never be granted: the state is final.
        def stalled: Boolean =
          (0 until n).forall { i => val a = handles.get(i); a != null && !a.future.isCompleted } && pool.waiting == n && rig.futs.forall(!_.isDone)
        val deadline = System.nanoTime() + Ceiling.toNanos
        while (!stalled && System.nanoTime() < deadline) Thread.sleep(5)
        withClue(s"waiting=${pool.waiting} inUse=${pool.inUse} done=${rig.futs.map(_.isDone)}: ") { stalled shouldBe true }
        pool.inUse shouldBe Cap // the four prefixes (80) plus the two further steps that fitted the 20 left: full, and every reader queued behind it
        (0 until n).foreach(i => handles.get(i).cancel())
        val results = rig.results()
        results shouldBe Seq.fill(n)(false) // every reader was ended by the cancel, none finished
        rig.atBarrier.get() shouldBe n * PrefixSteps * Step
        held.foreach(h => pool.release(h)) // the deferred release, after every reader returned
        pool.inUse shouldBe 0L
        pool.waiting shouldBe 0
      } finally {
        (0 until n).foreach { i => val a = handles.get(i); if (a != null) a.cancel() }
        rig.ex.shutdownNow()
      }
    }

    for (n <- Seq(2, 4)) {
      s"refuse at once, never wait and hold nothing afterwards with $n readers on the shipped design" in {
        val pool  = new CountingPool
        val holds = (0 until n).map(_ => new RowsHold(pool, ClaimBudget.perClaim(5.seconds)))
        holds.foreach(h => Await.result(h.claim(Step), 3.seconds) shouldBe true)
        val accts = holds.map(_.open(Step))
        pool.claimOver.set(true) // from here on the pool must not be asked to wait for anything
        val rig = new Rig(n, pool, i => by => accts(i).charge(by))
        try {
          val results = rig.results() // every reader terminated (a stall fails here at the ceiling): it finished or was refused
          results.size shouldBe n
          results.count(!_) should be >= 1 // the combined bound in the class comment forces at least one refusal
          rig.atBarrier.get() shouldBe n * PrefixSteps * Step
          pool.postClaimAcquire.get() shouldBe 0 // growth never queued
          accts.foreach(_.settle())
          holds.foreach(_.close()) // the deferred release
          pool.inUse shouldBe 0L
          pool.waiting shouldBe 0
        } finally {
          holds.foreach(_.close())
          rig.ex.shutdownNow()
        }
      }
    }
  }
}
