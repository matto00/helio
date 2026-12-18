package com.helio.domain.connectors

import com.helio.domain.model.{Connector, ConnectorId, RestApiConfig, UserId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import java.util.UUID

/** HEL-1717 task 4.5, D5. A GUARD, not a red test: the existing `ConnectionTestFailure` redaction already hides every request header
 *  value of 4 or more characters, custom connector headers included, so a token someone pastes into a custom header is `[redacted]`
 *  when an error body echoes it. Failable by mutation: making `secretsOf` skip header values turns it red (checked by hand, see the
 *  change's evidence note). The request is composed by the real `RestRequestComposer`, so the header is the one that goes out. */
class ConnectionTestCustomHeaderRedactionSpec extends AnyWordSpec with Matchers {

  private val pastedToken = "pasted-token-9f8e7d6c"

  private val connector = Connector(
    id = ConnectorId(UUID.randomUUID().toString), ownerId = UserId(UUID.randomUUID().toString), name = "c", kind = "rest_api",
    baseUrl = "https://api.example.invalid", config = s"""{"authType":"none","defaultHeaders":{"X-Custom":"$pastedToken"}}""",
    credentialId = None, createdAt = Instant.now(), updatedAt = Instant.now()
  )

  private val request =
    RestRequestComposer.composeRequest(RestApiConfig(connectorId = "c", endpoint = "/x"), connector, "") match {
      case Right(r) => r
      case Left(e)  => fail(s"expected a request, got Left($e)")
    }

  "a custom connector header value echoed back by a failing connection test" should {
    "be [redacted] in redact()" in {
      request.headers.map(_.value) should contain(pastedToken)
      val shown = ConnectionTestFailure.redact(s"""{"error":"bad header X-Custom: $pastedToken"}""", request)
      shown should not include pastedToken
      shown should include("[redacted]")
    }

    "be [redacted] in the log excerpt" in {
      val shown = ConnectionTestFailure.excerpt(s"upstream said: $pastedToken is not allowed", cut = false, request)
      shown should not include pastedToken
      shown should include("[redacted]")
    }
  }
}
