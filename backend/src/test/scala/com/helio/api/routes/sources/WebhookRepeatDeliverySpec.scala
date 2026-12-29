package com.helio.api.routes.sources

import com.helio.testsupport.WebhookDedupeFixture
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-609 D5, D8, D11: repeated deliveries of a source for the user's own system, recognised by `Idempotency-Key`. */
class WebhookRepeatDeliverySpec extends WebhookDedupeFixture {

  private def send200(id: String, token: String, body: String, key: String): Unit =
    postWith(id, token, body, idempotency(key)).status shouldBe 200

  "a source that skips repeated deliveries" should {
    "answer a repeat as accepted, change nothing and count it" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")), skip = true)
      send200(id, token, """{"id":1,"s":1}""", "a")
      send200(id, token, """{"id":1,"s":2}""", "b")
      val before = (storedPayloads(id), storedSchema(id))
      val reply  = postWith(id, token, """{"id":1,"s":1,"extra":true}""", idempotency("a"))
      reply.status shouldBe 200
      reply.json.fields.keySet shouldBe Set("rowCount", "receivedAt")
      reply.json.fields("rowCount") shouldBe JsNumber(1)
      (storedPayloads(id), storedSchema(id)) shouldBe before
      count(id, "repeatedDeliveries") shouldBe 1
      dedupe(id).keySet should contain allOf ("repeatsKnownSince", "lastUnchangedAt")
      rememberedIds(id) shouldBe 2
      // An empty delivery after the repeat is not "nothing new": the time stays the repeat's.
      val unchanged = dedupe(id)("lastUnchangedAt")
      send200(id, token, "[]", "c")
      dedupe(id)("lastUnchangedAt") shouldBe unchanged
    }

    "store and count a delivery with no usable id" in {
      val (id, token) = newDeduped(None, skip = true)
      accept(id, token, """{"a":1}""")
      accept(id, token, """{"a":1}""")
      postWith(id, token, """{"a":1}""", idempotency("x"), idempotency("x")).status shouldBe 200
      postWith(id, token, """{"a":1}""", idempotency("y" * 256)).status shouldBe 200
      postWith(id, token, """{"a":1}""", idempotency("   ")).status shouldBe 200
      storedRows(id).size shouldBe 5
      count(id, "deliveriesWithoutId") shouldBe 5
      rememberedIds(id) shouldBe 0
      send200(id, token, """{"a":2}""", "y" * 255)
      send200(id, token, """{"a":2}""", s"  ${"y" * 255}  ")
      storedRows(id).size shouldBe 6
      count(id, "repeatedDeliveries") shouldBe 1
    }

    "remember only accepted deliveries with rows" in {
      val (id, token) = newDeduped(None, skip = true)
      accept(id, token, (1 to 999).map(i => s""""c$i":1""").mkString("{", ",", "}"))
      postWith(id, token, """{"x":1,"y":2}""", idempotency("a")).status shouldBe 422
      postWith(id, token, """[1]""", idempotency("a")).status shouldBe 422
      send200(id, token, "[]", "a")
      rememberedIds(id) shouldBe 0
      send200(id, token, """{"c1":2}""", "a")
      storedRows(id).size shouldBe 2
    }

    "keep the newest 10,000 ids" in {
      val (id, token) = newDeduped(None, skip = true)
      send200(id, token, """{"a":1}""", "first")
      await(privilegedDb.run(sqlu"""INSERT INTO source_delivery_ids (data_source_id, id_hash, n)
                                    SELECT $id, int8send(g::bigint), g FROM generate_series(2, 10000) g"""))
      send200(id, token, """{"a":1}""", "newest")
      rememberedIds(id) shouldBe 10000
      send200(id, token, """{"a":1}""", "first")
      storedRows(id).size shouldBe 3
    }

    "forget the ids when turned off, and start from none when turned on" in {
      val (id, token) = newDeduped(None)
      send200(id, token, """{"a":1}""", "a")
      edit(id, "skipRepeatedDeliveries" -> JsTrue)
      send200(id, token, """{"a":1}""", "a")
      storedRows(id).size shouldBe 2
      send200(id, token, """{"a":1}""", "a")
      accept(id, token, """{"a":1}""")
      count(id, "repeatedDeliveries") shouldBe 1
      edit(id, "skipRepeatedDeliveries" -> JsFalse)
      rememberedIds(id) shouldBe 0
      dedupe(id).keySet should contain("lastUnchangedAt") // a past delivery is not relabelled
      dedupe(id).keySet should not contain "repeatsKnownSince"
      send200(id, token, """{"a":1}""", "a")
      storedRows(id).size shouldBe 4
      edit(id, "skipRepeatedDeliveries" -> JsTrue)
      count(id, "repeatedDeliveries") shouldBe 0
      count(id, "deliveriesWithoutId") shouldBe 0
    }
  }

  "a source that does not skip repeats" should {
    "store a delivery sent twice twice" in {
      val (id, token) = newDeduped(None)
      send200(id, token, """{"a":1}""", "a")
      send200(id, token, """{"a":1}""", "a")
      storedRows(id).size shouldBe 2
      tokenStatus(id).fields.keySet should not contain "dedupe"
    }
  }
}
