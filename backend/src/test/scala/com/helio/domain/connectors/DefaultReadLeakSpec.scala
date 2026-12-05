package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{AuthenticatedUser, EphemeralRestConfig, UserId}
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._

/** HEL-1961 D4b / task 6.1: no outcome of a default-limit read leaks a slot, a body reservation or a parse reservation, and none is released
 *  early. Each case asserts capacity is HELD while the in-flight work runs and that everything is back once it ends. */
class DefaultReadLeakSpec extends AnyWordSpec with Matchers with HelioRouteTest with DefaultReadStub {

  "A default-limit read" should {
    "keep the HEL-1901 page-one probe's capacity while it outlives the fetch, and free it once it ends" in {
      val p = new DefaultReadPools(); val d = driverOf(p, deadline = 1.second)
      reset("/probe")
      val f = read(d, cfg("owner-p", "/probe", pageOf4))
      await(arrival("/probe").future)
      eventually(seen.containsKey("/probe?page=2&size=4") && p.slots.held("owner-p") == 1 && p.body.inUse > 0L) shouldBe true // held while the probe runs
      await(f).isRight shouldBe true // the deadline completes the fetch with page one, the probe still in flight
      block("/probe").success(())
      eventually(p.body.inUse == 0L && p.slots.held("owner-p") == 0 && p.parse.inUse == 0L) shouldBe true
      full(p, "owner-p")
    }

    "end a body-pool wait that crosses the paging deadline through the time-budget error, issuing no request" in {
      val p = new DefaultReadPools(body = new WeightedReadPool(Eight)); val d = driverOf(p, deadline = 1.second)
      await(p.body.acquire(Eight, 1.second).future) shouldBe true
      val before = hits.get
      val err = await(read(d, cfg("owner-b", "/paged", pageOf4)), 8.seconds).left.toOption.get
      err should startWith("Pagination exceeded its 1 s total time budget")
      hits.get shouldBe before
      p.body.waiting shouldBe 0
      p.body.release(Eight)
      full(p, "owner-b")
    }

    "cancel a page-two waiter on the parse pool when the deadline fires, and free the pool once the page ends" in {
      val p = new DefaultReadPools(parse = new WeightedReadPool(20000)); val d = driverOf(p, deadline = 1.second)
      await(p.parse.acquire(10000, 1.second).future) shouldBe true // page one fits the rest; page two (about 12.5 KB) does not
      val f = read(d, cfg("owner-c", "/p2big", pageOf4.map(_ => RestPagination.Page(pageParam = Some("page"), pageSizeParam = Some("size"), pageSize = Some(3)))))
      eventually(p.parse.waiting == 1) shouldBe true
      p.body.inUse should be > 0L // page two's body and slot are held while it waits for the parse pool
      p.slots.held("owner-c") shouldBe 1
      val err = await(f, 8.seconds).left.toOption.get
      err should startWith("Pagination exceeded its 1 s total time budget")
      p.parse.waiting shouldBe 0
      eventually(p.body.inUse == 0L && p.slots.held("owner-c") == 0) shouldBe true
      p.parse.inUse shouldBe 10000L
      p.parse.release(10000)
      full(p, "owner-c")
    }

    "release the slot and the body exactly once on a request failure" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      await(read(d, cfg("dead-x", "/ok"))) shouldBe Left("Request failed")
      full(p, "dead-x")
      await(read(d, cfg("owner-ok", "/ok"))).isRight shouldBe true // and a later read still has every slot
      full(p, "dead-x", "owner-ok")
    }

    "release the slot and the body exactly once on a parse-pool busy timeout" in {
      val p = new DefaultReadPools(parse = new WeightedReadPool(10000), acquireTimeout = 300.millis); val d = driverOf(p)
      await(p.parse.acquire(10000, 1.second).future) shouldBe true
      await(read(d, cfg("owner-e", "/ok"))) shouldBe Left(LargeReadGate.BusyMessage)
      p.body.inUse shouldBe 0L
      p.slots.held("owner-e") shouldBe 0
      p.parse.release(10000)
      full(p, "owner-e")
    }

    "release the slot when the body pool throws" in {
      val throwing = new WeightedReadPool(Eight) {
        override def acquire(weight: Long, maxWait: FiniteDuration): Acquisition = throw new IllegalStateException("boom")
      }
      val p = new DefaultReadPools(body = throwing); val d = driverOf(p)
      an[IllegalStateException] should be thrownBy await(read(d, cfg("owner-t", "/ok")))
      full(p, "owner-t")
      p.slots.principalsTracked shouldBe 0
    }

    "cancel a really queued slot waiter when the deadline closes the read, leaving every slot to its holders" in {
      val p = new DefaultReadPools(); val d = driverOf(p, deadline = 1.second)
      (1 to 4).foreach(_ => await(p.slots.acquire("owner-q", 1.second).future) shouldBe true)
      val before = hits.get
      val f = read(d, cfg("owner-q", "/paged", pageOf4))
      eventually(p.slots.queued("owner-q") == 1) shouldBe true
      val err = await(f, 8.seconds).left.toOption.get
      err should startWith("Pagination exceeded its 1 s total time budget")
      p.slots.queued("owner-q") shouldBe 0
      p.slots.held("owner-q") shouldBe 4
      hits.get shouldBe before
      (1 to 4).foreach(_ => p.slots.release("owner-q"))
      p.slots.held("owner-q") shouldBe 0
      p.slots.principalsTracked shouldBe 0
      full(p, "owner-q")
    }

    "key the slots on the connector's owner through the Owned context, not on the caller" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      reset("/slow")
      val f = read(d, cfg("owner-o", "/slow"), ConnectorResolveContext.Owned(AuthenticatedUser(UserId("caller-o"))))
      eventually(p.slots.held("owner-o") == 1) shouldBe true
      p.slots.held("caller-o") shouldBe 0
      block("/slow").success(())
      await(f).isRight shouldBe true
      full(p, "owner-o", "caller-o")
    }

    "key the slots on the caller for a bare-URL infer" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      reset("/slow")
      val f = d.inferSchemaEphemeral(EphemeralRestConfig(url = s"http://localhost:$port/slow"), Some(UserId("caller-e")))
      eventually(p.slots.held("caller-e") == 1) shouldBe true
      p.slots.held(ReadReservations.Anonymous) shouldBe 0
      block("/slow").success(())
      await(f).isRight shouldBe true
      full(p, "caller-e")
    }

    "never let a principal hold more than 4 slots through the real driver, whatever the interleaving" in {
      val p = new DefaultReadPools(acquireTimeout = 10.seconds); val d = driverOf(p)
      val all = (1 to 24).map(_ => read(d, cfg("owner-m", "/ok")))
      val peak = (1 to 40).map { _ => Thread.sleep(2); p.slots.held("owner-m") }.max
      all.foreach(f => await(f).isRight shouldBe true)
      peak should be <= SourceReadLimits.PerPrincipalSlots
      full(p, "owner-m")
    }
  }
}
