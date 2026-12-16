package com.helio.api.http

import com.helio.api._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, OAuth2BearerToken}
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.domain.model.{ApiTokenId, AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, UserSessionRepository}
import com.helio.services.auth.ApiTokenService
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future}

/** HEL-1577: a credential lookup that FAILS (a database error) is not an invalid credential. It answers `503` and never
 *  runs the route, so the web client does not sign the user out and helio-mcp does not read a revoked token. An unknown
 *  credential stays `401`. */
class AuthDirectivesFailedLookupSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols {

  private val sessionToken = "a-session-token"
  private val patToken     = "helio_pat_" + "c" * 64
  private val scopedToken  = "helio_pat_" + "d" * 64
  private val user         = AuthenticatedUser(UserId("some-user"))

  private val failingSessions: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.failed(new RuntimeException("connection refused to db-host secret-detail"))
  }

  private val okSessions: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(None)
  }

  private val failingTokens: ApiTokenRepository = new ApiTokenRepository(null)(ExecutionContext.global) {
    override def findUserByTokenHash(hash: String): Future[Option[(AuthenticatedUser, ApiTokenId)]] =
      Future.failed(new RuntimeException("connection refused"))
    override def findPrincipalByTokenHash(hash: String) =
      Future.failed(new RuntimeException("connection refused"))
    override def touchLastUsed(hash: String): Future[Unit] = Future.successful(())
  }

  /** The scope lookup fails once, then the user lookup succeeds: the old code read the failure as "not scoped". */
  private val flakyScopeTokens: ApiTokenRepository = new ApiTokenRepository(null)(ExecutionContext.global) {
    private val calls = new AtomicInteger(0)
    override def findPrincipalByTokenHash(hash: String) =
      if (calls.getAndIncrement() == 0) Future.failed(new RuntimeException("blip"))
      else Future.successful(Some((user, ApiTokenId("t"), Some(Set("p1")))))
    override def findUserByTokenHash(hash: String): Future[Option[(AuthenticatedUser, ApiTokenId)]] =
      Future.successful(Some((user, ApiTokenId("t"))))
    override def touchLastUsed(hash: String): Future[Unit] = Future.successful(())
  }

  private def ran = complete(StatusCodes.OK, "ROUTE RAN")

  private val cookie = Cookie(SessionCookies.Name -> sessionToken)
  private val bearer = Authorization(OAuth2BearerToken(patToken))

  "a failed session lookup" should {
    val d = new AuthDirectives(failingSessions, Some(failingTokens))

    "answer 503 from authenticate, without running the route or leaking the cause" in {
      Get("/").withHeaders(cookie) ~> d.authenticate(_ => ran) ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        responseAs[String] should not include "ROUTE RAN"
        responseAs[String] should not include "secret-detail"
      }
    }

    "answer 503 from optionalAuthenticate" in {
      Get("/").withHeaders(cookie) ~> d.optionalAuthenticate(_ => ran) ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
      }
    }

    "answer 503 from completionIdentity" in {
      Get("/").withHeaders(cookie) ~> d.completionIdentity(_ => ran) ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
      }
    }
  }

  "a failed token lookup" should {
    val d = new AuthDirectives(okSessions, Some(failingTokens))

    "answer 503, not 401, from authenticate" in {
      Get("/").withHeaders(bearer) ~> d.authenticate(_ => ran) ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
      }
    }
  }

  "an unknown session" should {
    "still answer 401" in {
      val d = new AuthDirectives(okSessions, Some(failingTokens))
      Get("/").withHeaders(cookie) ~> d.authenticate(_ => ran) ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }
  }

  "a failed scope lookup" should {
    "answer 503 and never give the next request unconfined access" in {
      val d = new AuthDirectives(okSessions, Some(flakyScopeTokens))
      val route = d.confineScopedToken(_ => d.authenticate(_ => ran))
      Get("/dashboards").withHeaders(Authorization(OAuth2BearerToken(scopedToken))) ~> route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        responseAs[String] should not include "ROUTE RAN"
      }
    }
  }

  "the shared sha256 helper" should {
    "be reachable (guards against a renamed API making this spec vacuous)" in {
      ApiTokenService.sha256Hex(patToken) should have length 64
    }
  }
}
