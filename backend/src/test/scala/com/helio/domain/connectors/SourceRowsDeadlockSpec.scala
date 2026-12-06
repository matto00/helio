package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.{Callable, CountDownLatch, Executors, TimeUnit}
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-1987 task 2.2 (skeptic round 1 CR1): readers whose combined growth passes the capacity, each fitting alone. The round-1 design (grow by
 *  waiting) is reproduced as a test double and stalls until its wait bound; the shipped design (grow never waits) finishes or fails at once. */
class SourceRowsDeadlockSpec extends AnyWordSpec with Matchers {

  private val Cap  = 100L
  private val Step = 10L

  /** A reader that needs `need` bytes in `Step` increments, growing through `grow` (true = granted). */
  private def readers(n: Int, need: Long, grow: Int => Long => Boolean, release: Int => Unit): (Seq[Boolean], Long) = {
    val ex      = Executors.newFixedThreadPool(n)
    val started = new CountDownLatch(n)
    val t0      = System.nanoTime()
    val futs = (0 until n).map { i =>
      ex.submit(new Callable[Boolean] {
        def call(): Boolean = {
          started.countDown(); started.await()
          var got = 0L; var ok = true
          while (ok && got < need) { ok = grow(i)(Step); if (ok) got += Step }
          release(i)
          ok
        }
      })
    }
    val results = futs.map(_.get(30, TimeUnit.SECONDS))
    ex.shutdown()
    (results, (System.nanoTime() - t0) / 1000000L)
  }

  "Readers whose combined growth passes the capacity" should {
    "stall on the round-1 design (a waiting grow), finishing only after the wait bound: the red the new design removes" in {
      val pool = new WeightedReadPool(Cap)
      val held = Array.fill(4)(0L)
      def waitingGrow(i: Int)(by: Long): Boolean = {
        val a = pool.acquire(by, 800.millis)
        val ok = Await.result(a.future, 5.seconds)
        if (ok) held(i) += by
        ok
      }
      val (results, ms) = readers(4, 60L, waitingGrow, i => pool.release(held(i)))
      withClue(s"results=$results ms=$ms: ") {
        results.count(!_) should be >= 1
        ms should be >= 600L // every loser waited out the (800 ms) bound while holding its earlier growth
      }
    }

    for (n <- Seq(2, 4)) {
      s"complete or fail at once with $n readers on the shipped design" in {
        val pool  = new WeightedReadPool(Cap)
        val holds = (0 until n).map(_ => new RowsHold(pool, ClaimBudget.perClaim(5.seconds)))
        holds.foreach(h => Await.result(h.claim(Step), 3.seconds) shouldBe true)
        val accts = holds.map(_.open(Step))
        val (results, ms) = readers(n, 60L, i => by => accts(i).charge(by), i => { accts(i).settle(); holds(i).close() })
        ms should be < 500L // nothing waited
        results.size shouldBe n // every reader terminated: it finished or was refused, none stalled
        pool.inUse shouldBe 0L
        pool.waiting shouldBe 0
      }
    }
  }
}
