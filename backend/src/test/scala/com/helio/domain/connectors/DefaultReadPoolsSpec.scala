package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}

/** HEL-1961 D4/D4a/D4b: the weighted pools, the per-principal slot gate and the per-read holder of default-limit REST reads. */
class DefaultReadPoolsSpec extends AnyWordSpec with Matchers with ScalaFutures {

  private implicit val ec: ExecutionContext                = ExecutionContext.global
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(5, Seconds), Span(20, Millis))
  private val Long2 = Some(2.seconds)
  private def wait2: () => Option[FiniteDuration] = () => Long2

  "WeightedReadPool" should {
    "never grant more than its capacity under concurrent acquires and releases" in {
      val pool    = new WeightedReadPool(100)
      val peak    = new AtomicLong(0)
      val current = new AtomicLong(0)
      val work = (1 to 200).map { i =>
        Future {
          val acq = pool.acquire(10 + i % 5 * 10, 5.seconds)
          if (acq.future.futureValue) {
            val w = 10 + i % 5 * 10
            val now = current.addAndGet(w)
            peak.updateAndGet(p => math.max(p, now))
            Thread.sleep(1)
            current.addAndGet(-w)
            pool.release(w)
          }
        }
      }
      Future.sequence(work).futureValue
      peak.get should be <= 100L
      pool.inUse shouldBe 0L
    }

    "grant a small reservation while a larger one waits" in {
      val pool = new WeightedReadPool(100)
      pool.acquire(60, 1.second).future.futureValue shouldBe true
      val large = pool.acquire(60, 5.seconds)
      large.future.isCompleted shouldBe false
      pool.acquire(30, 1.second).future.futureValue shouldBe true
      pool.release(60)
      large.future.futureValue shouldBe true
    }

    "fail a timed-out waiter and leak no capacity" in {
      val pool = new WeightedReadPool(100)
      pool.acquire(100, 1.second).future.futureValue shouldBe true
      pool.acquire(10, 100.millis).future.futureValue shouldBe false
      pool.release(100)
      pool.inUse shouldBe 0L
      pool.acquire(100, 1.second).future.futureValue shouldBe true
    }

    "cancel a pending waiter" in {
      val pool = new WeightedReadPool(100)
      pool.acquire(100, 1.second).future.futureValue shouldBe true
      val w = pool.acquire(10, 5.seconds)
      w.cancel()
      w.future.futureValue shouldBe false
      pool.release(100)
      pool.inUse shouldBe 0L
    }
  }

  "PrincipalSlots" should {
    "never let a principal hold more than its slots under concurrent acquires, including an entry removed at zero and recreated" in {
      val slots   = new PrincipalSlots(4)
      val current = new AtomicLong(0)
      val peak    = new AtomicLong(0)
      val work = (1 to 200).map { _ =>
        Future {
          if (slots.acquire("a", 5.seconds).future.futureValue) {
            val now = current.incrementAndGet()
            peak.updateAndGet(p => math.max(p, now))
            Thread.sleep(1)
            current.decrementAndGet()
            slots.release("a")
          }
        }
      }
      Future.sequence(work).futureValue
      peak.get should be <= 4L
      slots.held("a") shouldBe 0
      slots.principalsTracked shouldBe 0
    }

    "leave the count unchanged for a timed-out waiter and free all four slots after the 5-read sequence" in {
      val slots = new PrincipalSlots(4)
      (1 to 4).foreach(_ => slots.acquire("a", 1.second).future.futureValue shouldBe true)
      slots.acquire("a", 100.millis).future.futureValue shouldBe false
      slots.held("a") shouldBe 4
      (1 to 4).foreach(_ => slots.release("a"))
      slots.held("a") shouldBe 0
      slots.principalsTracked shouldBe 0
    }

    "isolate principals: one at its cap does not block another" in {
      val slots = new PrincipalSlots(1)
      slots.acquire("a", 1.second).future.futureValue shouldBe true
      slots.acquire("b", 1.second).future.futureValue shouldBe true
    }
  }

  "ReadReservations" should {
    "take a slot and a body reservation before the request and release both on releaseAll, exactly once" in {
      val pools = new DefaultReadPools()
      val reads = ReadReservations(pools)
      reads.principal = "owner"
      val hold = reads.begin(8L * 1024 * 1024, wait2).futureValue.toOption.get
      pools.body.inUse shouldBe 8L * 1024 * 1024
      pools.slots.held("owner") shouldBe 1
      hold.releaseAll(); hold.releaseAll()
      pools.body.inUse shouldBe 0L
      pools.slots.held("owner") shouldBe 0
    }

    "shrink the body reservation to the Content-Length and never grow it" in {
      val pools = new DefaultReadPools()
      val reads = ReadReservations(pools)
      val hold  = reads.begin(8L * 1024 * 1024, wait2).futureValue.toOption.get
      hold.shrinkBody(Some(1000L)); hold.shrinkBody(Some(5000L))
      pools.body.inUse shouldBe 1000L
      hold.shrinkBody(None)
      pools.body.inUse shouldBe 1000L
      hold.releaseAll()
    }

    "release the body and the slot when the parse reservation is granted, hand it to the read, and release it before the next page" in {
      val pools = new DefaultReadPools()
      val reads = ReadReservations(pools)
      reads.principal = "owner"
      val hold = reads.begin(1000L, wait2).futureValue.toOption.get
      hold.toParse(5000L, wait2).futureValue shouldBe true
      pools.body.inUse shouldBe 0L
      pools.slots.held("owner") shouldBe 0
      pools.parse.inUse shouldBe 5000L
      hold.parsed(); hold.releaseAll()
      pools.parse.inUse shouldBe 5000L // handed to the read for extraction
      reads.begin(1000L, wait2).futureValue.toOption.get.releaseAll()
      pools.parse.inUse shouldBe 0L // released when the next request was about to be issued
    }

    "refuse a request after finish, issue nothing and hold nothing; finish is idempotent" in {
      val pools = new DefaultReadPools()
      val reads = ReadReservations(pools)
      reads.finish(); reads.finish()
      reads.begin(1000L, wait2).futureValue shouldBe Left(ReadReservations.ClosedMessage)
      pools.body.inUse shouldBe 0L
      pools.slots.principalsTracked shouldBe 0
    }

    "cancel a waiter pending at finish" in {
      val pools = new DefaultReadPools(body = new WeightedReadPool(1000))
      val held  = pools.body.acquire(1000, 1.second); held.future.futureValue shouldBe true
      val reads = ReadReservations(pools)
      val pending = reads.begin(500L, () => Some(10.seconds))
      Thread.sleep(100)
      pending.isCompleted shouldBe false
      reads.finish()
      pending.futureValue shouldBe Left(ReadReservations.ClosedMessage)
      pools.slots.held(ReadReservations.Anonymous) shouldBe 0
      pools.body.release(1000)
      pools.body.inUse shouldBe 0L
    }

    "NOT release a reservation held by in-flight work at finish; the page releases it when it ends" in {
      val pools = new DefaultReadPools()
      val reads = ReadReservations(pools)
      reads.principal = "owner"
      val hold = reads.begin(1000L, wait2).futureValue.toOption.get
      reads.finish()
      pools.body.inUse shouldBe 1000L
      pools.slots.held("owner") shouldBe 1
      hold.releaseAll()
      pools.body.inUse shouldBe 0L
      pools.slots.principalsTracked shouldBe 0
    }

    "release a parse reservation at once when the read already finished while the page was parsing" in {
      val pools = new DefaultReadPools()
      val reads = ReadReservations(pools)
      val hold  = reads.begin(1000L, wait2).futureValue.toOption.get
      hold.toParse(5000L, wait2).futureValue shouldBe true
      reads.finish()
      pools.parse.inUse shouldBe 5000L // still parsing: not released by finish
      hold.parsed()
      pools.parse.inUse shouldBe 0L
    }

    "end with the per-owner busy message when the principal is at its cap" in {
      val pools = new DefaultReadPools(slots = new PrincipalSlots(1), acquireTimeout = 200.millis)
      val a = ReadReservations(pools); a.principal = "owner"
      val b = ReadReservations(pools); b.principal = "owner"
      val holdA = a.begin(1000L, wait2).futureValue.toOption.get
      b.begin(1000L, wait2).futureValue shouldBe Left(SourceReadLimits.PerPrincipalBusyMessage)
      pools.body.inUse shouldBe 1000L // the refused read took no pool capacity
      holdA.releaseAll()
    }

    "end with the busy message when the body pool stays full, and give the slot back" in {
      val pools = new DefaultReadPools(body = new WeightedReadPool(1000), acquireTimeout = 200.millis)
      pools.body.acquire(1000, 1.second).future.futureValue shouldBe true
      val reads = ReadReservations(pools); reads.principal = "owner"
      reads.begin(500L, wait2).futureValue shouldBe Left(LargeReadGate.BusyMessage)
      pools.slots.held("owner") shouldBe 0
    }
  }

  "ReadReservations.waitBound" should {
    "cap a wait at the pool timeout, add a few ms to the paging time left, and allow none once the time is gone" in {
      ReadReservations.waitBound(() => Some(100.seconds), 30.seconds) shouldBe 30.seconds
      ReadReservations.waitBound(() => Some(1000.millis), 30.seconds) shouldBe 1005.millis
      ReadReservations.waitBound(() => Some(Duration.Zero), 30.seconds) shouldBe Duration.Zero
      ReadReservations.waitBound(() => None, 30.seconds) shouldBe Duration.Zero
    }
  }

  "SourceReadLimits" should {
    "recognise every limit message with and without a Page n prefix and name the source" in {
      val messages = Seq(
        SourceReadLimits.TooManyValuesMessage,
        SourceReadLimits.tooDenseMessage(123456L, 8L * 1024 * 1024),
        SourceReadLimits.PerPrincipalBusyMessage,
        LargeReadGate.BusyMessage,
        "Pagination exceeded its 120 s total time budget after 3 completed pages"
      )
      messages.foreach { m =>
        SourceReadLimits.isLimitError(m) shouldBe true
        SourceReadLimits.isLimitError(s"Page 2: $m") shouldBe true
        SourceReadLimits.forSource("x", m) shouldBe s"""Source "x": $m"""
        SourceReadLimits.forSource("x", s"Page 2: $m") shouldBe s"""Source "x": Page 2: $m"""
      }
      SourceReadLimits.isLimitError("HTTP 500") shouldBe false
      SourceReadLimits.forSource("x", "Page 2: HTTP 500") shouldBe "Page 2: HTTP 500"
    }

    "estimate the densest 8 MiB body under the 384 MB budget and a denser one over it" in {
      val eight = 8L * 1024 * 1024
      SourceReadLimits.estimateParseBytes(eight / 2, 0, eight, 0) should be < SourceReadLimits.DefaultReadBudgetBytes
      SourceReadLimits.estimateParseBytes(eight, 0, eight, 0) should be > SourceReadLimits.DefaultReadBudgetBytes
    }
  }
}
