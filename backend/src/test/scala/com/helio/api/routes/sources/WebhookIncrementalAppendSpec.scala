package com.helio.api.routes.sources

import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.duration._
import scala.concurrent.{Await, Promise}

/** HEL-606 task 3.1: a delivery to a source in `incremental` mode adds its rows, whole or not at all. */
class WebhookIncrementalAppendSpec extends WebhookIncrementalFixture {

  private def ns(id: String): Vector[JsValue] = storedRows(id).map(_.fields("n"))
  private def nums(values: Int*): Vector[JsValue] = values.map(JsNumber(_)).toVector

  "the sync mode" should {
    "be answered for incremental, absent for replace, and any other value refused" in {
      val incremental = createReply(userA, Some("incremental"))
      incremental.status shouldBe 201
      incremental.json.fields("source").asJsObject.fields("config") shouldBe JsObject("syncMode" -> JsString("incremental"))
      val replace = createReply(userA, Some("replace"))
      replace.status shouldBe 201
      replace.json.fields("source").asJsObject.fields("config") shouldBe JsObject.empty
      createReply(userA, Some("append")).status shouldBe 400
    }
  }

  "a delivery in incremental mode" should {
    "add its rows after the stored ones, and a run reads all of them" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 3))
      accept(id, token, numbered(4, 1))
      ns(id) shouldBe nums(1, 2, 3, 4)
      rowCountOf(runResult(pipelineOver(id))) shouldBe 4
      previewRows(id).map(_.asJsObject.fields("n")) shouldBe nums(1, 2, 3, 4)
      stored(id)._1 shouldBe 4L
    }

    "store a repeated delivery twice" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 2))
      accept(id, token, numbered(1, 2))
      ns(id) shouldBe nums(1, 2, 1, 2)
    }

    "change nothing when it holds no rows, but stamp the token" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 2))
      val schema = storedSchema(id)
      val used   = tokenStatus(id).fields("lastUsedAt")
      val reply  = post(id, token, "[]")
      reply.status shouldBe 200
      reply.json.fields("rowCount") shouldBe JsNumber(0)
      storedPayloads(id) should have size 1
      storedSchema(id) shouldBe schema
      tokenStatus(id).fields("lastUsedAt") should not be used
    }

    "keep both of two deliveries sent at once, each together" in {
      val (id, token) = newIncremental()
      await(superDb.run(sqlu"CREATE OR REPLACE FUNCTION hel606_slow() RETURNS trigger AS $$$$ BEGIN PERFORM pg_sleep(0.3); RETURN NEW; END $$$$ LANGUAGE plpgsql"))
      await(superDb.run(sqlu"CREATE TRIGGER hel606_slow BEFORE INSERT ON webhook_payloads FOR EACH ROW EXECUTE FUNCTION hel606_slow()"))
      try {
        val a = sendF(delivery(id, Some(token), """[{"a":1},{"a":2}]"""))
        val b = sendF(delivery(id, Some(token), """[{"b":3},{"b":4}]"""))
        Await.result(a, 20.seconds).status shouldBe 200
        Await.result(b, 20.seconds).status shouldBe 200
      } finally await(superDb.run(sqlu"DROP TRIGGER hel606_slow ON webhook_payloads"))
      val keys = storedRows(id).map(_.fields.keys.head)
      keys should (be(Vector("a", "a", "b", "b")) or be(Vector("b", "b", "a", "a")))
      columns(id).keySet shouldBe Set("a", "b")
    }

    "leave rows, columns and dropped counts as they were when the write fails after the insert" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 2))
      val before = (storedPayloads(id), storedSchema(id), stored(id))
      await(superDb.run(sqlu"CREATE OR REPLACE FUNCTION hel606_fail() RETURNS trigger AS $$$$ BEGIN RAISE EXCEPTION 'hel606'; END $$$$ LANGUAGE plpgsql"))
      await(superDb.run(sqlu"CREATE TRIGGER hel606_fail AFTER INSERT ON webhook_payloads FOR EACH ROW EXECUTE FUNCTION hel606_fail()"))
      try post(id, token, """[{"n":9,"extra":1}]""").status shouldBe 503
      finally await(superDb.run(sqlu"DROP TRIGGER hel606_fail ON webhook_payloads"))
      (storedPayloads(id), storedSchema(id), stored(id)) shouldBe before
    }

    "be refused with 401, adding nothing, when the token is rotated while the body is being sent" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 1))
      val rest  = Promise[ByteString]()
      val reply = sendF(streamed(id, token, Source.single(ByteString("""[{"n":""")).concat(Source.future(rest.future))))
      Thread.sleep(300)
      mint(userA, id)
      rest.success(ByteString("2}]"))
      Await.result(reply, 20.seconds).status shouldBe 401
      ns(id) shouldBe nums(1)
    }

    "follow the mode stored when it is written, not the mode at admission" in {
      val (id, token) = newHook()
      accept(id, token, numbered(1, 2))
      val rest  = Promise[ByteString]()
      val reply = sendF(streamed(id, token, Source.single(ByteString("""[{"n":""")).concat(Source.future(rest.future))))
      Thread.sleep(300)
      switchMode(id, "incremental").status shouldBe 200
      rest.success(ByteString("3}]"))
      Await.result(reply, 20.seconds).status shouldBe 200
      ns(id) shouldBe nums(1, 2, 3)
    }
  }
}
