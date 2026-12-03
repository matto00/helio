package com.helio.domain.connectors

import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.Cancellable
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.model.{HttpHeader, HttpRequest, Uri}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.concurrent.{Await, Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-1901: page-one early-stop detection in the paging loop and its pure helpers. Tests labelled GUARD pin a false
 *  positive; each is paired with a mutation recorded in the change's mutations.md. */
class RestPagingEarlyStopSpec extends AnyWordSpec with Matchers with HelioRouteTest {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private def rowsJson(ids: Int*): JsValue = JsArray(ids.map(i => JsObject("id" -> JsNumber(i))).toVector)
  private def ids(res: Either[String, PagedRows]): Vector[Int] =
    res.toOption.get.rows.map(_.asJsObject.fields("id").asInstanceOf[JsNumber].value.toInt)

  private val neverFires: (FiniteDuration, Runnable) => Cancellable = (_, _) =>
    new Cancellable { def cancel(): Boolean = true; def isCancelled: Boolean = true }

  private def toRows(j: JsValue): Either[String, Vector[JsValue]] = j match {
    case JsArray(es)                                       => Right(es)
    case JsObject(f) if f.get("data").exists(_.isInstanceOf[JsArray]) => Right(f("data").asInstanceOf[JsArray].elements)
    case _                                                 => Left("bad body")
  }

  private val Base = "http://h/items"

  /** Runs one fetch against `serve`, which maps the request URI to a response (or a Left). Returns the result and every requested URI. */
  private def run(
      pagination: RestPagination,
      cap: Int = 1000,
      timer: Option[(FiniteDuration, Runnable) => Cancellable] = Some(neverFires),
      timeout: FiniteDuration = 30.seconds
  )(serve: Uri => Future[Either[String, PageResponse]]): (Either[String, PagedRows], Vector[String]) = {
    val seen = new ConcurrentLinkedQueue[String]()
    val fetch = new RestPagedFetch(
      typedSystem,
      (req, _, _, _) => { seen.add(req.uri.toString); serve(req.uri) },
      toRows,
      identity,
      timeout,
      timer
    )(executor)
    val res = Await.result(fetch.fetch(HttpRequest(uri = Uri(Base)), pagination, cap), 10.seconds)
    (res, seen.asScala.toVector)
  }

  private def ok(json: JsValue, headers: Seq[HttpHeader] = Nil): Future[Either[String, PageResponse]] = Future.successful(Right(PageResponse(json, headers)))
  private def page(uri: Uri): Int  = uri.query().get("page").fold(1)(_.toInt)
  private def offset(uri: Uri): Int = uri.query().get("offset").fold(0)(_.toInt)

  private val pageClamp   = RestPagination.Page(pageSizeParam = Some("size"), pageSize = Some(4))
  private val offsetClamp = RestPagination.Offset(limit = 4)

  "the clamp probe" should {
    "stop a page source whose server serves fewer rows than pageSize, keep page one and not count the probe as a page" in {
      val (res, reqs) = run(pageClamp)(u => ok(if (page(u) == 1) rowsJson(1, 2) else rowsJson(3, 4)))
      reqs should have size 2
      reqs(1) should include("page=2")
      reqs(1) should include("size=4")
      ids(res) shouldBe Vector(1, 2)
      res.toOption.get.pages shouldBe 1
      res.toOption.get.check shouldBe PagingCheck.Stopped(PagingEarlyStop(PagingEarlyStop.PageSizeClamped, 2, requestedPageSize = Some(4), returnedPageSize = Some(2)))
    }

    "stop an offset source, probing at offset = rows received (not the limit)" in {
      val (res, reqs) = run(offsetClamp)(u => ok(if (offset(u) == 0) rowsJson(1, 2) else rowsJson(3, 4)))
      reqs should have size 2
      Uri(reqs(1)).query().get("offset") shouldBe Some("2")
      res.toOption.get.check shouldBe a[PagingCheck.Stopped]
      ids(res) shouldBe Vector(1, 2)
    }

    "GUARD: stay clean when the data fits on one page (the probe returns no rows)" in {
      val (res, reqs) = run(pageClamp)(u => ok(if (page(u) == 1) rowsJson(1, 2) else rowsJson()))
      reqs should have size 2
      res.toOption.get.check shouldBe PagingCheck.Clean
      ids(res) shouldBe Vector(1, 2)
    }

    "GUARD: stay clean when the server ignores the page parameter (the probe repeats page one)" in {
      val (res, _) = run(pageClamp)(_ => ok(rowsJson(1, 2)))
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "GUARD: send no probe and stay clean on a legitimately short final page after full pages" in {
      val (res, reqs) = run(RestPagination.Page(pageSizeParam = Some("size"), pageSize = Some(2))) { u =>
        ok(page(u) match { case 1 => rowsJson(1, 2); case 2 => rowsJson(3, 4); case 3 => rowsJson(5); case _ => rowsJson() })
      }
      reqs should have size 3
      res.toOption.get.check shouldBe PagingCheck.Clean
      ids(res) shouldBe Vector(1, 2, 3, 4, 5)
    }

    "send no probe for an empty page one (conclusive, clean)" in {
      val (res, reqs) = run(pageClamp)(_ => ok(rowsJson()))
      reqs should have size 1
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "send no probe for a page source with no pageSize (it pages until an empty page)" in {
      val (res, reqs) = run(RestPagination.Page())(u => ok(if (page(u) == 1) rowsJson(1, 2) else rowsJson()))
      reqs should have size 2
      reqs(1) should include("page=2")
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "send no probe when page one already exceeds the row cap (ordinary truncation)" in {
      val (res, reqs) = run(RestPagination.Page(pageSizeParam = Some("size"), pageSize = Some(10)), cap = 1)(_ => ok(rowsJson(1, 2)))
      reqs should have size 1
      res.toOption.get.truncated shouldBe true
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "GUARD: a failing probe returns page one and is inconclusive, never a clamp or an error" in {
      val (res, reqs) = run(pageClamp)(u => if (page(u) == 1) ok(rowsJson(1, 2)) else Future.successful(Left("404")))
      reqs should have size 2
      ids(res) shouldBe Vector(1, 2)
      res.toOption.get.check shouldBe PagingCheck.Inconclusive
    }

    "GUARD: an unparseable probe body is inconclusive" in {
      val (res, _) = run(pageClamp)(u => if (page(u) == 1) ok(rowsJson(1, 2)) else ok(JsString("nope")))
      res.toOption.get.check shouldBe PagingCheck.Inconclusive
    }

    "GUARD: send no probe at maxRequests 1 and report inconclusive" in {
      val (res, reqs) = run(RestPagination.Page(pageSizeParam = Some("size"), pageSize = Some(4), maxRequests = Some(1)))(_ => ok(rowsJson(1, 2)))
      reqs should have size 1
      res.toOption.get.check shouldBe PagingCheck.Inconclusive
    }

    "GUARD: complete at the deadline with page one and no early stop when the probe never answers" in {
      val fire = new AtomicReference[Runnable]()
      val probeStarted = Promise[Unit]()
      val timer: (FiniteDuration, Runnable) => Cancellable = (_, r) => { fire.set(r); new Cancellable { def cancel() = true; def isCancelled = true } }
      val seen = new ConcurrentLinkedQueue[String]()
      val fetch = new RestPagedFetch(
        typedSystem,
        (req, _, _, _) => {
          seen.add(req.uri.toString)
          if (seen.size == 1) ok(rowsJson(1, 2)) else { probeStarted.success(()); Promise[Either[String, PageResponse]]().future }
        },
        toRows, identity, 30.seconds, Some(timer)
      )(executor)
      val result = fetch.fetch(HttpRequest(uri = Uri(Base)), pageClamp, 1000)
      Await.result(probeStarted.future, 5.seconds)
      fire.get().run()
      val res = Await.result(result, 5.seconds)
      ids(res) shouldBe Vector(1, 2)
      res.toOption.get.check shouldBe PagingCheck.Inconclusive
    }

    "GUARD: a deadline on page two of a paged read is still the budget error (only a page-one probe is advisory)" in {
      val fire = new AtomicReference[Runnable]()
      val secondStarted = Promise[Unit]()
      val timer: (FiniteDuration, Runnable) => Cancellable = (_, r) => { fire.set(r); new Cancellable { def cancel() = true; def isCancelled = true } }
      val seen = new ConcurrentLinkedQueue[String]()
      val fetch = new RestPagedFetch(
        typedSystem,
        (req, _, _, _) => {
          seen.add(req.uri.toString)
          if (seen.size == 1) ok(rowsJson(1, 2)) else { secondStarted.success(()); Promise[Either[String, PageResponse]]().future }
        },
        toRows, identity, 30.seconds, Some(timer)
      )(executor)
      val result = fetch.fetch(HttpRequest(uri = Uri(Base)), RestPagination.Page(pageSizeParam = Some("size"), pageSize = Some(2)), 1000)
      Await.result(secondStarted.future, 5.seconds)
      fire.get().run()
      Await.result(result, 5.seconds).left.toOption.get should include("total time budget")
    }
  }

  "the missing-path check" should {
    val nextUrl = RestPagination.NextUrl("meta.next")
    val cursor  = RestPagination.Cursor("meta.next", "after")

    "stop a cursor source whose path is absent while the response signals more pages, keeping page one" in {
      val (res, reqs) = run(cursor)(_ => ok(JsonParser("""{"data":[{"id":1},{"id":2}],"meta":{"next_cursor":"abc"}}""")))
      reqs should have size 1
      ids(res) shouldBe Vector(1, 2)
      res.toOption.get.check shouldBe PagingCheck.Stopped(PagingEarlyStop(PagingEarlyStop.NextPathMissing, 2, path = Some("meta.next")))
    }

    "stop a next_url source on a Link rel=next header" in {
      val (res, _) = run(nextUrl)(_ => ok(rowsJson(1), Seq(RawHeader("Link", "<http://h/items?p=2>; rel=\"next\""))))
      res.toOption.get.check shouldBe a[PagingCheck.Stopped]
    }

    "GUARD: stay clean for a single-page API that omits the key and signals nothing" in {
      val (res, _) = run(nextUrl)(_ => ok(JsonParser("""{"data":[{"id":1}],"total":1}""")))
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "GUARD: an explicit has_more false vetoes a present cursor key" in {
      val (res, _) = run(cursor)(_ => ok(JsonParser("""{"data":[{"id":1}],"has_more":false,"cursor":"abc"}""")))
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "GUARD: a present null path is a legitimate end even with has_more true" in {
      val (res, _) = run(cursor)(_ => ok(JsonParser("""{"data":[{"id":1}],"meta":{"next":null},"has_more":true}""")))
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "GUARD: a present empty-string path is a legitimate end" in {
      val (res, _) = run(cursor)(_ => ok(JsonParser("""{"data":[{"id":1}],"meta":{"next":""},"has_more":true}""")))
      res.toOption.get.check shouldBe PagingCheck.Clean
    }

    "GUARD: a path absent on a page after the first ends paging with no early stop" in {
      val (res, reqs) = run(cursor) { u =>
        if (u.query().get("after").isEmpty) ok(JsonParser("""{"data":[{"id":1}],"meta":{"next":"p2"}}"""))
        else ok(JsonParser("""{"data":[{"id":2}],"meta":{"next_cursor":"p3"}}"""))
      }
      reqs should have size 2
      ids(res) shouldBe Vector(1, 2)
      res.toOption.get.check shouldBe PagingCheck.Clean
    }
  }

  "signalsMorePages" should {
    def sig(body: String, headers: Seq[HttpHeader] = Nil) = RestPagination.signalsMorePages(headers, JsonParser(body))
    "be true for has_more true, or a non-empty next key" in {
      sig("""{"has_more":true}""") shouldBe true
      sig("""{"hasMore":true}""") shouldBe true
      sig("""{"next_cursor":"x"}""") shouldBe true
      sig("""{"meta":{"nextPage":2}}""") shouldBe true
      sig("""{"links":{"next":"http://h/2"}}""") shouldBe true
      sig("""{"pagination":{"cursor":"c"}}""") shouldBe true
    }
    "be false for no key, or a null/false/empty next key" in {
      sig("""{"data":[]}""") shouldBe false
      sig("""{"next":null}""") shouldBe false
      sig("""{"next":false}""") shouldBe false
      sig("""{"next":""}""") shouldBe false
      sig("""[1,2]""") shouldBe false
    }
    "let an explicit has_more false veto a present key, in the top level or a nested object" in {
      sig("""{"has_more":false,"cursor":"abc"}""") shouldBe false
      sig("""{"hasMore":false,"next":"x"}""") shouldBe false
      sig("""{"meta":{"has_more":false},"next":"x"}""") shouldBe false
    }
    "let a Link next header decide on its own" in {
      sig("""{}""", Seq(RawHeader("Link", "<http://h/2>; rel=\"next\""))) shouldBe true
    }
  }

  "lookupPath" should {
    "tell absent, empty and value apart" in {
      val j = JsonParser("""{"a":{"b":"x","c":null,"d":""},"n":null}""")
      RestPagination.lookupPath(j, "a.b") shouldBe RestPagination.PathLookup.Value(JsString("x"))
      RestPagination.lookupPath(j, "a.c") shouldBe RestPagination.PathLookup.EmptyValue
      RestPagination.lookupPath(j, "a.d") shouldBe RestPagination.PathLookup.EmptyValue
      RestPagination.lookupPath(j, "a.zz") shouldBe RestPagination.PathLookup.Absent
      RestPagination.lookupPath(j, "zz.b") shouldBe RestPagination.PathLookup.Absent
      RestPagination.lookupPath(j, "a.b.c") shouldBe RestPagination.PathLookup.Absent
      RestPagination.lookupPath(j, "n.b") shouldBe RestPagination.PathLookup.EmptyValue
    }
  }

  "the messages" should {
    "use the approved wording" in {
      PagingEarlyStop(PagingEarlyStop.PageSizeClamped, 2, requestedPageSize = Some(4), returnedPageSize = Some(2)).message shouldBe
        "Paging stopped after page 1: the server returned 2 rows when 4 were requested, but more rows exist. The server likely limits page size to 2; set pageSize (or limit) to 2 or lower."
      PagingEarlyStop(PagingEarlyStop.NextPathMissing, 2, path = Some("meta.next")).message shouldBe
        "Paging stopped after page 1: meta.next was not found in the response, but the response indicates more pages. Check the next-page path."
    }
  }
}
