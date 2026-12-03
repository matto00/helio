package com.helio.api.protocols.pipelines

import com.helio.api.protocols.sources.RestApiConfigPayload
import com.helio.domain.model.QueryParams
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-829 tasks.md 1.4 — round-trip JSON coverage for the two new,
 *  proposal-only types (design.md Decision 2), and `ProposalRestApiConfig.
 *  toRestApiConfigPayload`'s field-mapping adapter. */
class ProposalRestApiConfigSpec extends AnyWordSpec with Matchers with PipelineProposalProtocol {

  private val draft = NewConnectorDraft(
    name                   = "Stripe",
    baseUrl                = "https://api.stripe.com",
    authType               = "api_key",
    apiKeyName             = Some("Authorization"),
    apiKeyPlacement        = Some("header"),
    retrievalInstructions  = "Generate an API key at https://dashboard.stripe.com/apikeys"
  )

  "NewConnectorDraft round-trip" should {
    "preserve every field through write/read" in {
      draft.toJson.convertTo[NewConnectorDraft] shouldBe draft
    }

    "tolerate absent optional fields" in {
      val minimal = NewConnectorDraft("X", "https://x.example.com", "none", None, None, "No key required")
      minimal.toJson.convertTo[NewConnectorDraft] shouldBe minimal
    }
  }

  "ProposalRestApiConfig round-trip" should {
    "preserve a connectorId-only config" in {
      val cfg = ProposalRestApiConfig(connectorId = Some("conn-1"), endpoint = Some("/signups"), method = Some("GET"))
      cfg.toJson.convertTo[ProposalRestApiConfig] shouldBe cfg
    }

    "preserve a url-only (legacy) config" in {
      val cfg = ProposalRestApiConfig(url = Some("https://api.example.com/signups"))
      cfg.toJson.convertTo[ProposalRestApiConfig] shouldBe cfg
    }

    "preserve a newConnector draft config" in {
      val cfg = ProposalRestApiConfig(newConnector = Some(draft), endpoint = Some("/v1/charges"))
      cfg.toJson.convertTo[ProposalRestApiConfig] shouldBe cfg
    }

    "never serialize an 'auth' key — the type has no such field (design.md Decision 2)" in {
      val cfg = ProposalRestApiConfig(connectorId = Some("conn-1"))
      cfg.toJson.asJsObject.fields.keySet should not contain "auth"
    }
  }

  "ProposalRestApiConfig.toRestApiConfigPayload" should {
    "map every shared field onto RestApiConfigPayload for the connectorId-only case" in {
      val cfg = ProposalRestApiConfig(
        connectorId     = Some("conn-1"),
        endpoint        = Some("/signups"),
        method          = Some("GET"),
        queryParams     = Some(QueryParams(Vector("limit" -> "10"))),
        headers         = Some(Map("X-Custom" -> "1")),
        body            = Some("{}"),
        bodyContentType = Some("application/json"),
        rootSelector    = Some("$.data"),
        parameters      = Some(Map("p" -> "v"))
      )

      ProposalRestApiConfig.toRestApiConfigPayload(cfg) shouldBe RestApiConfigPayload(
        connectorId     = Some("conn-1"),
        url             = None,
        endpoint        = Some("/signups"),
        method          = Some("GET"),
        queryParams     = Some(QueryParams(Vector("limit" -> "10"))),
        headers         = Some(Map("X-Custom" -> "1")),
        body            = Some("{}"),
        bodyContentType = Some("application/json"),
        rootSelector    = Some("$.data"),
        auth            = None,
        parameters      = Some(Map("p" -> "v"))
      )
    }

    "map every shared field onto RestApiConfigPayload for the legacy url-only case" in {
      val cfg = ProposalRestApiConfig(url = Some("https://api.example.com/signups"), method = Some("POST"))

      ProposalRestApiConfig.toRestApiConfigPayload(cfg) shouldBe RestApiConfigPayload(
        connectorId = None,
        url         = Some("https://api.example.com/signups"),
        method      = Some("POST")
      )
    }
  }

  // HEL-1900: written against the wire JSON a client sends, so the test fails on behaviour (the dropped key), not on a missing field.
  private val pagingJson = """{"style":"page","pageSize":2,"maxRequests":7}""".parseJson

  private val pagedRoot =
    s"""{"type":"rest_api","name":"Paged","config":{"url":"https://api.example.com/items","pagination":$pagingJson}}""".parseJson

  "A proposal REST root carrying pagination (HEL-1900)" should {
    "keep the identical pagination JsValue through toRestApiConfigPayload" in {
      val src = pagedRoot.convertTo[PipelineProposalSource]
      ProposalRestApiConfig.toRestApiConfigPayload(src.restConfig.get).pagination shouldBe Some(pagingJson)
    }

    "keep pagination when the proposal source is re-serialised" in {
      val again = pagedRoot.convertTo[PipelineProposalSource].toJson
      again.asJsObject.fields("config").asJsObject.fields.get("pagination") shouldBe Some(pagingJson)
    }

    "carry no pagination key when none was sent" in {
      val src = """{"type":"rest_api","config":{"url":"https://api.example.com/items"}}""".parseJson.convertTo[PipelineProposalSource]
      ProposalRestApiConfig.toRestApiConfigPayload(src.restConfig.get).pagination shouldBe None
    }
  }

  // HEL-597: `rateLimit` is carried like `pagination`, so a proposal- or assistant-authored root cannot silently drop it.
  private val rateLimitJson = """{"maxRetries":2,"maxWaitSeconds":30,"retryOn503":true,"minIntervalMs":250}""".parseJson

  private val rateLimitedRoot =
    s"""{"type":"rest_api","name":"Limited","config":{"url":"https://api.example.com/items","rateLimit":$rateLimitJson}}""".parseJson

  "A proposal REST root carrying rateLimit (HEL-597)" should {
    "keep the identical rateLimit JsValue through toRestApiConfigPayload" in {
      val src = rateLimitedRoot.convertTo[PipelineProposalSource]
      ProposalRestApiConfig.toRestApiConfigPayload(src.restConfig.get).rateLimit shouldBe Some(rateLimitJson)
    }

    "keep rateLimit when the proposal source is re-serialised" in {
      val again = rateLimitedRoot.convertTo[PipelineProposalSource].toJson
      again.asJsObject.fields("config").asJsObject.fields.get("rateLimit") shouldBe Some(rateLimitJson)
    }

    "carry no rateLimit key when none was sent" in {
      val src = """{"type":"rest_api","config":{"url":"https://api.example.com/items"}}""".parseJson.convertTo[PipelineProposalSource]
      ProposalRestApiConfig.toRestApiConfigPayload(src.restConfig.get).rateLimit shouldBe None
    }
  }
}
