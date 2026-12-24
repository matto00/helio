package com.helio.domain.connectors

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import org.apache.pekko.pattern.after
import org.slf4j.LoggerFactory

import java.time.format.DateTimeFormatter
import java.time.{Instant, LocalDateTime, ZoneOffset}
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** The clock, sleep and jitter the retry and throttle code runs on, injected so a test never waits (HEL-597 C1).
 *  `nowMillis` is monotonic and measures every wait and the paging deadline; `wallMillis` is read only to resolve an
 *  HTTP-date `Retry-After` (C2). `jitterMillis(bound)` is a draw in `[0, bound)`. */
final case class RestRetryTiming(
    nowMillis: () => Long,
    wallMillis: () => Long,
    sleep: FiniteDuration => Future[Unit],
    jitterMillis: Long => Long
)

object RestRetryTiming {
  def monotonicMillis(): Long = System.nanoTime() / 1000000L

  /** The real clock; `sleep` schedules on the actor system and never blocks a thread. */
  def live(system: ActorSystem[_]): RestRetryTiming = {
    val classic = system.classicSystem
    RestRetryTiming(
      nowMillis    = () => monotonicMillis(),
      wallMillis   = () => System.currentTimeMillis(),
      sleep        = d => after(d, classic.scheduler)(Future.unit)(classic.dispatcher),
      jitterMillis = bound => if (bound <= 0) 0L else ThreadLocalRandom.current().nextLong(bound)
    )
  }
}

/** One attempt's result: finished (a response or a curated error), or a status the caller asked to retry, whose body was
 *  discarded unread. */
sealed trait PageOutcome
object PageOutcome {
  final case class Completed(result: Either[String, PageResponse]) extends PageOutcome
  final case class Retryable(code: Int, retryAfter: Option[String]) extends PageOutcome

  def retryAfterOf(response: HttpResponse): Option[String] = response.headers.find(_.is("retry-after")).map(_.value)
}

/** Pure delay maths of HEL-597 D4. */
object RestRetry {
  private val MaxBackoffMillis = 30000L
  private val RetryAfterJitter = 500L
  // A delta-seconds value this long is beyond any bound; saturating here keeps every later sum from overflowing.
  private val Saturated = Long.MaxValue / 4

  private val httpDates: Seq[DateTimeFormatter] = Seq(
    DateTimeFormatter.RFC_1123_DATE_TIME,
    DateTimeFormatter.ofPattern("EEEE, dd-MMM-yy HH:mm:ss 'GMT'", Locale.ENGLISH),
    DateTimeFormatter.ofPattern("EEE MMM ppd HH:mm:ss yyyy", Locale.ENGLISH)
  )

  /** `Retry-After` in milliseconds from now: delta-seconds, or an HTTP-date against `wallNow` (a past date is 0). */
  def parseRetryAfterMillis(value: String, wallNow: Long): Option[Long] = {
    val v = value.trim
    if (v.nonEmpty && v.forall(c => c >= '0' && c <= '9'))
      Some(if (v.length > 12) Saturated else v.toLong * 1000L)
    else
      httpDates.iterator
        .map(f => Try(LocalDateTime.parse(v, f).toInstant(ZoneOffset.UTC)).orElse(Try(Instant.from(f.parse(v)))).toOption)
        .collectFirst { case Some(instant) => math.max(0L, instant.toEpochMilli - wallNow) }
  }

  /** `min(30 s, 1 s * 2^(attempt-1))` for the 1-based retry number. */
  def backoffBaseMillis(attempt: Int): Long =
    if (attempt >= 6) MaxBackoffMillis else math.min(MaxBackoffMillis, 1000L << (attempt - 1))

  private[connectors] def retryAfterJitterBound: Long = RetryAfterJitter

  /** "20 s" for a whole second, "19.9 s" otherwise. */
  def secondsText(millis: Long): String =
    if (millis % 1000 == 0) s"${millis / 1000} s" else "%.1f s".formatLocal(Locale.ROOT, millis / 1000.0)
}

/** The retrying and throttling wrapper around one single-attempt issuer, built per read (so the throttle state is per
 *  read, HEL-597 D7). Every attempt goes back through `issueOnce`, so the egress guard, same-origin check and address
 *  pinning run before each one (D3). `timeLeft` is what is left of the read's time (`None`: no deadline), named `budgetName`
 *  in a refusal: a paged read's time budget, or an unpaged read's [[ReadTimeLimit]]. It is re-read after every wait and before
 *  every attempt so no request starts after the deadline (D6). */
private[connectors] final class RestRetrier(
    issueOnce: (HttpRequest, HttpRequest => Either[String, Unit], () => Option[FiniteDuration], Int => Boolean) => Future[PageOutcome],
    timing: RestRetryTiming,
    rateLimit: Option[RestRateLimit],
    budgetName: String = "paging time budget",
    budgetPassed: String = "Pagination total time budget exceeded"
)(implicit ec: ExecutionContext) {
  import RestRetry.secondsText

  private val log         = LoggerFactory.getLogger(classOf[RestApiConnectorDriver])
  private val limit       = rateLimit.getOrElse(RestRateLimit.Defaults)
  private val maxRetries  = limit.effectiveMaxRetries
  private val maxWait     = limit.effectiveMaxWaitSeconds * 1000L
  private val interval    = limit.effectiveMinIntervalMs.toLong
  private val retryable: Int => Boolean =
    code => maxRetries > 0 && (code == 429 || (code == 503 && limit.effectiveRetryOn503))
  @volatile private var lastStart = -1L

  def issue(
      request: HttpRequest,
      afterGuard: HttpRequest => Either[String, Unit],
      bodyTimeout: () => Option[FiniteDuration],
      timeLeft: () => Option[FiniteDuration]
  ): Future[Either[String, PageResponse]] = {

    def attempt(retriesDone: Int, waited: Long, retryDelay: Long): Future[Either[String, PageResponse]] = {
      val throttle = if (interval > 0 && lastStart >= 0) math.max(0L, lastStart + interval - timing.nowMillis()) else 0L
      val wait     = math.max(retryDelay, throttle)
      timeLeft() match {
        case Some(left) if left <= Duration.Zero => Future.successful(Left(budgetPassed))
        case Some(left) if throttle > retryDelay && throttle >= left.toMillis =>
          Future.successful(Left(s"Request throttle: waiting ${secondsText(throttle)} between requests is more than the ${secondsText(left.toMillis)} left in the $budgetName"))
        case _ =>
          val waiting = if (wait > 0) timing.sleep(wait.millis) else Future.unit
          waiting.flatMap { _ =>
            if (timeLeft().exists(_ <= Duration.Zero)) Future.successful(Left(budgetPassed))
            else {
              lastStart = timing.nowMillis()
              issueOnce(request, afterGuard, bodyTimeout, retryable).flatMap {
                case PageOutcome.Completed(result)          => Future.successful(result)
                case PageOutcome.Retryable(code, retryAfter) => afterRetryable(code, retryAfter, retriesDone, waited)
              }
            }
          }
      }
    }

    def afterRetryable(code: Int, retryAfter: Option[String], retriesDone: Int, waited: Long): Future[Either[String, PageResponse]] =
      if (retriesDone >= maxRetries) {
        val what  = if (code == 429) "still rate limited" else "still unavailable"
        val times = if (maxRetries == 1) "1 retry" else s"$maxRetries retries"
        Future.successful(Left(s"HTTP $code: $what after $times"))
      } else {
        val parsed = retryAfter.flatMap(RestRetry.parseRetryAfterMillis(_, timing.wallMillis()))
        if (retryAfter.isDefined && parsed.isEmpty) log.warn(s"REST source sent an unparseable Retry-After on HTTP $code; using backoff")
        val k          = retriesDone + 1
        val c          = RestRetry.backoffBaseMillis(k)
        val base       = parsed.getOrElse(c)
        val allowance  = maxWait - waited
        val budgetLeft = timeLeft().map(_.toMillis)
        val asked      = if (parsed.isDefined) "the API asked to wait" else "waiting"
        // A delta-seconds value is named as the API sent it (a saturated parse would print a number it never sent).
        val sent       = retryAfter.map(_.trim).filter(v => v.nonEmpty && v.forall(_.isDigit)).map(_ + " s")
        val throttle   = if (interval > 0 && lastStart >= 0) math.max(0L, lastStart + interval - timing.nowMillis()) else 0L
        def text(bound: String): Left[String, PageResponse] =
          if (parsed.isDefined) Left(s"HTTP $code: the API asked to wait ${sent.getOrElse(secondsText(base))}, more than the $bound")
          else Left(s"HTTP $code: waiting ${secondsText(base)} before retrying is more than the $bound")
        if (throttle > allowance)
          Future.successful(Left(s"HTTP $code: the ${secondsText(throttle)} throttle wait before retrying is more than the ${secondsText(math.max(0L, allowance))} retry wait allows"))
        else if (base > allowance) Future.successful(text(s"${secondsText(math.max(0L, allowance))} retry wait allows"))
        else if (budgetLeft.exists(base >= _)) Future.successful(text(s"${secondsText(budgetLeft.get)} left in the $budgetName"))
        else {
          val room   = math.min(allowance - base, budgetLeft.fold(Long.MaxValue)(_ - base - 1))
          val jitter = math.min(math.max(0L, room), if (parsed.isDefined) timing.jitterMillis(RestRetry.retryAfterJitterBound) else timing.jitterMillis(c / 2))
          val delay  = (if (parsed.isDefined) base else c / 2) + jitter
          log.warn(s"REST source answered HTTP $code; retry $k of $maxRetries after ${delay} ms ($asked)")
          attempt(k, waited + math.max(delay, throttle), delay)
        }
      }

    attempt(0, 0L, 0L)
  }
}
