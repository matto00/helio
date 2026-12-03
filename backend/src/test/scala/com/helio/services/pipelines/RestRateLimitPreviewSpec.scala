package com.helio.services.pipelines

import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-597 D2: a step preview and a real run read the REST source through the engine, so both retry a `429` (accepted,
 *  disclosed trade-off); the request count is pinned so the behaviour cannot drift unnoticed. */
class RestRateLimitPreviewSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val link = """{"style":"link"}"""

  "a step preview of a rate-limited source" should {
    "retry the 429 once and return the rows, sending exactly two requests" in {
      log.clear(); limitedHits.set(0); retryClock.reset()
      val (pid, _) = seed("/ratelimited", link)
      await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe a[Right[_, _]]
      requestsTo("/ratelimited") should have size 2
      retryClock.sleeps shouldBe Vector(1000L)
    }
  }

  "a real run of a rate-limited source" should {
    "retry the 429 once and succeed" in {
      log.clear(); limitedHits.set(0); retryClock.reset()
      val (pid, _) = seed("/ratelimited", link)
      run(pid).rowCount shouldBe 2
      requestsTo("/ratelimited") should have size 2
    }
  }
}
