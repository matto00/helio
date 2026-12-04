package com.helio.domain.connectors

import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, Uri}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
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
  private def pagedFetch(pools: DefaultReadPools, reads: ReadReservations, toRows: JsValue => Either[String, Vector[JsValue]]): RestPagedFetch = {
    val issue: (HttpRequest, HttpRequest => Either[String, Unit], () => Option[FiniteDuration], () => Option[FiniteDuration]) => Future[Either[String, PageResponse]] =
      (_, _, bodyTimeout, _) =>
        reads.begin(1000L, bodyTimeout).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(hold) =>
            hold.toParse(5000L, bodyTimeout).map { granted =>
              if (!granted) { hold.releaseAll(); Left("busy") }
              else { hold.parsed(); hold.releaseAll(); Right(PageResponse(JsArray(JsObject("id" -> JsNumber(1))), Nil)) }
            }
        }
    new RestPagedFetch(typedSystem, issue, toRows, (u: Uri) => u, 400.millis, reads = reads)
  }

  private def request: HttpRequest = HttpRequest(uri = "http://localhost/x")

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
