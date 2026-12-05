package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Promise}

/** HEL-1961: the REAL driver reading default-limit (8 MiB) bodies from a local stub server, with injected pools it can observe. */
class DefaultReadDriverSpec extends AnyWordSpec with Matchers with HelioRouteTest with DefaultReadStub {

  "A default-limit REST read" should {
    "reserve the body at the limit BEFORE the request reaches the server, and hold nothing once the rows exist" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      await(read(d, cfg("owner-a", "/ok"))).toOption.get.rows should have size 3
      seen.get("/ok?").split('/')(0).toLong shouldBe Eight
      full(p, "owner-a")
    }

    "release everything on a non-2xx response" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      await(read(d, cfg("owner-a", "/missing"))) shouldBe a[Left[_, _]]
      full(p, "owner-a")
    }

    "refuse a page over the budget before decoding, naming nothing but the counts, and release everything" in {
      val p = new DefaultReadPools(budgetBytes = 100000L); val d = driverOf(p)
      val err = await(read(d, cfg("owner-a", "/dense"))).left.toOption.get
      err should startWith("The response is too dense to read safely (about 6001 JSON values in 1 MiB)")
      SourceReadLimits.isLimitError(err) shouldBe true
      full(p, "owner-a")
    }

    "key the slots on the connector owner" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      reset("/slow")
      val f = read(d, cfg("owner-b", "/slow"))
      eventually(p.slots.held("owner-b") == 1) shouldBe true
      p.slots.held("owner-a") shouldBe 0
      block("/slow").success(())
      await(f).isRight shouldBe true
      full(p, "owner-b")
    }

    "weight the body reservation by the effective limit of a source below 8 MiB" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      val oneMiB = 1024L * 1024L
      reset("/slow")
      val f = read(d, cfg("owner-w", "/slow", maxBytes = Some(oneMiB)))
      eventually(p.body.inUse == oneMiB) shouldBe true
      p.body.inUse shouldBe oneMiB
      block("/slow").success(())
      await(f).isRight shouldBe true
      full(p, "owner-w")
    }

    "keep the body reservation at the limit for a chunked response until the body ends" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      reset("/chunked")
      val f = read(d, cfg("owner-a", "/chunked"))
      await(arrival("/chunked").future)
      Thread.sleep(300)
      p.body.inUse shouldBe Eight
      block("/chunked").success(())
      await(f).isRight shouldBe true
      full(p, "owner-a")
    }

    "hold one page's reservations at a time: parse released before the next request is issued" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      val out = await(read(d, cfg("owner-a", "/paged", plainPaging))).toOption.get
      out.rows.size shouldBe 4
      seen.get("/paged?page=2").split('/')(1) shouldBe "0"
      seen.get("/paged?page=3").split('/')(1) shouldBe "0"
      seen.get("/paged?page=3").split('/')(0).toLong shouldBe Eight
      full(p, "owner-a")
    }

    "wait on a full body pool for longer than a second and then read, never failing with Request failed" in {
      val p = new DefaultReadPools(body = new WeightedReadPool(Eight), acquireTimeout = 10.seconds); val d = driverOf(p)
      await(p.body.acquire(Eight, 1.second).future) shouldBe true
      val before = hits.get
      val f = read(d, cfg("owner-a", "/ok"))
      Thread.sleep(1500)
      f.isCompleted shouldBe false
      hits.get shouldBe before // no request was issued while waiting
      p.body.release(Eight)
      await(f).toOption.get.rows should have size 3
      full(p, "owner-a")
    }

    "end with the busy message when the body pool stays full" in {
      val p = new DefaultReadPools(body = new WeightedReadPool(Eight), acquireTimeout = 1500.millis); val d = driverOf(p)
      await(p.body.acquire(Eight, 1.second).future) shouldBe true
      await(read(d, cfg("owner-a", "/ok"))) shouldBe Left(LargeReadGate.BusyMessage)
      p.body.release(Eight)
      p.slots.held("owner-a") shouldBe 0
    }

    "cap one owner at the production 4 slots: a 5th waits, taking no pool capacity, while another owner's read proceeds, then fails with the per-owner message" in {
      val p = new DefaultReadPools(acquireTimeout = 1500.millis); val d = driverOf(p)
      reset("/slow")
      val held = (1 to 4).map(_ => read(d, cfg("owner-c", "/slow")))
      eventually(p.slots.held("owner-c") == 4) shouldBe true
      p.body.inUse shouldBe 4 * Eight
      val t0     = System.nanoTime()
      val fifth  = read(d, cfg("owner-c", "/ok"))
      val doneAt = new AtomicInteger(0)
      val other  = read(d, cfg("owner-d", "/ok")).map { r => doneAt.set(((System.nanoTime() - t0) / 1000000L).toInt); r }(ExecutionContext.global)
      await(other).isRight shouldBe true
      fifth.isCompleted shouldBe false // the 5th is still waiting when the other owner's read has completed
      doneAt.get should be < 1000
      p.body.inUse shouldBe 4 * Eight // the waiting 5th took none
      await(fifth) shouldBe Left(SourceReadLimits.PerPrincipalBusyMessage)
      block("/slow").success(())
      held.foreach(f => await(f).isRight shouldBe true)
      full(p, "owner-c", "owner-d")
    }

    "let eight concurrent reads of one owner against fast upstreams all succeed, the slots cycling" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      val all = (1 to 8).map(_ => read(d, cfg("owner-e", "/ok")))
      all.foreach(f => await(f).isRight shouldBe true)
      full(p, "owner-e")
    }

    "end a paged read whose slot wait reaches the paging deadline with the time-budget error, issuing no further request" in {
      val p = new DefaultReadPools(slots = new PrincipalSlots(1) {
        private val calls = new AtomicInteger(0)
        override def acquire(principal: String, maxWait: FiniteDuration): Acquisition =
          if (calls.incrementAndGet() == 2) {
            val never = Promise[Boolean]()
            WeightedReadPool.timer.schedule(new Runnable { def run(): Unit = { never.trySuccess(false); () } }, maxWait.toMillis, TimeUnit.MILLISECONDS)
            new Acquisition(never.future, () => { never.trySuccess(false); () })
          } else super.acquire(principal, maxWait)
      })
      val d = driverOf(p, deadline = 1.second)
      val before = hits.get
      val err = await(read(d, cfg("owner-f", "/paged", plainPaging))).left.toOption.get
      err should startWith("Pagination exceeded its 1 s total time budget after 1 completed pages")
      SourceReadLimits.isLimitError(err) shouldBe true
      err should not include "busy"
      hits.get shouldBe before + 1
      full(p, "owner-f")
    }

    "keep a mid-read body's capacity held after the paging deadline completes the fetch, and free it when the body ends" in {
      // The body-read timeout is min(paging time left, 30 s), so with a real clock page two's toStrict times out when the deadline fires and the
      // two race. This clock reads 0 once (deadlineAt = 1000) and 29 s behind afterwards: the deadline TIMER still fires at 1 s, while page two's
      // body read has 30 s left, so the deadline always fires first and the body is deterministically still mid-read.
      val reads = new AtomicInteger(0)
      val behind = () => if (reads.getAndIncrement() == 0) 0L else -29000L
      val p = new DefaultReadPools(); val d = driverOf(p, deadline = 1.second, clock = Some(behind))
      reset("/pagedblock")
      val err = await(read(d, cfg("owner-g", "/pagedblock", plainPaging))).left.toOption.get
      err should startWith("Pagination exceeded its 1 s total time budget")
      p.body.inUse should be > 0L // the body of page 2 is still buffering: its reservation is not released at close
      p.slots.held("owner-g") shouldBe 1
      block("/pagedblock").success(())
      eventually(p.body.inUse == 0L && p.slots.held("owner-g") == 0 && p.parse.inUse == 0L) shouldBe true
    }

    "never take the large-read permit, and an opt-in read never reserves from either pool or the slots" in {
      val gate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)
      val held = Promise[Either[String, Unit]]()
      gate.withPermit(10L * 1024 * 1024, Eight)(held.future)(ExecutionContext.global)
      val p = new DefaultReadPools(); val d = driverOf(p, gate)
      await(read(d, cfg("owner-h", "/ok"))).isRight shouldBe true // a default read proceeds while the permit is held
      reset("/slow")
      held.success(Right(()))
      val optIn = read(d, cfg("owner-h", "/slow", maxBytes = Some(10L * 1024 * 1024)))
      await(arrival("/slow").future)
      Thread.sleep(200)
      p.body.inUse shouldBe 0L; p.parse.inUse shouldBe 0L; p.slots.held("owner-h") shouldBe 0
      block("/slow").success(())
      await(optIn).isRight shouldBe true
    }
  }
}
