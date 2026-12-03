package com.helio.domain.connectors

import com.helio.testsupport.FakeRetryTiming
import org.apache.pekko.http.scaladsl.model.{HttpRequest, Uri}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-597: the pure parts of rate-limit handling (config parse, `Retry-After` parse, delay maths) and the retrier over a
 *  scripted single-attempt issuer, with no HTTP and no real waiting. */
class RestRetrySpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private def parse(json: String): Either[String, RestRateLimit] = RestRateLimit.parse(json.parseJson)

  "RestRateLimit.parse" should {
    "accept an empty object and apply the defaults" in {
      val rl = parse("{}").toOption.get
      (rl.effectiveMaxRetries, rl.effectiveMaxWaitSeconds, rl.effectiveRetryOn503, rl.effectiveMinIntervalMs) shouldBe ((3, 60, false, 0))
    }
    "echo exactly the keys that were written" in {
      val written = """{"maxRetries":2,"retryOn503":true}""".parseJson
      RestRateLimit.toJson(RestRateLimit.parse(written).toOption.get) shouldBe written
    }
    "accept every bound at its edge" in {
      parse("""{"maxRetries":0,"maxWaitSeconds":1,"minIntervalMs":0}""").isRight shouldBe true
      parse("""{"maxRetries":10,"maxWaitSeconds":120,"minIntervalMs":60000}""").isRight shouldBe true
    }
    "refuse every value just outside its bound, naming the field" in {
      Seq(
        """{"maxRetries":-1}"""        -> "rateLimit.maxRetries must be an integer from 0 to 10",
        """{"maxRetries":11}"""        -> "rateLimit.maxRetries must be an integer from 0 to 10",
        """{"maxRetries":1.5}"""      -> "rateLimit.maxRetries must be an integer from 0 to 10",
        """{"maxRetries":"3"}"""      -> "rateLimit.maxRetries must be an integer from 0 to 10",
        """{"maxWaitSeconds":0}"""    -> "rateLimit.maxWaitSeconds must be an integer from 1 to 120",
        """{"maxWaitSeconds":121}"""  -> "rateLimit.maxWaitSeconds must be an integer from 1 to 120",
        """{"minIntervalMs":-1}"""    -> "rateLimit.minIntervalMs must be an integer from 0 to 60000",
        """{"minIntervalMs":60001}""" -> "rateLimit.minIntervalMs must be an integer from 0 to 60000",
        """{"retryOn503":"yes"}"""    -> "rateLimit.retryOn503 must be a boolean",
        """{"retryOn503":1}"""        -> "rateLimit.retryOn503 must be a boolean"
      ).foreach { case (json, message) => withClue(json)(parse(json) shouldBe Left(message)) }
    }
    "refuse an unknown key and a non-object" in {
      parse("""{"maxRetries":2,"retries":5}""") shouldBe Left("rateLimit.retries is not accepted")
      parse("[]") shouldBe Left("rateLimit must be an object")
      parse("\"fast\"") shouldBe Left("rateLimit must be an object")
    }
  }

  "RestRetry.parseRetryAfterMillis" should {
    val wall = Instant.parse("2026-12-02T10:00:00Z").toEpochMilli
    def ra(v: String) = RestRetry.parseRetryAfterMillis(v, wall)

    "read delta-seconds" in {
      ra("2") shouldBe Some(2000L)
      ra(" 7 ") shouldBe Some(7000L)
      ra("0") shouldBe Some(0L)
    }
    "read all three HTTP-date forms against the wall clock" in {
      ra("Wed, 02 Dec 2026 10:00:30 GMT") shouldBe Some(30000L)
      ra("Wednesday, 02-Dec-26 10:00:30 GMT") shouldBe Some(30000L)
      ra("Wed Dec  2 10:00:30 2026") shouldBe Some(30000L)
    }
    "read a past date as no wait" in {
      ra("Wed, 02 Dec 2026 09:00:00 GMT") shouldBe Some(0L)
    }
    "saturate a huge value instead of overflowing" in {
      val big = ra("99999999999999999999999999").get
      big should be > 1000000000000L
      (big + big) should be > 0L
      ra("99999999") shouldBe Some(99999999000L)
    }
    "refuse anything else" in {
      Seq("soon", "", "-5", "1.5", "2 s", "0x10", "Wed, 99 Dec 2026 10:00:30 GMT").foreach(v => withClue(v)(ra(v) shouldBe None))
    }
  }

  "RestRetry.backoffBaseMillis" should {
    "double from one second and stop at thirty without overflowing" in {
      (1 to 6).map(RestRetry.backoffBaseMillis) shouldBe Vector(1000L, 2000L, 4000L, 8000L, 16000L, 30000L)
      RestRetry.backoffBaseMillis(80) shouldBe 30000L
    }
  }

  // ---- the retrier over a scripted issuer ------------------------------------------------------------------------

  private val req = HttpRequest(uri = Uri("http://h/items"))
  private val ok  = PageOutcome.Completed(Right(PageResponse(JsArray(), Nil)))
  private def throttled(retryAfter: Option[String] = None, code: Int = 429) = PageOutcome.Retryable(code, retryAfter)

  private final class Rig(script: Seq[PageOutcome], rateLimit: Option[RestRateLimit] = None, left: () => Option[FiniteDuration] = () => None) {
    val fake                                = new FakeRetryTiming
    val calls                               = new AtomicInteger(0)
    val predicates                          = new ConcurrentLinkedQueue[Int => Boolean]()
    private val retrier = new RestRetrier(
      (_, _, _, retryable) => { predicates.add(retryable); Future.successful(script(math.min(calls.getAndIncrement, script.size - 1))) },
      fake.timing,
      rateLimit
    )
    def run(): Either[String, PageResponse] =
      Await.result(retrier.issue(req, _ => Right(()), () => Some(30.seconds), left), 10.seconds)
  }

  "RestRetrier" should {
    "retry after Retry-After plus jitter and return the recovered response" in {
      val rig = new Rig(Seq(throttled(Some("2")), ok))
      rig.fake.setJitter(100)
      rig.run().isRight shouldBe true
      rig.calls.get shouldBe 2
      rig.fake.sleeps shouldBe Vector(2100L)
    }
    "use equal-jitter exponential backoff without a usable Retry-After" in {
      val rig = new Rig(Seq(throttled(), throttled(Some("soon")), throttled(), ok))
      rig.fake.setJitter(100)
      rig.run().isRight shouldBe true
      rig.fake.sleeps shouldBe Vector(600L, 1100L, 2100L)
    }
    "stop after maxRetries with the curated text and never read a body" in {
      val rig = new Rig(Seq(throttled()))
      rig.run() shouldBe Left("HTTP 429: still rate limited after 3 retries")
      rig.calls.get shouldBe 4
      val one = new Rig(Seq(throttled(code = 503)), Some(RestRateLimit(maxRetries = Some(1), retryOn503 = Some(true))))
      one.run() shouldBe Left("HTTP 503: still unavailable after 1 retry")
      one.calls.get shouldBe 2
    }
    "pass a retryable predicate that is false for 503 by default, true when opted in, and false everywhere at maxRetries 0" in {
      val plain = new Rig(Seq(ok)); plain.run()
      val p     = plain.predicates.peek()
      (p(429), p(503), p(500), p(404)) shouldBe ((true, false, false, false))
      val opted = new Rig(Seq(ok), Some(RestRateLimit(retryOn503 = Some(true)))); opted.run()
      val o     = opted.predicates.peek()
      (o(429), o(503), o(500)) shouldBe ((true, true, false))
      val none = new Rig(Seq(ok), Some(RestRateLimit(maxRetries = Some(0)))); none.run()
      val n    = none.predicates.peek()
      (n(429), n(503)) shouldBe ((false, false))
    }
    "refuse a hostile Retry-After at once, without sleeping" in {
      val rig = new Rig(Seq(throttled(Some("99999999"))))
      rig.run() shouldBe Left("HTTP 429: the API asked to wait 99999999 s, more than the 60 s retry wait allows")
      rig.calls.get shouldBe 1
      rig.fake.sleeps shouldBe empty
    }
    "name a saturated Retry-After as the API sent it" in {
      val rig = new Rig(Seq(throttled(Some("99999999999999999999999999"))))
      rig.run() shouldBe Left("HTTP 429: the API asked to wait 99999999999999999999999999 s, more than the 60 s retry wait allows")
      rig.fake.sleeps shouldBe empty
    }
    "retry at the maxWaitSeconds boundary and cap jitter so the draw cannot decide it" in {
      val rig = new Rig(Seq(throttled(Some("60")), ok))
      rig.fake.setJitter(100)
      rig.run().isRight shouldBe true
      rig.fake.sleeps shouldBe Vector(60000L)
    }
    "count waits across retries against maxWaitSeconds" in {
      val rig = new Rig(Seq(throttled(Some("40")), throttled(Some("40")), ok))
      rig.fake.setJitter(100)
      rig.run() shouldBe Left("HTTP 429: the API asked to wait 40 s, more than the 19.9 s retry wait allows")
      rig.fake.sleeps shouldBe Vector(40100L)
    }
    "refuse a wait that is not shorter than the time left in the paging budget, naming it" in {
      val rig = new Rig(Seq(throttled(Some("50"))), left = () => Some(20.seconds))
      rig.run() shouldBe Left("HTTP 429: the API asked to wait 50 s, more than the 20 s left in the paging time budget")
      rig.fake.sleeps shouldBe empty
      rig.calls.get shouldBe 1
    }
    "send no further request when the deadline passes during a wait" in {
      val hit   = new AtomicBoolean(false)
      val calls = new AtomicInteger(0)
      val fake  = new FakeRetryTiming
      val retrier = new RestRetrier(
        (_, _, _, _) => Future.successful(if (calls.getAndIncrement == 0) throttled(Some("2")) else ok),
        fake.timing.copy(sleep = _ => { hit.set(true); Future.unit }),
        None
      )
      val left = () => if (hit.get) Some(Duration.Zero) else Some(100.seconds)
      Await.result(retrier.issue(req, _ => Right(()), () => Some(30.seconds), left), 10.seconds) shouldBe Left("Pagination total time budget exceeded")
      calls.get shouldBe 1
    }
  }
}
