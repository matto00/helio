package com.helio.api.http

import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.domain.util.SystemClock
import com.helio.services.ratelimit.{ClientIpLimits, IpLimitPolicy, RateLimitResult}
import org.apache.pekko.http.scaladsl.model.{AttributeKeys, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.{Directive0, Directives}

import java.net.InetAddress

/** Per-client-address limiting as Pekko directives (HEL-837 D6/D7). One instance per service. */
final class ClientIpRateLimiter(limits: ClientIpLimits) extends Directives with JsonProtocols {

  import ClientIpRateLimiter._

  /** Counts the request against `policy`; answers 429 with `Retry-After` when its address is over budget.
   *  Apply it inside the matched path and method, before the body is read. A request with no usable address passes. */
  def limit(policy: IpLimitPolicy): Directive0 =
    extractRequest.flatMap { request =>
      limits.check(policy, forwardedLines(request), peerOf(request)) match {
        case RateLimitResult.Allowed => pass
        case RateLimitResult.Exceeded(retryAfterSeconds) =>
          respondWithHeader(`Retry-After`(retryAfterSeconds)) &
            complete(StatusCodes.TooManyRequests, ErrorResponse(refusalMessage(policy, retryAfterSeconds)))
      }
    }

  /** Reports the request's chain length to the topology monitor; never refuses. */
  val observe: Directive0 =
    extractRequest.flatMap { request =>
      limits.observe(forwardedLines(request), peerOf(request))
      pass
    }

  /** HEL-2271: the network a request is counted with where a cap is not a rate (see [[ClientIpLimits.networkOf]]). */
  def addressKey(request: HttpRequest): String = limits.networkOf(forwardedLines(request), peerOf(request))

  def sweep(): Unit = limits.sweep()

  def storedKeys: Int = limits.storedKeys
}

object ClientIpRateLimiter {

  /** Never limits: the default of a spec fixture that builds one route class by hand. Production wiring passes the real one. */
  lazy val Unlimited: ClientIpRateLimiter = new ClientIpRateLimiter(ClientIpLimits.disabled(SystemClock))

  /** Every `X-Forwarded-For` header line, in order, matched by lower-case NAME and read as text. A line Pekko cannot parse
   *  (a caller's garbage entry) arrives as a `RawHeader`, so a typed lookup would silently lose the proxy's entry with it. */
  def forwardedLines(request: HttpRequest): Seq[String] =
    request.headers.filter(_.lowercaseName == "x-forwarded-for").map(_.value)

  def peerOf(request: HttpRequest): Option[InetAddress] =
    request.attribute(AttributeKeys.remoteAddress).flatMap(_.toIP).map(_.ip)

  def refusalMessage(policy: IpLimitPolicy, retryAfterSeconds: Long): String = {
    val minutes = math.max(1L, (retryAfterSeconds + 59) / 60)
    s"${policy.message} Try again in $minutes ${if (minutes == 1) "minute" else "minutes"}."
  }
}
