package com.helio.testsupport

import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.scalatest.Assertion
import org.scalatest.matchers.should.Matchers
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8

/** HEL-2240: what a create or config-edit answer holds on the wire, asserted on the raw JSON body. */
trait CreateEnvelopeAssertions extends Matchers {

  private lazy val createResponseSchema = JsonSchemaValidation.compile("sources/create-source-response.schema.json")

  private def validated(body: String): JsObject = {
    withClue(body)(JsonSchemaValidation.validationErrors(createResponseSchema, body) shouldBe empty)
    body.parseJson.asJsObject
  }

  private def sourceList(envelope: JsObject): JsValue = envelope.fields("source").asJsObject.fields("inferredSchema")

  private def names(list: JsValue): Vector[String] =
    list.asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name").asInstanceOf[JsString].value)

  /** The list once, in `inferredSchema.fields`, with `source.inferredSchema` empty and a `Content-Length` equal to the body. */
  def assertListOnce(body: String, entity: HttpEntity, columns: Seq[String]): Assertion = {
    val envelope = validated(body)
    sourceList(envelope) shouldBe JsArray.empty
    names(envelope.fields("inferredSchema").asJsObject.fields("fields")) should contain theSameElementsInOrderAs columns
    entity.contentLengthOption shouldBe Some(body.getBytes(UTF_8).length.toLong)
  }

  /** A failed first read: a `fetchError`, no `inferredSchema`, and nothing to list. */
  def assertNoList(body: String): Assertion = {
    val envelope = validated(body)
    envelope.fields.keySet should contain("fetchError")
    envelope.fields.keySet should not contain "inferredSchema"
    sourceList(envelope) shouldBe JsArray.empty
  }
}
