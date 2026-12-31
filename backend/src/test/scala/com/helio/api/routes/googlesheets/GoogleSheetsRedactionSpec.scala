package com.helio.api.routes.googlesheets

import ch.qos.logback.classic.{Level, Logger => LogbackLogger}
import ch.qos.logback.classic.spi.{ILoggingEvent, ThrowableProxyUtil}
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.model.UserId
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenProvider, GoogleTokenGrant}
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.{Logger => Slf4jLogger, LoggerFactory}

import java.time.Instant
import scala.collection.mutable.ListBuffer
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** HEL-492 task 5.6: no stub token value in any response body, header or captured log line, across the whole flow. */
class GoogleSheetsRedactionSpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override def beforeEach(): Unit = cleanDb()

  private val tokens = Seq(StubGoogleTokenClient.AccessToken1, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken2, "rotated-refresh-secret")

  /** Headers and body of the response of the enclosing `check`. */
  private def render(r: HttpResponse): String =
    r.headers.map(h => s"${h.name}: ${h.value}").mkString("\n") + "\n" + responseAs[String]

  "The whole connect, status, refresh, failure and disconnect flow" should {
    "never put a token in a response body, a header or a log line" in {
      val root     = LoggerFactory.getLogger(Slf4jLogger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      val appender = new ListAppender[ILoggingEvent]()
      val oldLevel = root.getLevel
      root.setLevel(Level.DEBUG)
      appender.start()
      root.addAppender(appender)
      val seen = ListBuffer.empty[String]
      try {
        val q = startFlow()
        Post("/api/google-sheets/oauth/start").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check { seen += render(response) }
        Get(callbackPath(q("state"))).addHeader(sessionCookie(sessionA)) ~> routes ~> check { seen += render(response) }
        Get("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)) ~> routes ~> check { seen += render(response) }

        // A refresh that rotates the refresh token, then one Google fails with a token-bearing body.
        val provider = new GoogleSheetsTokenProvider(grantRepo, credentialRepo, stub, clock)(typedSystem.executionContext)
        clock.set(Instant.parse("2026-12-18T14:00:00Z"))
        stub.onRefresh = _ => Future.successful(GoogleTokenGrant(StubGoogleTokenClient.AccessToken2, Some("rotated-refresh-secret"), 3600L, "x"))
        await(provider.accessTokenFor(UserId(userIdA))) shouldBe Right(StubGoogleTokenClient.AccessToken2)
        clock.set(Instant.parse("2026-12-18T16:00:00Z"))
        stub.onRefresh = _ => Future.failed(new RuntimeException("Google said: " + StubGoogleTokenClient.AccessToken1))
        await(provider.accessTokenFor(UserId(userIdA))).isLeft shouldBe true

        Delete("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check { seen += render(response) }

        // HEL-2331: a disconnect Google does not confirm, the one answer of this route with a body.
        await(grantRepo.storeGrant(
          UserId(userIdA), StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now(), GoogleSheetsScopes.Readonly))
        stub.onRevoke = _ => Future.successful(false)
        Delete("/api/google-sheets/oauth").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
          responseAs[String] should include("endedAtGoogle")
          seen += render(response)
        }
      } finally {
        root.detachAppender(appender)
        root.setLevel(oldLevel)
        appender.stop()
      }
      val logs = appender.list.asScala.map { e =>
        e.getFormattedMessage + Option(e.getThrowableProxy).map(ThrowableProxyUtil.asString).getOrElse("")
      }
      // Bodies and headers are compared against every token the stub ever hands out.
      for (t <- tokens; s <- seen) s should not include t
      // The failing refresh deliberately carried a token inside an exception message, so that one value is
      // exempt from the log check only if no code path logs a raw exception message: it must not appear either.
      for (t <- tokens; l <- logs) l should not include t
    }
  }
}
