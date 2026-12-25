package com.helio.api.routes.sources

import com.helio.testsupport.{JsonSchemaValidation, Reply, WebhookIngestFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json.JsArray

/** HEL-604 task 2.11: what the server writes for a webhook source validates against the committed schemas. */
class WebhookSchemaSeamSpec extends WebhookIngestFixture {

  private def valid(schema: String, reply: Reply): Unit = {
    JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile(schema), reply.body) shouldBe empty
    ()
  }

  "the webhook responses" should {
    "match their schemas: create, delivery, token creation, token status and the source itself" in {
      // HEL-2240: a create goes out through the one streamed envelope; a webhook source has no columns yet and no `inferredSchema`.
      val created = send(req(HttpMethods.POST, "/api/sources", userA, Some("""{"name":"w","type":"webhook","config":{}}""")))
      created.status shouldBe 201
      valid("sources/create-source-response.schema.json", created)
      created.json.fields("source").asJsObject.fields("inferredSchema") shouldBe JsArray.empty
      val id = createSource(userA, Some("items"))
      valid("sources/webhook-token-status-response.schema.json", send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA)))
      val minted = mintReply(userA, id)
      valid("sources/webhook-token-created-response.schema.json", minted)
      val token = mint(userA, id)
      valid("sources/webhook-delivery-response.schema.json", post(id, token, """{"items":[{"a":1}]}"""))
      valid("sources/webhook-token-status-response.schema.json", send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA)))
      valid("sources/data-source.schema.json", send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some("""{"name":"n"}"""))))
    }
  }
}
