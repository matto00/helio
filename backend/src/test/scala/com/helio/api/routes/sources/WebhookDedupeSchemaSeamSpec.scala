package com.helio.api.routes.sources

import com.helio.testsupport.{JsonSchemaValidation, Reply, WebhookDedupeFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json._

/** HEL-609 task 5.1: what the server writes for a source with a row key and the skip setting validates against the committed schemas. */
class WebhookDedupeSchemaSeamSpec extends WebhookDedupeFixture {

  private def valid(schema: String, json: String): Unit = {
    JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile(schema), json) shouldBe empty
    ()
  }

  private def statusReply(id: String): Reply = send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA))

  "a source with a row key and the skip setting" should {
    "match its schemas: the source, the patch body and the token status" in {
      val created = createWith(settingsConfig(Some(rowKey("last", "id")), skip = true))
      valid("sources/create-source-response.schema.json", created.body)
      val source = created.json.fields("source").asJsObject
      valid("sources/webhook-source-response.schema.json", source.compactPrint)
      val id    = source.fields("id").asInstanceOf[JsString].value
      val token = mint(userA, id)
      valid("sources/webhook-token-status-response.schema.json", statusReply(id).body)
      for (_ <- 1 to 2) postWith(id, token, """{"id":1}""", idempotency("a")).status shouldBe 200
      dedupe(id).keySet should contain("lastUnchangedAt")
      valid("sources/webhook-token-status-response.schema.json", statusReply(id).body)
      val patch = JsObject("config" -> JsObject("rowKey" -> rowKey("first", "id"), "skipRepeatedDeliveries" -> JsFalse))
      valid("sources/patch-data-source-request.schema.json", patch.compactPrint)
      valid("sources/patch-data-source-request.schema.json", """{"config":{"rowKey":null}}""")
      // A config patch answers with the create response's shape.
      valid("sources/create-source-response.schema.json", patchSource(id, patch).body)
    }
  }

  "the token status of a source with a key column that has had no value" should {
    "match its schema with the list, and without it while the source holds no rows" in {
      val (id, token) = newDeduped(Some(rowKey("last", "shpo", "order")))
      dedupe(id).keySet should not contain "keyColumnsWithoutValue"
      valid("sources/webhook-token-status-response.schema.json", statusReply(id).body)
      accept(id, token, """{"order":1}""")
      withoutValue(id) shouldBe Vector("shpo")
      valid("sources/webhook-token-status-response.schema.json", statusReply(id).body)
    }
  }
}
