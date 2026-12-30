package com.helio.domain.engine

import com.helio.domain.connectors.{LargeReadGate, SnowflakeMessages}
import com.helio.domain.model.RestApiConfig
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1964: which messages are limit refusals, which of those are busy (503), and the exact curated text of the two messages that used to be
 *  a bare "Request failed" / an unclassified string. */
class SourceReadLimitClassificationSpec extends AnyWordSpec with Matchers {

  "isBusyError" should {
    "match the two busy messages, with or without a Page n: prefix" in {
      SourceReadLimits.isBusyError(LargeReadGate.BusyMessage) shouldBe true
      SourceReadLimits.isBusyError(SourceReadLimits.PerPrincipalBusyMessage) shouldBe true
      SourceReadLimits.isBusyError("Page 3: " + LargeReadGate.BusyMessage) shouldBe true
      SourceReadLimits.isBusyError("Page 12: " + SourceReadLimits.PerPrincipalBusyMessage) shouldBe true
    }

    "not match any other limit message or an upstream failure" in {
      SourceReadLimits.isBusyError(SourceReadLimits.TooManyValuesMessage) shouldBe false
      SourceReadLimits.isBusyError(SourceReadLimits.tooDenseMessage(10L, 100L)) shouldBe false
      SourceReadLimits.isBusyError("Pagination exceeded its 120 s total time budget after 3 completed pages") shouldBe false
      SourceReadLimits.isBusyError("HTTP 500") shouldBe false
      SourceReadLimits.isBusyError("Request failed") shouldBe false
    }
  }

  "isLimitError" should {
    "classify the body-too-large message, with and without a page prefix" in {
      val m = SourceReadLimits.bodyTooLargeMessage(8388608L)
      SourceReadLimits.isLimitError(m) shouldBe true
      SourceReadLimits.isLimitError("Page 2: " + m) shouldBe true
    }

    "classify the maxRequests message" in {
      val m = SourceReadLimits.maxRequestsMessage(3, 100)
      SourceReadLimits.isLimitError(m) shouldBe true
      SourceReadLimits.isLimitError("Page 3: " + m) shouldBe true
    }

    "classify a stored out-of-range maxResponseBytes" in {
      SourceReadLimits.bodyLimit(RestApiConfig(connectorId = "c", endpoint = "/e", maxResponseBytes = Some(99999999999L)), 8388608L)
        .left.toOption.exists(SourceReadLimits.isLimitError) shouldBe true
    }

    "still classify the BigQuery, Snowflake and query-source texts, which advise editing the source" in {
      val advice = Seq(
        SourceReadLimits.BigQueryTotalMessage         -> "; lower the source's row cap, or read a query or table with fewer or narrower columns",
        SourceReadLimits.BigQueryPageMessage          -> "; lower the source's row cap, or read a query or table with fewer or narrower columns",
        SnowflakeMessages.TotalMessage                -> "; lower the source's row cap, or change the query to select fewer or narrower columns",
        SnowflakeMessages.ValueMessage                -> "; change the query to select a shorter value (for example with LEFT())",
        SnowflakeMessages.ReplyMessage                -> "; lower the source's row cap, or change the query to select fewer or narrower columns",
        SnowflakeMessages.IncompleteMessage           -> "; try again, or narrow the query",
        FileSourceMessages.QueryNamesTooLongMessage   -> "lower the source's row cap, or read a query or table with fewer of them",
        FileSourceMessages.QueryTooManyColumnsMessage -> "; read a query or table with fewer fields, or lower the source's row cap"
      )
      for ((m, ending) <- advice) {
        m should endWith(ending)
        m should not include "new source"
        m should not include "root selector"
        SourceReadLimits.isLimitError(m) shouldBe true
      }
      FileSourceMessages.ofQuery(SchemaReadLimits.TooManyColumnsMessage) shouldBe FileSourceMessages.QueryTooManyColumnsMessage
      FileSourceMessages.ofQuery(SourceReadLimits.NestedNamesTooLongMessage) shouldBe FileSourceMessages.QueryNamesTooLongMessage
      FileSourceMessages.ofQuery(SourceReadLimits.FlattenSameHashMessage) shouldBe SourceReadLimits.HeaderSameHashMessage
    }

    "not classify the generic failures" in {
      SourceReadLimits.isLimitError("Request failed") shouldBe false
      SourceReadLimits.isLimitError("HTTP 404") shouldBe false
      SourceReadLimits.isLimitError("Failed to parse JSON response") shouldBe false
    }
  }

  "bodyTooLargeMessage" should {
    "name the limit in force and how to raise it when below the ceiling" in {
      SourceReadLimits.bodyTooLargeMessage(8388608L) shouldBe
        "The response body is larger than the 8388608-byte limit; raise the source's maxResponseBytes (at most 16777216) or narrow the response"
    }

    "say the limit is the ceiling when at it" in {
      SourceReadLimits.bodyTooLargeMessage(16777216L) shouldBe
        "The response body is larger than the 16777216-byte limit, which is maxResponseBytes's ceiling; narrow the response"
    }
  }

  "maxRequestsMessage" should {
    "be byte-identical to the text the paged fetch always produced" in {
      SourceReadLimits.maxRequestsMessage(3, 100) shouldBe
        "Pagination did not finish within maxRequests (3 requests) and the source has more pages; raise maxRequests (at most 100) or narrow the query"
    }
  }

  "SourceReadLimitException" should {
    "default to not busy and carry the busy flag when set" in {
      new SourceReadLimitException("x").busy shouldBe false
      new SourceReadLimitException("x", busy = true).busy shouldBe true
    }
  }
}
