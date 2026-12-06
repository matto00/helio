package com.helio.api

import com.helio.domain.util.Clock
import com.helio.services.auth.LoginThrottleConfig
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.testsupport.CorsExposeApiBase
import org.apache.pekko.http.scaladsl.model.{ContentType, HttpEntity, HttpMethods, HttpRequest, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString

import java.time.Instant
import java.util.concurrent.TimeoutException
import scala.collection.mutable.ListBuffer
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future, Promise}

/** HEL-1990: the refusals that leave a service or a gate as a `ServiceError`/directive answer (login lockout, CSV upload gate,
 *  propose-time source-fetch budget) carry a `Retry-After` a cross-origin browser can read. Every test drives the ASSEMBLED
 *  `ApiRoutes(...).routes` tree with an allowed `Origin`, on its own instance. */
class ApiRoutesCorsExposeServiceRefusalsSpec extends CorsExposeApiBase {

  "the login lockout (row 10)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read once the email is locked" in {
      val fixed = new Clock { def now(): Instant = Instant.parse("2026-12-05T12:00:00Z") }
      val route = newRoutes(loginConfig = LoginThrottleConfig(maxFailures = 2, windowSeconds = 900L, lockoutSeconds = 900L), loginClock = fixed)
      val login = """{"email":"nobody-cors@helio.test","password":"wrong-password"}"""
      var sent  = 0
      var last: Option[(HttpResponse, String)] = None
      while (last.isEmpty && sent < 6) {
        sent += 1
        asUser(userA, HttpMethods.POST, "/api/auth/login", Some(login)) ~> route ~> check {
          if (status == StatusCodes.TooManyRequests) last = Some((response, responseAs[String]))
          else status should not be StatusCodes.OK
        }
      }
      info(s"429 at request $sent")
      last should not be empty
      assertReadableRefusal(last.get._1, StatusCodes.TooManyRequests, last.get._2, Some("Too many sign-in attempts. Try again in 15 minutes."))
    }
  }

  "the CSV upload gate (row 11)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read when every upload permit is held by an unfinished multipart body" in {
      // No constructor seam and no accessor for the gate (CSV_UPLOAD_MAX_CONCURRENT, default 2), so permits are held the way a real
      // client holds them: multipart bodies that never complete, sent asynchronously through the assembled tree. The permit is
      // taken before the body is touched, so a held request answers nothing until its body ends.
      val route                        = newRoutes()
      val multipart                    = ContentType.parse("multipart/form-data; boundary=b").toOption.get
      val release                      = Promise[Unit]()
      val inFlight                     = ListBuffer.empty[Future[HttpResponse]]
      def held(): HttpRequest = {
        val body = Source.future(release.future.map(_ => ByteString.empty)).filter(_.nonEmpty)
        asUser(userA, HttpMethods.POST, "/api/data-sources/infer").withEntity(HttpEntity.Chunked.fromData(multipart, body))
      }
      try {
        var refused: Option[(HttpResponse, String)] = None
        var opened = 0
        while (refused.isEmpty && opened < 8) {
          opened += 1
          val f = Route.toFunction(route)(system)(held())
          try {
            val resp = Await.result(f, 500.millis)
            val body = Await.result(resp.entity.toStrict(5.seconds), 5.seconds).data.utf8String
            refused = Some((resp, body))
          } catch { case _: TimeoutException => inFlight += f }
        }
        info(s"429 at upload $opened")
        refused should not be empty
        assertReadableRefusal(refused.get._1, StatusCodes.TooManyRequests, refused.get._2, Some("Too many CSV uploads are in progress"))
      } finally {
        release.success(())
        inFlight.foreach(f => try Await.ready(f, 10.seconds) catch { case _: Throwable => () })
      }
    }
  }

  "the propose-time source-fetch budget (row 12)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read once the inline rest fetch budget is used up" in {
      // POST /api/pipelines/validate-proposal charges SourceFetchBudget once per inline rest root; the budget is 1 per window.
      val route = newRoutes(guardConfig = PipelineRunGuardConfig.fromEnv().copy(sourceFetchRateLimitPerWindow = 1))
      val proposal =
        """{"pipelineName":"V","roots":[{"type":"rest_api","name":"R","config":{"url":"http://example.invalid/data"}}],
          |"steps":[],"outputs":[{"kind":"table","name":"O"}]}""".stripMargin
      asUser(userB, HttpMethods.POST, "/api/pipelines/validate-proposal", Some(proposal)) ~> route ~> check {
        status should not be StatusCodes.TooManyRequests
      }
      asUser(userB, HttpMethods.POST, "/api/pipelines/validate-proposal", Some(proposal)) ~> route ~> check {
        assertReadableRefusal(response, StatusCodes.TooManyRequests, responseAs[String], Some("Source fetch rate limit exceeded"))
      }
    }
  }
}
