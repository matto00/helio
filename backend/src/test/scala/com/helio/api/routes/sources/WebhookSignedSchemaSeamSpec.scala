package com.helio.api.routes.sources

import com.helio.testsupport.{JsonSchemaValidation, Reply, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods

/** HEL-2271: what the server writes for a signed source validates against the committed schemas. */
class WebhookSignedSchemaSeamSpec extends WebhookSigningFixture {

  private def valid(schema: String, reply: Reply): Unit = {
    JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile(schema), reply.body) shouldBe empty
    ()
  }

  private def statusReply(id: String): Reply = send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA))

  "the signed webhook responses" should {
    "match their schemas: the source, both secret creations and the status of a new secret" in {
      val github = createSigned("github", Some("items"))
      valid("sources/data-source.schema.json",
        send(req(HttpMethods.PATCH, s"/api/data-sources/$github", userA, Some("""{"name":"n"}"""))))
      valid("sources/webhook-signing-secret-response.schema.json", secretReply(github, None))
      valid("sources/webhook-signing-secret-response.schema.json", secretReply(createSigned("stripe"), Some(stripeSecret())))
      valid("sources/webhook-token-status-response.schema.json", statusReply(github))
    }

    "match the status schema after a stored and a refused delivery" in {
      val (id, secret) = newSigned("github", Some("items"))
      postSigned("github", id, secret, """{"items":[{"a":1}]}""").status shouldBe 200
      postSigned("github", id, secret, """{"other":1}""").status shouldBe 422
      val status = statusReply(id)
      status.json.fields.keySet should contain allOf ("lastResult", "lastDelivery", "lastUsedAt", "createdAt")
      valid("sources/webhook-token-status-response.schema.json", status)
    }
  }
}
