package com.helio.api

import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.services.pipelines.draftpreview.DraftPreviewConfig
import com.helio.testsupport.{CorsExposeAssertions, DraftPreviewBoundFixture}
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethods, HttpRequest, StatusCodes}

import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** HEL-1990 rows 3 and 4: the draft-preview rate limit and the draft-preview busy gate answer a `429` whose `Retry-After` a
 *  cross-origin browser can read. Both go through the ASSEMBLED `ApiRoutes(...).routes` of [[DraftPreviewBoundFixture]] (the busy
 *  gate over a bound server, as `DraftPreviewAbortSpec` does, because one request must be held open) with an allowed `Origin`. */
class ApiRoutesCorsExposeDraftPreviewSpec extends DraftPreviewBoundFixture with CorsExposeAssertions {

  // Budget 4 per window, one in-flight slot per principal: row 3 uses user C (5th request refused), row 4 user A (2 requests).
  override protected def draftPreviewConfig: DraftPreviewConfig = DraftPreviewConfig(requestsPerWindow = 4, maxInFlight = 2, maxInFlightPerPrincipal = 1)

  private val draft = draftBody(
    Vector(rootOf("r", jobj("a" -> intCell(1)))),
    Vector(limitStep("a", 9), limitStep("b", 9, Some("a")))
  )

  "the draft-preview rate limit (row 3)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read, at exactly its own budget + 1" in {
      val seed = seedPipeline()
      var sent = 0
      var refused = false
      while (!refused && sent < 8) {
        sent += 1
        withOrigin(previewRequest(seed, userC, draft.compactPrint)) ~> routes ~> check {
          if (status == StatusCodes.TooManyRequests) {
            refused = true
            assertReadableRefusal(response, StatusCodes.TooManyRequests, responseAs[String], Some("Draft preview rate limit exceeded"))
          }
        }
      }
      sent shouldBe 5
    }
  }

  "the draft-preview busy gate (row 4)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read while the principal's only slot is held" in {
      val seed = seedPipeline()
      evaluated.set(0); holdUntilCancelled = false
      val latch = new CountDownLatch(1)
      holdLatch = Some(latch); holding.set(new CountDownLatch(1))
      val first = post(seed, userA, draft)
      try {
        holding.get.await(10, TimeUnit.SECONDS) shouldBe true
        val request = HttpRequest(HttpMethods.POST, url(seed), entity = HttpEntity(ContentTypes.`application/json`, draft.compactPrint))
          .addHeader(originHeader)
          .addHeader(Cookie(SessionCookies.Name -> tokenOf(userA)))
          .addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
        val second = Await.result(Http().singleRequest(request), 10.seconds)
        val body   = Await.result(second.entity.toStrict(5.seconds), 5.seconds).data.utf8String
        assertReadableRefusal(second, StatusCodes.TooManyRequests, body, Some("Draft preview busy"))
      } finally {
        latch.countDown(); holdLatch = None
        Await.result(first, 10.seconds).discardEntityBytes()
      }
    }
  }
}
