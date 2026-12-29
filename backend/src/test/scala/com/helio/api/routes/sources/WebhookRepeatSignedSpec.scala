package com.helio.api.routes.sources

import com.helio.testsupport.WebhookSigningFixture
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.model.{HttpHeader, HttpMethods}
import spray.json._

/** HEL-609 D8, task 3.4: repeats of a signed sender, by GitHub's `X-GitHub-Delivery` and Stripe's event `id`. */
class WebhookRepeatSignedSpec extends WebhookSigningFixture {

  private def configure(id: String, fields: (String, JsValue)*): Unit = {
    val body  = JsObject("config" -> JsObject(fields: _*)).compactPrint
    val reply = send(req(HttpMethods.PATCH, s"/api/data-sources/$id", userA, Some(body)))
    assert(reply.status == 200, s"patch answered ${reply.status}: ${reply.body}")
  }

  private def rows(id: String): Int = storedPayloads(id).map(_.parseJson.asInstanceOf[JsArray].elements.size).sum

  private def repeats(id: String): Option[JsValue] = statusOf(id).fields.get("dedupe").flatMap(_.asJsObject.fields.get("repeatedDeliveries"))

  private def unchangedIsLast(id: String): Boolean = {
    val status = statusOf(id)
    val at     = status.fields.get("dedupe").flatMap(_.asJsObject.fields.get("lastUnchangedAt"))
    at.isDefined && at == status.fields("lastResult").asJsObject.fields.get("at")
  }

  private def github(secret: String, body: String, delivery: String): Seq[HttpHeader] =
    githubHeaders(secret, body) :+ RawHeader("X-GitHub-Delivery", delivery)

  "a GitHub source" should {
    "skip a redelivery only while the setting is on" in {
      val (id, secret) = newSigned("github")
      configure(id, "syncMode" -> JsString("incremental"))
      val body = """{"action":"opened"}"""
      for (_ <- 1 to 2) send(signed(id, github(secret, body, "d-1"), body)).status shouldBe 200
      rows(id) shouldBe 2
      configure(id, "skipRepeatedDeliveries" -> JsTrue)
      send(signed(id, github(secret, body, "d-2"), body)).status shouldBe 200
      send(signed(id, github(secret, body, "d-2"), body)).status shouldBe 200
      rows(id) shouldBe 3
      repeats(id) shouldBe Some(JsNumber(1))
      unchangedIsLast(id) shouldBe true
      // An empty delivery after it is not "nothing new".
      send(signed(id, github(secret, "[]", "d-3"), "[]")).status shouldBe 200
      unchangedIsLast(id) shouldBe false
    }

    "not take an id from an unverified request" in {
      val (id, secret) = newSigned("github")
      configure(id, "syncMode" -> JsString("incremental"), "skipRepeatedDeliveries" -> JsTrue)
      val body = """{"action":"opened"}"""
      send(signed(id, github("not-the-secret", body, "d-1"), body)).status shouldBe 401
      send(signed(id, github(secret, body, "d-1"), body)).status shouldBe 200
      rows(id) shouldBe 1
    }
  }

  "a Stripe source" should {
    "skip a retried event by the id in the signed body, whatever the root selector" in {
      val (id, secret) = newSigned("stripe", rootSelector = Some("data.object"))
      configure(id, "syncMode" -> JsString("incremental"))
      val body = """{"id":"evt_1","data":{"object":{"id":"pi_1"}}}"""
      for (_ <- 1 to 2) postSigned("stripe", id, secret, body).status shouldBe 200
      rows(id) shouldBe 2
      configure(id, "skipRepeatedDeliveries" -> JsTrue)
      for (_ <- 1 to 2) postSigned("stripe", id, secret, body).status shouldBe 200
      rows(id) shouldBe 3
      repeats(id) shouldBe Some(JsNumber(1))
      // Another event about the same object is another delivery; a body without a string id is stored.
      postSigned("stripe", id, secret, """{"id":"evt_2","data":{"object":{"id":"pi_1"}}}""").status shouldBe 200
      for (_ <- 1 to 2) postSigned("stripe", id, secret, """{"id":7,"data":{"object":{"id":"pi_1"}}}""").status shouldBe 200
      rows(id) shouldBe 6
      statusOf(id).fields("dedupe").asJsObject.fields("deliveriesWithoutId") shouldBe JsNumber(2)
    }

    "store a corrected delivery under the id of one refused with 422" in {
      val (id, secret) = newSigned("stripe")
      configure(id, "syncMode" -> JsString("incremental"), "skipRepeatedDeliveries" -> JsTrue)
      // 999 columns beside `id` and `c1`: one more would pass the source's column limit, which the write itself refuses.
      val wide = (1 to 999).map(i => s""""c$i":1""").mkString("""{"id":"evt_0",""", ",", "}")
      postSigned("stripe", id, secret, wide).status shouldBe 200
      postSigned("stripe", id, secret, """{"id":"evt_1","extra":true}""").status shouldBe 422
      postSigned("stripe", id, secret, """{"id":"evt_1","c1":2}""").status shouldBe 200
      rows(id) shouldBe 2
      repeats(id) shouldBe Some(JsNumber(0))
    }
  }
}
