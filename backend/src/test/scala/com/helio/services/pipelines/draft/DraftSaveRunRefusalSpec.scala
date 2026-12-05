package com.helio.services.pipelines.draft

import com.helio.api.protocols.pipelines.DraftRunNotStarted
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1964 D5a: the `run` outcome of a draft save whose run is refused. A busy source read is `503` with the retry-after (it was the `500` default arm);
 *  a limit refusal stays `422`; the guard's `429` is unchanged. The save has committed in every case. */
class DraftSaveRunRefusalSpec extends AnyWordSpec with Matchers {

  "DraftSaveService.runRefusal" should {
    "answer a busy source read with code 503 and its retryAfterSeconds" in {
      DraftSaveService.runRefusal(ServiceError.ServiceUnavailable("busy", 10L)) shouldBe DraftRunNotStarted(503, Some(10L), "busy")
    }

    "answer a source limit refusal with code 422 and no retryAfterSeconds" in {
      DraftSaveService.runRefusal(ServiceError.UnprocessableEntity("too big")) shouldBe DraftRunNotStarted(422, None, "too big")
    }

    "keep the run guard's 429 with its retryAfterSeconds" in {
      DraftSaveService.runRefusal(ServiceError.TooManyRequests(15L, "cap")) shouldBe DraftRunNotStarted(429, Some(15L), "cap")
    }
  }
}
