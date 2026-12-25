package com.helio.api.routes.sources

import com.helio.testsupport.{Reply, WebhookIngestFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}

/** HEL-604 task 4.3: a delivery replaces the rows and columns whole or changes nothing. */
class WebhookIngestAtomicitySpec extends WebhookIngestFixture {

  private val First = """[{"name":"keep"}]"""

  /** A delivery whose body is held open: the request is admitted, then `release` sends the rest. */
  private def held(id: String, token: String): (Future[Reply], () => Unit) = {
    val rest   = Promise[ByteString]()
    val chunks = Source.single(ByteString("""[{"late":""")).concat(Source.future(rest.future))
    val reply  = sendF(streamed(id, token, chunks))
    (reply, () => { rest.success(ByteString("1}]")); () })
  }

  "a delivery" should {
    "keep the earlier rows and answer 401 when the token is rotated while the body is being sent" in {
      val (id, token) = newHook()
      post(id, token, First).status shouldBe 200
      val (pending, release) = held(id, token)
      Thread.sleep(500)
      mint(userA, id)
      release()
      Await.result(pending, 20.seconds).status shouldBe 401
      previewRows(id) shouldBe Vector(JsObject("name" -> JsString("keep")))
    }

    "keep the earlier rows and answer 401 when the token is revoked while the body is being sent" in {
      val (id, token) = newHook()
      post(id, token, First).status shouldBe 200
      val (pending, release) = held(id, token)
      Thread.sleep(500)
      send(req(HttpMethods.DELETE, s"/api/data-sources/$id/ingest-token", userA)).status shouldBe 204
      release()
      Await.result(pending, 20.seconds).status shouldBe 401
      storedPayloads(id) should have size 1
    }

    "leave exactly one of two deliveries sent at once, never a mix" in {
      val (id, token) = newHook()
      // Widens the window between the delete and the insert: without the source lock both transactions compute the same seq.
      await(superDb.run(sqlu"CREATE OR REPLACE FUNCTION hel604_slow() RETURNS trigger AS $$$$ BEGIN PERFORM pg_sleep(0.5); RETURN NEW; END $$$$ LANGUAGE plpgsql"))
      await(superDb.run(sqlu"CREATE TRIGGER hel604_slow BEFORE INSERT ON webhook_payloads FOR EACH ROW EXECUTE FUNCTION hel604_slow()"))
      try {
        val a = sendF(delivery(id, Some(token), """[{"a":1}]"""))
        val b = sendF(delivery(id, Some(token), """[{"b":2},{"b":3}]"""))
        Await.result(a, 20.seconds).status shouldBe 200
        Await.result(b, 20.seconds).status shouldBe 200
      } finally await(superDb.run(sqlu"DROP TRIGGER hel604_slow ON webhook_payloads"))
      val rows = previewRows(id)
      val keys = rows.flatMap(_.asJsObject.fields.keys).toSet
      storedPayloads(id) should have size 1
      keys.size shouldBe 1
      rows should have size (if (keys == Set("a")) 1 else 2)
      storedSchema(id) should include(s""""${keys.head}"""")
    }

    // A guard of the lock order (source, then token) that rotate and revoke also take: the other order can deadlock against them.
    "take the source lock before it touches the token row" in {
      val (id, token) = newHook()
      val pool        = newPool(None, size = 2)
      val holder      = pool.source.createConnection()
      val prober      = pool.source.createConnection()
      try {
        holder.setAutoCommit(false)
        prober.setAutoCommit(false)
        holder.createStatement().execute(s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val pending = sendF(delivery(id, Some(token), First))
        Thread.sleep(1500)
        pending.isCompleted shouldBe false
        // Fails with a lock error if the waiting delivery already holds the token row.
        prober.createStatement().execute(s"SELECT 1 FROM webhook_ingest_tokens WHERE data_source_id = '$id' FOR UPDATE NOWAIT")
        prober.rollback()
        holder.rollback()
        Await.result(pending, 20.seconds).status shouldBe 200
      } finally {
        prober.close()
        holder.close()
        pool.close()
      }
    }

    "change nothing when the write fails after the old rows are deleted" in {
      val (id, token) = newHook()
      post(id, token, First).status shouldBe 200
      val before = (storedPayloads(id), storedSchema(id))
      await(superDb.run(sqlu"CREATE OR REPLACE FUNCTION hel604_fail() RETURNS trigger AS $$$$ BEGIN RAISE EXCEPTION 'injected'; END $$$$ LANGUAGE plpgsql"))
      await(superDb.run(sqlu"CREATE TRIGGER hel604_fail BEFORE UPDATE OF inferred_schema ON data_sources FOR EACH ROW EXECUTE FUNCTION hel604_fail()"))
      try {
        val reply = post(id, token, """[{"other":1}]""")
        reply.status shouldBe 503
        reply.headers.map(_._1.toLowerCase) should contain("retry-after")
      } finally await(superDb.run(sqlu"DROP TRIGGER hel604_fail ON data_sources"))
      (storedPayloads(id), storedSchema(id)) shouldBe before
    }

    // The token write passes the ownership check, then waits on the account row (held here) while the source is deleted.
    "answer a token create 404 when the source is deleted between the ownership check and the write" in {
      val id     = createSource(userA)
      val pool   = newPool(None, size = 1)
      val holder = pool.source.createConnection()
      try {
        holder.setAutoCommit(false)
        holder.createStatement().execute(s"SELECT 1 FROM users WHERE id = '$userA'::uuid FOR UPDATE")
        val pending = sendF(req(HttpMethods.POST, s"/api/data-sources/$id/ingest-token", userA))
        Thread.sleep(1500)
        pending.isCompleted shouldBe false
        await(superDb.run(sqlu"DELETE FROM data_sources WHERE id = $id"))
        holder.rollback()
        val reply = Await.result(pending, 20.seconds)
        withClue(reply.body)(reply.status shouldBe 404)
        reply.json.fields("message") shouldBe JsString("Data source not found")
      } finally {
        holder.close()
        pool.close()
      }
    }

    "replace earlier rows and columns" in {
      val (id, token) = newHook()
      post(id, token, """[{"x":1},{"x":2},{"x":3}]""").status shouldBe 200
      post(id, token, """[{"y":1}]""").status shouldBe 200
      previewRows(id) shouldBe Vector(JsObject("y" -> JsNumber(1)))
      storedSchema(id) should not include "\"x\""
    }
  }
}
