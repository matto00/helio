package com.helio.api.routes.pipelines

import com.helio.api.protocols.pipelines.RunRead
import com.helio.domain.model.{ApiTokenId, AuditSource, AuthenticatedUser, UserId}
import com.helio.services.ratelimit.{AccountSlots, ReadBudget, ReadPlaces}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.apache.pekko.stream.scaladsl.{Framing, Sink}
import org.apache.pekko.util.ByteString
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.concurrent.{ConcurrentLinkedQueue, TimeUnit}
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.jdk.CollectionConverters._

/** HEL-2276 D7: the limits of `POST /api/run-reads`. The single routes are replaced by answers this spec completes itself,
 *  and the budget's clock is its own, so nothing waits on real time. That a read answers as its single request does is
 *  `SharedRunApiSpec`'s. */
class JointReadLimitsSpec extends AnyWordSpec with Matchers with HelioRouteTest with Eventually {

  private def ec: ExecutionContext = executor
  private implicit lazy val mat: Materializer    = SystemMaterializer(system.toTyped).materializer

  private val user = AuthenticatedUser(UserId("00000000-0000-0000-0000-0000000000c1"))

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** The single routes: every request waits in `asked` until the spec answers it. */
  private final class Singles(answerAtOnce: Boolean) {
    val asked = new ConcurrentLinkedQueue[(HttpRequest, Promise[HttpResponse])]()
    def apply(request: HttpRequest): Future[HttpResponse] = {
      val answer = Promise[HttpResponse]()
      asked.add(request -> answer)
      if (answerAtOnce) answer.success(ok)
      answer.future
    }
    def waiting: Int     = asked.asScala.count(!_._2.isCompleted)
    def answerOne(): Unit = asked.asScala.find(!_._2.isCompleted).foreach(_._2.trySuccess(ok))
    private def ok       = HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"ok":true}"""))
  }

  private final class Server(
      val singles: Singles = new Singles(answerAtOnce = true),
      readTimeout: FiniteDuration = 20.seconds,
      unreadAfter: FiniteDuration = 10.seconds,
      val limits: JointReadLimits = JointReadLimits(),
      price: Vector[RunRead] => Future[Int] = reads => Future.successful(reads.size)
  ) {
    def handler(as: AuthenticatedUser): HttpRequest => Future[HttpResponse] = Route.toFunction(
      new JointReadRoutes(as, () => singles.apply, limits, JointReadSettings(8192, readTimeout, unreadAfter), price).routes
    )(system.toTyped)

    def post(reads: Int, as: AuthenticatedUser = user): HttpResponse = {
      val items = Vector.fill(reads)(JsObject("kind" -> JsString("output"), "outputId" -> JsString("o1")))
      await(handler(as)(HttpRequest(HttpMethods.POST, "/run-reads")
        .withEntity(ContentTypes.`application/json`, JsObject("reads" -> JsArray(items)).compactPrint)))
    }

    def lines(response: HttpResponse): Future[Seq[JsObject]] =
      response.entity.dataBytes.via(Framing.delimiter(ByteString("\n"), 1 << 20)).map(_.utf8String.parseJson.asJsObject).runWith(Sink.seq)
  }

  private def statuses(lines: Seq[JsObject]): Set[JsValue] = lines.map(_.fields("status")).toSet
  private def retryAfter(res: HttpResponse): Option[Long]  = res.header[`Retry-After`].map(_.value.toLong)

  "the read budget" should {
    "refuse a request as a whole, run none of it, charge nothing, and take it after the stated wait" in {
      val clock  = new AtomicLong(0L)
      val server = new Server(limits = JointReadLimits(budget = new ReadBudget(nanoTime = () => clock.get)))
      Seq(100, 90).foreach { n => val res = server.post(n); res.status shouldBe StatusCodes.OK; await(server.lines(res)) should have size n.toLong }
      val ran = server.singles.asked.size

      val refused = server.post(100) // 10 left, 20 a second
      refused.status shouldBe StatusCodes.TooManyRequests
      retryAfter(refused) shouldBe Some(5L)
      server.singles.asked.size shouldBe ran
      await(server.lines(server.post(10))) should have size 10 // the refusal took nothing

      clock.addAndGet(TimeUnit.SECONDS.toNanos(5))
      server.post(100).status shouldBe StatusCodes.OK
    }

    "be one budget for a session and an access token of the same user" in {
      val server = new Server(limits = JointReadLimits(budget = new ReadBudget(nanoTime = () => 0L)))
      val token  = user.copy(source = AuditSource.Pat, tokenId = Some(ApiTokenId("t1")))
      Seq(user, token).foreach(who => await(server.lines(server.post(100, who))) should have size 100)
      server.post(1, user).status shouldBe StatusCodes.TooManyRequests
      server.post(1, token).status shouldBe StatusCodes.TooManyRequests
    }
  }

  "a priced request (HEL-2276 D13)" should {
    "pass a full bucket however dear it is, once, and be paid back in full before the next" in {
      val clock  = new AtomicLong(0L)
      val server = new Server(
        limits = JointReadLimits(budget = new ReadBudget(nanoTime = () => clock.get)),
        price = _ => Future.successful(600)
      )
      server.post(100).status shouldBe StatusCodes.OK // 100 large reads: 600, the bucket holds 200
      val refused = server.post(1)
      refused.status shouldBe StatusCodes.TooManyRequests
      retryAfter(refused) shouldBe Some(30L) // 400 in debt, then a full bucket of 200, at 20 a second

      clock.addAndGet(TimeUnit.SECONDS.toNanos(29))
      server.post(1).status shouldBe StatusCodes.TooManyRequests
      clock.addAndGet(TimeUnit.SECONDS.toNanos(1))
      server.post(1).status shouldBe StatusCodes.OK
    }

    "give its place back and charge nothing when it cannot be weighed" in {
      var broken = true
      val server = new Server(
        limits = JointReadLimits(budget = new ReadBudget(nanoTime = () => 0L)),
        price = reads => if (broken) Future.failed(new IllegalStateException("boom")) else Future.successful(reads.size)
      )
      (1 to 3).foreach(_ => server.post(100).status shouldBe StatusCodes.InternalServerError)
      server.singles.asked.size shouldBe 0
      server.limits.requests.inUse(user.id.value) shouldBe 0
      broken = false
      Seq(100, 100).foreach(n => server.post(n).status shouldBe StatusCodes.OK) // the whole burst is still there
    }
  }

  "one read of a joint request" should {
    "be refused as its single request would be when its sort or filter is too long, without running it" in {
      val server = new Server()
      val read   = JsObject("kind" -> JsString("rows"), "outputId" -> JsString("o1"), "offset" -> JsNumber(0),
        "limit" -> JsNumber(1), "filter" -> JsString("x" * 9000))
      val res = await(server.handler(user)(HttpRequest(HttpMethods.POST, "/run-reads")
        .withEntity(ContentTypes.`application/json`, JsObject("reads" -> JsArray(read)).compactPrint)))
      statuses(await(server.lines(res))) shouldBe Set(JsNumber(414))
      server.singles.asked.size shouldBe 0
    }

    "answer a generic 500 line when it fails, with the others unharmed" in {
      val server = new Server(new Singles(answerAtOnce = false))
      val res    = server.post(2)
      val lines  = server.lines(res)
      eventually(server.singles.waiting shouldBe 2)
      server.singles.asked.peek._2.failure(new IllegalStateException("secret detail"))
      server.singles.answerOne()
      val answered = await(lines)
      answered.map(_.fields("status")).toSet shouldBe Set(JsNumber(500), JsNumber(200))
      answered.map(_.compactPrint).mkString should not include "secret detail"
    }
  }

  "joint reads at once" should {
    "be 2 requests per account, a third refused for a second without being charged" in {
      val server = new Server(new Singles(answerAtOnce = false),
        limits = JointReadLimits(budget = new ReadBudget(burst = 3, nanoTime = () => 0L)))
      val first, second = server.lines(server.post(1))
      val third         = server.post(1)
      third.status shouldBe StatusCodes.TooManyRequests
      retryAfter(third) shouldBe Some(1L)
      eventually(server.singles.waiting shouldBe 2)
      server.singles.answerOne(); server.singles.answerOne()
      await(first); await(second)
      eventually(server.limits.requests.inUse(user.id.value) shouldBe 0)
      server.post(1).status shouldBe StatusCodes.OK // the third of the budget's 3 reads is still there
    }

    "run 3 reads at a time over both requests" in {
      val server = new Server(new Singles(answerAtOnce = false))
      val first, second = server.lines(server.post(4))
      eventually(server.singles.waiting shouldBe 3)
      (1 to 8).foreach { _ =>
        eventually(server.singles.waiting should be > 0)
        server.singles.waiting should be <= 3
        server.singles.answerOne()
      }
      await(first) should have size 4
      await(second) should have size 4
      eventually(server.limits.places.inUse(user.id.value) shouldBe 0)
    }

    "answer 503 for a read that takes too long, and keep its place until the work has ended" in {
      val server = new Server(new Singles(answerAtOnce = false), readTimeout = 100.millis)
      val answered = await(server.lines(server.post(3)))
      statuses(answered) shouldBe Set(JsNumber(503))
      server.limits.places.inUse(user.id.value) shouldBe 3

      val next = server.lines(server.post(1))
      server.singles.asked.size shouldBe 3 // the fourth read has no place, so it has not started
      server.singles.answerOne()
      statuses(await(next)) should not be empty
      server.singles.asked.size shouldBe 4
    }

    "start no further read and give everything back when the connection closes" in {
      val server = new Server(new Singles(answerAtOnce = false))
      val res    = server.post(10)
      val first  = res.entity.dataBytes.take(1).runWith(Sink.seq)
      eventually(server.singles.waiting shouldBe 3)
      server.singles.answerOne()
      await(first) should have size 1
      eventually(server.limits.requests.inUse(user.id.value) shouldBe 0)
      val started = server.singles.asked.size
      started should be <= 4
      (1 to 4).foreach(_ => server.singles.answerOne())
      eventually(server.limits.places.inUse(user.id.value) shouldBe 0)
      server.singles.asked.size shouldBe started
    }

    "give the request's place back when the answer is never read, having run nothing" in {
      val server = new Server(unreadAfter = 100.millis, limits = JointReadLimits(requests = new AccountSlots(2), places = new ReadPlaces(3)))
      server.post(5).status shouldBe StatusCodes.OK
      eventually(server.limits.requests.inUse(user.id.value) shouldBe 0)
      server.singles.asked.size shouldBe 0
    }
  }
}
