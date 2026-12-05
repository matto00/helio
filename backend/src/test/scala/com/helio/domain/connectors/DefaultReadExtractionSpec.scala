package com.helio.domain.connectors

import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.Cancellable
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, Uri}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicLong}
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-1961 D4b: the parse reservation of a page stays held until that page's row extraction has ended, even when the paging deadline completes
 *  the fetch (and the driver's `finish`) while a blocking `toRows` is still running; it is released when extraction returns. */
class DefaultReadExtractionSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private def eventually(cond: => Boolean): Boolean = {
    val end = System.nanoTime() + 5.seconds.toNanos
    while (!cond && System.nanoTime() < end) Thread.sleep(10)
    cond
  }

  /** A paged fetch whose every page costs a slot, a body reservation and a parse reservation exactly as the issuer takes them. */
  private def pagedFetch(
      pools: DefaultReadPools,
      reads: ReadReservations,
      toRows: JsValue => Either[String, Vector[JsValue]],
      totalTimeout: FiniteDuration = 400.millis,
      afterIssue: Int => Unit = _ => (),
      seams: (Option[(FiniteDuration, Runnable) => Cancellable], () => Long) = (None, RestRetryTiming.monotonicMillis _)
  ): RestPagedFetch = {
    val issued = new AtomicInteger(0)
    val issue: (HttpRequest, HttpRequest => Either[String, Unit], () => Option[FiniteDuration], () => Option[FiniteDuration]) => Future[Either[String, PageResponse]] =
      (_, _, bodyTimeout, _) =>
        reads.begin(1000L, bodyTimeout).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(hold) =>
            val n = issued.incrementAndGet()
            hold.toParse(5000L, bodyTimeout).map { granted =>
              if (!granted) { hold.releaseAll(); Left("busy") }
              else { hold.parsed(); hold.releaseAll(); afterIssue(n); Right(PageResponse(JsArray(JsObject("id" -> JsNumber(1))), Nil)) }
            }
        }
    new RestPagedFetch(typedSystem, issue, toRows, (u: Uri) => u, totalTimeout, startTimer = seams._1, nowMillis = seams._2, reads = reads)
  }

  /** Deterministic deadline-in-the-window seams: the timer is captured (never fires by itself), and the NEXT clock read after `arm()` (the
   *  post-page `overdue` check) runs the captured deadline and `finish` synchronously, and then reports "not
   *  overdue", exactly the interleaving where the deadline lands between the overdue check and entering extraction. */
  private final class DeadlineInWindow(reads: ReadReservations) {
    private val armed = new AtomicBoolean(false)
    @volatile private var deadline: Runnable = () => ()
    def arm(): Unit = armed.set(true)
    val timer: (FiniteDuration, Runnable) => Cancellable = (_, r) => { deadline = r; new Cancellable { def cancel() = true; def isCancelled = false } }
    val clock: () => Long = () => {
      // The driver chains finish() on the completed result; here it runs inline, because a callback queued on this (blocked) dispatcher batch could not run until the clock returns.
      if (armed.compareAndSet(true, false)) { deadline.run(); reads.finish() }
      0L
    }
    def seams: (Option[(FiniteDuration, Runnable) => Cancellable], () => Long) = (Some(timer), clock)
  }

  private def request: HttpRequest = HttpRequest(uri = "http://localhost/x")

  "A paged read whose deadline lands between the overdue check and entering extraction" should {
    "not extract the page, or keep its parse reservation while it does, and end with every pool at zero (paging-loop site)" in {
      val pools = new DefaultReadPools(); val reads = ReadReservations(pools); reads.principal = "owner-w"
      val calls = new AtomicInteger(0); val parseSeen = new AtomicLong(-1L)
      val window = new DeadlineInWindow(reads)
      val fetch = pagedFetch(pools, reads, json => { calls.incrementAndGet(); parseSeen.set(pools.parse.inUse);  Right(json.asInstanceOf[JsArray].elements) },
        totalTimeout = 60.seconds, afterIssue = n => if (n == 1) window.arm(), seams = window.seams)
      val outcome = Await.result(fetch.fetch(request, RestPagination.Page(pageParam = Some("page")), 1000).andThen { case _ => reads.finish() }, 10.seconds)
      outcome.left.toOption.get should startWith("Pagination exceeded its")
      withClue(s"toRows ran ${calls.get} time(s) with parse.inUse=${parseSeen.get} after the read was closed: ")(calls.get == 0 || parseSeen.get > 0L) shouldBe true
      eventually(pools.parse.inUse == 0L && pools.body.inUse == 0L && pools.slots.held("owner-w") == 0) shouldBe true
    }

    "not extract the probe's page, or keep its parse reservation while it does, and end with every pool at zero (probe site)" in {
      val pools = new DefaultReadPools(); val reads = ReadReservations(pools); reads.principal = "owner-v"
      val calls = new AtomicInteger(0); val probeParse = new AtomicLong(-1L)
      val window = new DeadlineInWindow(reads)
      val fetch = pagedFetch(pools, reads, json => {
        if (calls.incrementAndGet() == 2) probeParse.set(pools.parse.inUse) // call 1 is page one, call 2 the probe
        Right(json.asInstanceOf[JsArray].elements)
      }, totalTimeout = 60.seconds, afterIssue = n => if (n == 2) window.arm(), seams = window.seams)
      val paging = RestPagination.Page(pageParam = Some("page"), pageSizeParam = Some("size"), pageSize = Some(4)) // page one is short: a probe follows
      val outcome = Await.result(fetch.fetch(request, paging, 1000).andThen { case _ => reads.finish() }, 10.seconds)
      outcome.isRight shouldBe true // the deadline completes the fetch with page one (inconclusive)
      withClue(s"the probe was extracted (calls=${calls.get}) with parse.inUse=${probeParse.get} after the read was closed: ")(calls.get < 2 || probeParse.get > 0L) shouldBe true
      eventually(pools.parse.inUse == 0L && pools.body.inUse == 0L && pools.slots.held("owner-v") == 0) shouldBe true
    }
  }

  "A paged read" should {
    "hold a page's parse reservation while its extraction runs past the deadline, and release it when extraction returns" in {
      val pools = new DefaultReadPools(); val reads = ReadReservations(pools); reads.principal = "owner-x"
      val started = new CountDownLatch(1); val release = new CountDownLatch(1)
      val fetch = pagedFetch(pools, reads, json => { started.countDown(); release.await(); Right(json.asInstanceOf[JsArray].elements) })
      val result = fetch.fetch(request, RestPagination.Page(pageParam = Some("page")), 1000).andThen { case _ => reads.finish() } // the driver's withReads
      started.await()
      val outcome = Await.result(result, 5.seconds) // the deadline completes the fetch while toRows still blocks
      outcome.left.toOption.get should startWith("Pagination exceeded its")
      pools.parse.inUse shouldBe 5000L // the page is still being extracted: finish did not release it
      release.countDown()
      eventually(pools.parse.inUse == 0L) shouldBe true
      pools.body.inUse shouldBe 0L
      pools.slots.held("owner-x") shouldBe 0
    }

    "hold the HEL-1901 probe's parse reservation while its extraction runs past the deadline" in {
      val pools = new DefaultReadPools(); val reads = ReadReservations(pools); reads.principal = "owner-y"
      val calls = new AtomicInteger(0)
      val started = new CountDownLatch(1); val release = new CountDownLatch(1)
      val fetch = pagedFetch(pools, reads, json => {
        if (calls.incrementAndGet() == 2) { started.countDown(); release.await() } // page one extracts at once; the probe's extraction blocks
        Right(json.asInstanceOf[JsArray].elements)
      })
      val paging = RestPagination.Page(pageParam = Some("page"), pageSizeParam = Some("size"), pageSize = Some(4)) // page one is short: a probe follows
      val result = fetch.fetch(request, paging, 1000).andThen { case _ => reads.finish() }
      started.await()
      Await.result(result, 5.seconds).isRight shouldBe true // the deadline completes the fetch with page one while the probe's extraction blocks
      pools.parse.inUse shouldBe 5000L
      release.countDown()
      eventually(pools.parse.inUse == 0L) shouldBe true
    }
  }
}
