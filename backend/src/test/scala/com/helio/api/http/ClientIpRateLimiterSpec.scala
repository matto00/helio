package com.helio.api.http

import com.helio.api._
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.auth.UserSessionRepository
import com.helio.services.ratelimit.{ClientIpLimits, ClientIpSource, InMemoryRateLimiter, IpLimitPolicy}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{CapturingLog, MutableClock}
import org.apache.pekko.http.scaladsl.model.{AttributeKeys, HttpRequest, RemoteAddress, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import scala.concurrent.Future

/** HEL-837 (D2 T1, T2, T6, T9, T10; D3; D6): the per-address directive as the routes use it. */
class ClientIpRateLimiterSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols {

  private val Policy = IpLimitPolicy("test", limit = 2, windowSeconds = 900, "Too many test attempts from your network.")

  private def limiterFor(source: ClientIpSource, log: CapturingLog = new CapturingLog): ClientIpRateLimiter =
    new ClientIpRateLimiter(new ClientIpLimits(source, new MutableClock, log))

  private def routeFor(l: ClientIpRateLimiter): Route =
    l.observe { l.limit(Policy) { complete(StatusCodes.OK, "ok") } }

  private def xff(req: HttpRequest, values: String*): HttpRequest = req.withHeaders(values.map(RawHeader("X-Forwarded-For", _)))

  private def peerRequest(address: String): HttpRequest =
    Get("/").addAttribute(AttributeKeys.remoteAddress, RemoteAddress(InetAddress.getByName(address), Some(40000)))

  private def statuses(route: Route, requests: Seq[HttpRequest]) = requests.map(r => r ~> route ~> check(status))

  "forwarded mode" should {
    "refuse the third request with 429, Retry-After and a message stating the wait" in {
      val route = routeFor(limiterFor(ClientIpSource.Forwarded(1)))
      val req   = xff(Get("/"), "203.0.113.7")
      statuses(route, Seq(req, req)) shouldBe Seq(StatusCodes.OK, StatusCodes.OK)
      req ~> route ~> check {
        status shouldBe StatusCodes.TooManyRequests
        header("Retry-After").map(_.value.toLong).get should be >= 1L
        responseAs[ErrorResponse].message should (include("Too many test attempts from your network.") and include("minute"))
      }
    }
    "T1 count one bucket whatever the caller sets in other entries and headers" in {
      val route = routeFor(limiterFor(ClientIpSource.Forwarded(1)))
      val reqs = Seq(
        xff(Get("/"), "1.1.1.1, 203.0.113.7").addHeader(RawHeader("X-Real-Ip", "5.5.5.5")),
        xff(Get("/"), "2.2.2.2, 203.0.113.7").addHeader(RawHeader("Remote-Address", "6.6.6.6")),
        xff(Get("/"), "3.3.3.3, 203.0.113.7").addHeader(RawHeader("Forwarded", "for=7.7.7.7"))
      )
      statuses(route, reqs) shouldBe Seq(StatusCodes.OK, StatusCodes.OK, StatusCodes.TooManyRequests)
    }
    "T2 take the trusted entry from the last of several header lines" in {
      val route = routeFor(limiterFor(ClientIpSource.Forwarded(1)))
      val reqs  = Seq("1.1.1.1", "2.2.2.2", "3.3.3.3").map(c => xff(Get("/"), c, "203.0.113.7"))
      statuses(route, reqs) shouldBe Seq(StatusCodes.OK, StatusCodes.OK, StatusCodes.TooManyRequests)
    }
    "keep two clients apart" in {
      val route = routeFor(limiterFor(ClientIpSource.Forwarded(1)))
      val a     = xff(Get("/"), "203.0.113.7")
      val b     = xff(Get("/"), "203.0.113.8")
      statuses(route, Seq(a, a, a, b)) shouldBe Seq(StatusCodes.OK, StatusCodes.OK, StatusCodes.TooManyRequests, StatusCodes.OK)
    }
    "T6 never limit, and report the fault, when the chain is shorter than N" in {
      val log   = new CapturingLog
      val route = routeFor(limiterFor(ClientIpSource.Forwarded(2), log))
      val reqs  = Seq.fill(5)(xff(Get("/"), "1.1.1.1")) ++ Seq.fill(5)(Get("/"))
      statuses(route, reqs).distinct shouldBe Seq(StatusCodes.OK)
      log.at("ERROR") should not be empty
    }
  }

  "peer mode" should {
    "limit a public TCP peer and ignore headers" in {
      val route = routeFor(limiterFor(ClientIpSource.Peer))
      val reqs  = Seq("1.1.1.1", "2.2.2.2", "3.3.3.3").map(h => xff(peerRequest("203.0.113.5"), h))
      statuses(route, reqs) shouldBe Seq(StatusCodes.OK, StatusCodes.OK, StatusCodes.TooManyRequests)
    }
    "never limit a loopback or private peer, nor a request with no peer attribute" in {
      val log   = new CapturingLog
      val route = routeFor(limiterFor(ClientIpSource.Peer, log))
      val reqs  = Seq("127.0.0.1", "10.0.0.8", "172.17.0.1").flatMap(p => Seq.fill(5)(peerRequest(p))) ++ Seq.fill(5)(Get("/"))
      statuses(route, reqs).distinct shouldBe Seq(StatusCodes.OK)
      log.lines shouldBe empty
    }
  }

  "a disabled source" should {
    "never limit" in {
      val route = routeFor(limiterFor(ClientIpSource.Disabled))
      statuses(route, Seq.fill(6)(xff(peerRequest("203.0.113.5"), "203.0.113.7"))).distinct shouldBe Seq(StatusCodes.OK)
    }
  }

  "the sign-in style limit" should {
    "T9 apply whether or not the request carries a valid session cookie" in {
      val route = routeFor(limiterFor(ClientIpSource.Forwarded(1)))
      val req   = xff(Get("/"), "203.0.113.7").addHeader(Cookie(SessionCookies.Name -> "valid"))
      statuses(route, Seq(req, req, req)) shouldBe Seq(StatusCodes.OK, StatusCodes.OK, StatusCodes.TooManyRequests)
    }
  }

  "the general directive handing credential-less requests to the anonymous budget" should {
    val user = AuthenticatedUser(UserId("user-a"))
    def sessions(failing: Boolean): UserSessionRepository = new UserSessionRepository {
      override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
        if (failing) Future.failed(new RuntimeException("db down"))
        else Future.successful(if (token == "valid") Some(user) else None)
    }
    def general(l: ClientIpRateLimiter, repo: UserSessionRepository, exempt: Boolean = false): Route = {
      val directive = new RateLimitDirective(
        new InMemoryRateLimiter(),
        repo,
        None,
        1000,
        60,
        credentialless = l.limit(Policy.copy(name = "anonymous"))
      )
      directive.rateLimit(exempt = _ => exempt) { complete(StatusCodes.OK, "ok") }
    }
    def asClient(cookie: Option[String]): HttpRequest =
      cookie.fold(xff(Get("/"), "203.0.113.7"))(c => xff(Get("/"), "203.0.113.7").addHeader(Cookie(SessionCookies.Name -> c)))

    "limit a request with no credential and one whose credential does not resolve" in {
      val route = general(limiterFor(ClientIpSource.Forwarded(1)), sessions(failing = false))
      statuses(route, Seq(asClient(None), asClient(Some("stale")), asClient(None))) shouldBe
        Seq(StatusCodes.OK, StatusCodes.OK, StatusCodes.TooManyRequests)
    }
    "T10 never refuse a request whose credential resolves, even from an exhausted address" in {
      val route = general(limiterFor(ClientIpSource.Forwarded(1)), sessions(failing = false))
      statuses(route, Seq.fill(3)(asClient(None))).last shouldBe StatusCodes.TooManyRequests
      statuses(route, Seq.fill(5)(asClient(Some("valid")))).distinct shouldBe Seq(StatusCodes.OK)
    }
    "T10 not refuse a request whose credential lookup fails" in {
      val route = general(limiterFor(ClientIpSource.Forwarded(1)), sessions(failing = true))
      statuses(route, Seq.fill(6)(asClient(Some("any")))).distinct shouldBe Seq(StatusCodes.OK)
    }
    "count an exempt request that carries no credential" in {
      val route = general(limiterFor(ClientIpSource.Forwarded(1)), sessions(failing = false), exempt = true)
      statuses(route, Seq.fill(3)(asClient(None))) shouldBe Seq(StatusCodes.OK, StatusCodes.OK, StatusCodes.TooManyRequests)
    }
    "not count an exempt request whose credential resolves" in {
      val route = general(limiterFor(ClientIpSource.Forwarded(1)), sessions(failing = false), exempt = true)
      statuses(route, Seq.fill(6)(asClient(Some("valid")))).distinct shouldBe Seq(StatusCodes.OK)
    }
  }
}
