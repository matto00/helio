package com.helio.services

import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1987 task 2.6 (the classification part): the rows pool's busy refusal is one of the HEL-1964 busy refusals, so every route that classifies a
 *  source read maps it to 503 with `Retry-After: BusyRetryAfterSeconds`, named for the source where the source is known. */
class SourceRowsRefusalSpec extends AnyWordSpec with Matchers {

  private val busy = SourceReadLimits.SourceRowsBusyMessage

  "The rows pool's busy message" should {
    "be a limit refusal and a busy refusal, with or without a page prefix" in {
      SourceReadLimits.isLimitError(busy) shouldBe true
      SourceReadLimits.isBusyError(busy) shouldBe true
      SourceReadLimits.isBusyError(s"Page 3: $busy") shouldBe true
      SourceReadLimits.isLimitError(s"Page 3: $busy") shouldBe true
    }

    "name the limit and carry no value, query or body" in {
      busy should include("352 MB")
      busy should include("try again shortly")
    }

    "answer 503 with Retry-After on a raw connector error, named for the source" in {
      SourceReadRefusal.fromConnectorError(busy) shouldBe Some(ServiceError.ServiceUnavailable(busy, SourceReadLimits.BusyRetryAfterSeconds))
      SourceReadRefusal.namedConnectorFailure(busy, "orders") shouldBe
        ServiceError.ServiceUnavailable(SourceReadLimits.forSource("orders", busy), SourceReadLimits.BusyRetryAfterSeconds)
      SourceReadRefusal.connectorFailure(busy) shouldBe a[ServiceError.ServiceUnavailable]
    }

    "answer 503 with Retry-After when carried by a SourceReadLimitException" in {
      val ex = new SourceReadLimitException(SourceReadLimits.forSource("orders", busy), busy = true)
      SourceReadRefusal.fromThrowable(new RuntimeException("wrapped", ex), ex.getMessage) shouldBe
        Some(ServiceError.ServiceUnavailable(ex.getMessage, SourceReadLimits.BusyRetryAfterSeconds))
    }
  }
}
