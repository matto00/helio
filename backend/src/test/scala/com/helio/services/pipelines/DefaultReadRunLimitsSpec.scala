package com.helio.services.pipelines

import com.helio.domain.connectors.{Acquisition, DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.PipelineId
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.concurrent.Promise
import scala.concurrent.duration._

/** HEL-1961 D4d / task 6.2: a limit that stops a PAGED root on page 2 reaches the run's `errorLog` as a curated message naming the source and
 *  the page, never "Pipeline execution failed": (a) the per-owner cap, (b) a too-dense page, (c) the paging deadline through slot waits, and
 *  (d) the pre-existing HEL-1012 opt-in "too many JSON values" refusal, through a real run (embedded Postgres, local stub, real driver). */
class DefaultReadRunLimitsSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  /** Page-2 slot behaviour a test scripts: `fail2` refuses the second acquisition at once, `hang2` makes it wait out its bound (plus 150 ms: the harness runs the driver on a fake clock, so the real deadline timer is the one that ends the fetch). */
  private val mode  = new AtomicReference[String]("off")
  private val calls = new AtomicInteger(0)
  private val scriptedSlots = new PrincipalSlots(4) {
    override def acquire(principal: String, maxWait: FiniteDuration): Acquisition =
      if (calls.incrementAndGet() == 2 && mode.get != "off") {
        val p = Promise[Boolean]()
        if (mode.get == "fail2") p.success(false)
        else WeightedReadPool.timer.schedule(new Runnable { def run(): Unit = { p.trySuccess(false); () } }, maxWait.toMillis + 150L, TimeUnit.MILLISECONDS)
        new Acquisition(p.future, () => { p.trySuccess(false); () })
      } else super.acquire(principal, maxWait)
  }
  private val pools = new DefaultReadPools(slots = scriptedSlots, budgetBytes = 200000L)

  override protected def defaultReadPools: DefaultReadPools = pools
  override protected def pagingDeadline: FiniteDuration     = 2.seconds

  private val pageOf4 = pageClamp
  private val tenMiB  = 10L * 1024L * 1024L
  private def errorLog(pid: PipelineId): String = historyJson(pid).fields("errorLog").convertTo[String]

  extraBodies.put("/dp-a", page => if (page == 1) objs(1 to 4) else objs(5 to 8))
  extraBodies.put("/dp-b", page => if (page == 1) objs(1 to 4) else objs(1 to 3000))
  extraBodies.put("/dp-c", page => if (page == 1) objs(1 to 4) else objs(5 to 8))
  extraBodies.put("/dp-d", page => if (page == 1) objs(1 to 4) else (1 to 4500000).map(_ => "1").mkString("[", ",", "]"))

  private def reset(m: String): Unit = { mode.set(m); calls.set(0) }

  "a paged default-limit root stopped on page 2" should {
    "report the per-owner cap with the source and page (a)" in {
      reset("fail2")
      val (pid, _) = seed("/dp-a", pageOf4)
      runEither(pid) shouldBe a[Left[_, _]]
      errorLog(pid) shouldBe s"""Source "paged-dp-a": Page 2: ${SourceReadLimits.PerPrincipalBusyMessage}"""
    }

    "report a too-dense page with the source and page (b)" in {
      reset("off")
      val (pid, _) = seed("/dp-b", pageOf4)
      runEither(pid) shouldBe a[Left[_, _]]
      errorLog(pid) shouldBe """Source "paged-dp-b": Page 2: The response is too dense to read safely (about 6001 JSON values in 1 MiB); select fewer records or narrow the response"""
    }

    "report the paging time budget when a slot wait reaches the deadline (c)" in {
      reset("hang2")
      val (pid, _) = seed("/dp-c", pageOf4)
      runEither(pid) shouldBe a[Left[_, _]]
      errorLog(pid) shouldBe """Source "paged-dp-c": Pagination exceeded its 2 s total time budget after 1 completed pages"""
    }
  }

  "an opt-in paged root stopped on page 2" should {
    "report the HEL-1012 value budget with the source and page (d)" in {
      reset("off")
      val (pid, _) = seedWith("/dp-d", Some(pageOf4), None, s""","maxResponseBytes":$tenMiB""")
      runEither(pid) shouldBe a[Left[_, _]]
      errorLog(pid) shouldBe s"""Source "paged-dp-d": Page 2: ${SourceReadLimits.TooManyValuesMessage}"""
    }
  }
}
