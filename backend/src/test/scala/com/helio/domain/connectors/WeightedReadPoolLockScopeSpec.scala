package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration._
import scala.util.Success

/** HEL-2001: no `WeightedReadPool` waiter promise is completed while the pool lock is held. A callback registered with
 *  `ExecutionContext.parasitic` runs on the completing thread (as `RowsHold.claim`'s does), so it records whether that thread holds the pool lock.
 *  Every observation waits on a latch the callback counts down, so a completion on the timer thread cannot be read before its callback ran.
 *  The zero-wait grant probe is red on the pre-fix code; the other lock-scope guards are green before and after and go red only under the named
 *  mutation (the own-refusal guard is a behaviour guard and cannot see lock scope). */
class WeightedReadPoolLockScopeSpec extends AnyWordSpec with Matchers {

  private val Mb = 1024L * 1024L

  /** Records, when `f` completes, whether the completing thread held the pool lock; `await` returns once that has been recorded. */
  private final class Probe(pool: WeightedReadPool, f: Future[Boolean]) {
    private val latch = new CountDownLatch(1)
    private val held  = new AtomicBoolean(false)
    f.onComplete { _ => held.set(pool.lockHeldByCurrentThread); latch.countDown() }(ExecutionContext.parasitic)
    def await(d: FiniteDuration): Boolean = latch.await(d.toMillis, TimeUnit.MILLISECONDS)
    def heldLock: Boolean                 = held.get()
  }

  /** Pool of 10 with fairness on and an injected clock; 6 in use; X (8) queued and aged; W (2) queued behind aged X. Dropping X (timeout or
   *  cancel) re-checks the queue and grants W, from whichever thread dropped it. */
  private def agedBlockerFixture(xWait: FiniteDuration) = {
    val clock = new AtomicLong(0L)
    val pool  = new WeightedReadPool(10 * Mb, fairnessMillis = 1000L, () => clock.get())
    pool.acquire(6 * Mb, Duration.Zero).future.value shouldBe Some(Success(true))
    val x = pool.acquire(8 * Mb, xWait)
    clock.set(2000L * 1000000L) // X has waited 2 s: aged
    val w = pool.acquire(2 * Mb, 30.seconds) // fits (6 + 2 <= 10) but queues behind aged X
    pool.waiting shouldBe 2
    pool.inUse shouldBe 6 * Mb
    (pool, x, w, new Probe(pool, w.future))
  }

  "WeightedReadPool lock scope" should {
    "complete another waiter's grant outside the pool lock when a zero-wait claim's refusal re-scans (probe)" in {
      // The aged blocker X is removed by its timed drop (section 1) before its own re-check; a zero-wait claim Z on another thread scans in that
      // window and grants W under the pool lock. The test models the window with a clock set back so X is no longer aged: a test device, not a
      // production clock.
      val clock = new AtomicLong(0L)
      val pool  = new WeightedReadPool(10 * Mb, fairnessMillis = 1000L, () => clock.get())
      pool.acquire(6 * Mb, Duration.Zero).future.value shouldBe Some(Success(true))
      val x = pool.acquire(8 * Mb, 30.seconds) // 6 + 8 > 10: queues
      pool.waiting shouldBe 1
      clock.set(2000L * 1000000L)              // X has waited 2 s: aged
      val w = pool.acquire(2 * Mb, 30.seconds) // fits (6 + 2 <= 10) but queues behind aged X
      pool.waiting shouldBe 2
      pool.inUse shouldBe 6 * Mb
      val probe = new Probe(pool, w.future)
      clock.set(0L) // X no longer aged
      val z = pool.acquire(5 * Mb, Duration.Zero) // 6 + 5 > 10: refused; its re-scan grants W
      z.future.value shouldBe Some(Success(false))
      w.future.value shouldBe Some(Success(true))
      pool.waiting shouldBe 1 // X only
      pool.inUse shouldBe 8 * Mb
      probe.await(5.seconds) shouldBe true
      probe.heldLock shouldBe false
      x.cancel()
    }

    "complete a direct release's grant outside the pool lock (guard)" in {
      val pool = new WeightedReadPool(10 * Mb)
      pool.acquire(6 * Mb, Duration.Zero).future.value shouldBe Some(Success(true))
      val x     = pool.acquire(8 * Mb, 30.seconds)
      val probe = new Probe(pool, x.future)
      pool.release(6 * Mb)
      Await.result(x.future, 5.seconds) shouldBe true
      probe.await(5.seconds) shouldBe true
      probe.heldLock shouldBe false
      pool.inUse shouldBe 8 * Mb
    }

    "complete a timed refusal outside the pool lock (guard)" in {
      val pool = new WeightedReadPool(10 * Mb)
      pool.acquire(6 * Mb, Duration.Zero).future.value shouldBe Some(Success(true))
      val x     = pool.acquire(8 * Mb, 50.millis)
      val probe = new Probe(pool, x.future)
      Await.result(x.future, 5.seconds) shouldBe false
      probe.await(5.seconds) shouldBe true
      probe.heldLock shouldBe false
      pool.waiting shouldBe 0
    }

    "complete a cancel outside the pool lock (guard)" in {
      val pool = new WeightedReadPool(10 * Mb)
      pool.acquire(6 * Mb, Duration.Zero).future.value shouldBe Some(Success(true))
      val x     = pool.acquire(8 * Mb, 30.seconds)
      val probe = new Probe(pool, x.future)
      x.cancel()
      Await.result(x.future, 5.seconds) shouldBe false
      probe.await(5.seconds) shouldBe true
      probe.heldLock shouldBe false
      pool.waiting shouldBe 0
    }

    "grant the waiter an aged blocker's timed drop unblocks outside the pool lock (fairness on, timer thread)" in {
      val (pool, x, w, probe) = agedBlockerFixture(300.millis)
      val xProbe              = new Probe(pool, x.future)
      Await.result(x.future, 5.seconds) shouldBe false
      Await.result(w.future, 5.seconds) shouldBe true
      probe.await(5.seconds) shouldBe true
      xProbe.await(5.seconds) shouldBe true
      probe.heldLock shouldBe false
      xProbe.heldLock shouldBe false
      pool.waiting shouldBe 0
      pool.inUse shouldBe 8 * Mb
    }

    "grant the waiter an aged blocker's cancel unblocks outside the pool lock (fairness on)" in {
      val (pool, x, w, probe) = agedBlockerFixture(30.seconds)
      val xProbe              = new Probe(pool, x.future)
      x.cancel()
      Await.result(x.future, 5.seconds) shouldBe false
      Await.result(w.future, 5.seconds) shouldBe true
      probe.await(5.seconds) shouldBe true
      xProbe.await(5.seconds) shouldBe true
      probe.heldLock shouldBe false
      xProbe.heldLock shouldBe false
      pool.waiting shouldBe 0
      pool.inUse shouldBe 8 * Mb
    }

    "return an already-refused future for a zero-wait claim that does not fit (behaviour guard, not a lock-scope guard)" in {
      val pool = new WeightedReadPool(10 * Mb)
      pool.acquire(6 * Mb, Duration.Zero).future.value shouldBe Some(Success(true))
      val z = pool.acquire(8 * Mb, Duration.Zero)
      z.future.value shouldBe Some(Success(false))
      pool.waiting shouldBe 0
      pool.inUse shouldBe 6 * Mb
    }

    "grant waiters released by a release in arrival order (behaviour guard)" in {
      val pool = new WeightedReadPool(10 * Mb, fairnessMillis = 1000L)
      pool.acquire(10 * Mb, Duration.Zero).future.value shouldBe Some(Success(true))
      val a = pool.acquire(4 * Mb, 30.seconds)
      val b = pool.acquire(4 * Mb, 30.seconds)
      pool.release(10 * Mb)
      a.future.value shouldBe Some(Success(true))
      b.future.value shouldBe Some(Success(true))
      pool.inUse shouldBe 8 * Mb
    }
  }
}
