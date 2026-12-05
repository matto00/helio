package com.helio.services

import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1964 D3: the one mapping from a source-read refusal to a service error. */
class SourceReadRefusalSpec extends AnyWordSpec with Matchers {

  private val body = SourceReadLimits.bodyTooLargeMessage(8388608L)

  "fromConnectorError" should {
    "map a config or data limit to 422 with the message unchanged" in {
      SourceReadRefusal.fromConnectorError(body) shouldBe Some(ServiceError.UnprocessableEntity(body))
      SourceReadRefusal.fromConnectorError("Page 2: " + body) shouldBe Some(ServiceError.UnprocessableEntity("Page 2: " + body))
    }

    "map either busy message to 503 with the retry-after" in {
      SourceReadRefusal.fromConnectorError(LargeReadGate.BusyMessage) shouldBe
        Some(ServiceError.ServiceUnavailable(LargeReadGate.BusyMessage, SourceReadLimits.BusyRetryAfterSeconds))
      SourceReadRefusal.fromConnectorError(SourceReadLimits.PerPrincipalBusyMessage) shouldBe
        Some(ServiceError.ServiceUnavailable(SourceReadLimits.PerPrincipalBusyMessage, SourceReadLimits.BusyRetryAfterSeconds))
    }

    "leave an upstream failure to the caller" in {
      SourceReadRefusal.fromConnectorError("HTTP 500") shouldBe None
    }
  }

  "connectorFailure" should {
    "keep 502 for an upstream failure and use the limit mapping otherwise" in {
      SourceReadRefusal.connectorFailure("HTTP 500") shouldBe ServiceError.BadGateway("HTTP 500")
      SourceReadRefusal.connectorFailure(body) shouldBe ServiceError.UnprocessableEntity(body)
      SourceReadRefusal.connectorFailure(LargeReadGate.BusyMessage) shouldBe a[ServiceError.ServiceUnavailable]
    }
  }

  "fromThrowable" should {
    "map a limit exception by its busy flag, using the given message" in {
      SourceReadRefusal.fromThrowable(new SourceReadLimitException("m"), "named m") shouldBe Some(ServiceError.UnprocessableEntity("named m"))
      SourceReadRefusal.fromThrowable(new SourceReadLimitException("m", busy = true), "named m") shouldBe
        Some(ServiceError.ServiceUnavailable("named m", SourceReadLimits.BusyRetryAfterSeconds))
    }

    "find a limit exception on the cause chain" in {
      val wrapped = new RuntimeException("outer", new RuntimeException("mid", new SourceReadLimitException("m", busy = true)))
      SourceReadRefusal.fromThrowable(wrapped, "msg") shouldBe Some(ServiceError.ServiceUnavailable("msg", SourceReadLimits.BusyRetryAfterSeconds))
    }

    "return None for anything else" in {
      SourceReadRefusal.fromThrowable(new IllegalArgumentException("x"), "x") shouldBe None
    }
  }
}
