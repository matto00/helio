package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.concurrent.atomic.AtomicInteger
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._

/** HEL-1987 task 2.4: the REAL REST driver reading through the rows pool (design D2, D12.2, standing constraint C1), against the local stub server
 *  of HEL-1961 with injected pools. A spy on the unit's `grow` observes what else the read holds at the moment its rows are charged. */
class SourceRowsRestSpec extends AnyWordSpec with Matchers with HelioRouteTest with DefaultReadStub {

  private val KiB = 1024L

  /** A unit whose `grow` reports the default pools' in-use figures when it runs. */
  private final class Spy(pool: WeightedReadPool, p: DefaultReadPools, log: ArrayBuffer[(Long, Long)]) extends RowsHold(pool, ClaimBudget.perClaim(500.millis)) {
    override private[connectors] def grow(need: Long, fromFree: Long): Boolean = {
      log.synchronized(log += ((p.parse.inUse, p.body.inUse)))
      super.grow(need, fromFree)
    }
  }

  private def rowsOf(path: String, page: Int): Vector[JsValue] =
    wideRows(page).parseJson.asInstanceOf[JsArray].elements

  "A REST read through the rows pool" should {
    "take its claim before the first slot or body acquisition: a full pool fails busy with no request sent and nothing held" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      val rowsPool = new WeightedReadPool(100 * KiB)
      val filler   = new RowsHold(rowsPool, ClaimBudget.perClaim(5.seconds)); await(filler.claim(100 * KiB)) shouldBe true
      val before   = hits.get
      val r = await(d.fetchInUnit(cfg("owner-a", "/ok"), 1000, ConnectorResolveContext.Internal, new RowsHold(rowsPool, ClaimBudget.perClaim(300.millis))))
      r shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      hits.get shouldBe before
      full(p, "owner-a")
      filler.close(); rowsPool.inUse shouldBe 0L
    }

    "charge a single page's kept rows BEFORE its parse reservation is released, and never wait while holding body or parse" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      val rowsPool = new WeightedReadPool(200 * KiB)
      val seenInUse = ArrayBuffer.empty[(Long, Long)]
      val h = new Spy(rowsPool, p, seenInUse)
      val r = await(d.fetchInUnit(cfg("owner-a", "/wide"), 4, ConnectorResolveContext.Internal, h)) // claim 4 x 8 KiB = 32 KiB, the two wide rows need about 80 KiB
      r.toOption.get.rows should have size 2
      seenInUse should have size 1
      seenInUse.head._1 should be > 0L // the parse reservation was still held when the rows were charged
      rowsPool.inUse shouldBe RestRowEstimate.bytes(rowsOf("/wide", 1))
      h.close(); rowsPool.inUse shouldBe 0L
      full(p, "owner-a")
    }

    "charge every page of a paged read before that page's parse reservation is released, and a truncated final page only its kept rows" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      val rowsPool = new WeightedReadPool(400 * KiB)
      val seenInUse = ArrayBuffer.empty[(Long, Long)]
      val h = new Spy(rowsPool, p, seenInUse)
      val r = await(d.fetchInUnit(cfg("owner-a", "/wide", pagination = plainPaging), 3, ConnectorResolveContext.Internal, h))
      val out = r.toOption.get
      out.rows should have size 3
      out.truncated shouldBe true
      seenInUse.foreach { case (parse, _) => parse should be > 0L }
      // pages 1 (2 rows) and 2 (1 of 2 rows kept)
      val kept = rowsOf("/wide", 1) ++ rowsOf("/wide", 2).take(1)
      rowsPool.inUse shouldBe (RestRowEstimate.bytes(rowsOf("/wide", 1)) + RestRowEstimate.bytes(rowsOf("/wide", 2).take(1)))
      kept should have size 3
      h.close(); rowsPool.inUse shouldBe 0L
      full(p, "owner-a")
    }

    "fail busy at once, holding nothing, when a page's rows do not fit the pool" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      val rowsPool = new WeightedReadPool(48 * KiB) // the claim (32 KiB) fits, the first page's growth (about 48 KiB more) does not
      val h = new RowsHold(rowsPool, ClaimBudget.perClaim(300.millis))
      val t0 = System.nanoTime()
      val r = await(d.fetchInUnit(cfg("owner-a", "/wide"), 4, ConnectorResolveContext.Internal, h))
      r shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      ((System.nanoTime() - t0) / 1e6) should be < 5000.0
      full(p, "owner-a")
      h.close(); rowsPool.inUse shouldBe 0L; rowsPool.waiting shouldBe 0
    }

    "charge nothing for the HEL-1901 probe page" in {
      val p = new DefaultReadPools(); val d = driverOf(p)
      reset("/probe")
      val rowsPool = new WeightedReadPool(100 * KiB)
      val h = new RowsHold(rowsPool, ClaimBudget.perClaim(500.millis))
      val f = d.fetchInUnit(cfg("owner-a", "/probe", pagination = pageOf4), 1000, ConnectorResolveContext.Internal, h)
      await(arrival("/probe").future) // page one is read, the probe request is blocked
      Thread.sleep(200)
      block("/probe").success(())
      val out = await(f).toOption.get
      out.rows should have size 2
      rowsPool.inUse shouldBe RestRowEstimate.bytes(out.rows)
      h.close(); rowsPool.inUse shouldBe 0L
    }

    "release a standalone unit's rows when the read ends" in {
      val before = SourceRowsPool.shared.inUse
      val p = new DefaultReadPools(); val d = driverOf(p)
      await(d.fetch(cfg("owner-a", "/ok"), 1000, ConnectorResolveContext.Internal)).isRight shouldBe true
      SourceRowsPool.shared.inUse shouldBe before
    }
  }

  private val unusedCounter = new AtomicInteger(0)
}
