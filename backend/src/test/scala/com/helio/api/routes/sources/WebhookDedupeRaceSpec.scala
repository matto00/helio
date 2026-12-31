package com.helio.api.routes.sources

import com.helio.domain.engine.JsonFlattener
import com.helio.domain.model.{DataSourceId, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, WebhookCredential, WebhookDelivery, WebhookStoreResult}
import com.helio.services.sources.{WebhookIngestSettings, WebhookPayloadReader}
import com.helio.testsupport.WebhookDedupeFixture
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Await, Future}
import scala.concurrent.duration._

/** HEL-609 tasks 2.4 and 2.5: keyed deliveries against each other, against a change of the key, a reading run and the auto-run's arming. */
class WebhookDedupeRaceSpec extends WebhookDedupeFixture {

  @volatile private var between: DataSourceId => Unit = _ => ()
  private val parses                                  = new AtomicInteger()

  @volatile private var betweenEdit: DataSourceId => Unit = _ => ()

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    beforeDeliveryWrite = id => { parses.incrementAndGet(); between(id) },
    beforeModeWrite = id => betweenEdit(id)
  ))

  private def repo() = new DataSourceRepository(ctx)(system.dispatcher)

  /** A delivery written by another instance's repository, parsed under the plan it read. */
  private def fromSecondInstance(id: String, token: String, body: String): Future[WebhookStoreResult] = {
    val other = repo()
    val plan  = await(other.webhookPlan(UserId(userA), DataSourceId(id))).get
    val payload = WebhookPayloadReader.readIncremental(ByteString(body), None, JsonFlattener.KnownPaths(plan.structPaths, plan.mapPaths),
      plan.rowKey.map(k => id -> k.columns)).fold(r => fail(r.message), identity)
    val delivery = WebhookDelivery(payload.rows, payload.rowCount, payload.byteCount, payload.schema, Instant.now(), incremental = payload.incremental)
    other.storeWebhookDelivery(UserId(userA), DataSourceId(id), WebhookCredential.IngestToken(TokenHashing.sha256Hex(token)), delivery, plan)
  }

  "two deliveries with one new key, written at once by two instances" should {
    for (keep <- Seq("first", "last"))
      s"leave one row ($keep)" in {
        val (id, token) = newDeduped(Some(rowKey(keep, "id")))
        accept(id, token, """{"id":1,"s":0}""")
        holding { c =>
          sqlOn(c, s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
          val first  = sendF(delivery(id, Some(token), """{"id":2,"s":1}"""))
          val second = fromSecondInstance(id, token, """{"id":2,"s":2}""")
          eventually(lockWaiters() >= 2)
          c.commit()
          await(first).status shouldBe 200
          await(second) shouldBe a[WebhookStoreResult.Stored]
        }
        values(id, "id") shouldBe Vector("1", "2")
      }
  }

  "the first values of two key columns, written at once by two instances" should {
    "both count afterwards" in {
      val (id, token) = newDeduped(Some(rowKey("last", "shop", "region", "order")))
      accept(id, token, """{"order":0}""")
      withoutValue(id) shouldBe Vector("shop", "region")
      holding { c =>
        sqlOn(c, s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val first  = sendF(delivery(id, Some(token), """{"shop":"A","order":1}"""))
        val second = fromSecondInstance(id, token, """{"region":"eu","order":2}""")
        eventually(lockWaiters() >= 2)
        c.commit()
        await(first).status shouldBe 200
        await(second) shouldBe a[WebhookStoreResult.Stored]
      }
      withoutValue(id) shouldBe empty
    }
  }

  "a delivery parsed before a key column had its first value and written after it" should {
    "replace, without being parsed again" in {
      val (id, token) = newDeduped(Some(rowKey("last", "shop", "order")))
      accept(id, token, """{"order":17,"s":0}""")
      parses.set(0)
      between = _ => if (parses.get == 1) accept(id, token, """{"shop":"A","order":99,"s":1}""")
      try accept(id, token, """{"order":17,"s":2}""")
      finally between = _ => ()
      values(id, "s") shouldBe Vector("1", "2")
      // The delivery and the one inside it: a new value makes no parse stale.
      parses.get shouldBe 2
    }
  }

  "a key changed between a delivery's parse and its write" should {
    "be the key the delivery is stored under" in {
      val (id, token) = newDeduped(Some(rowKey("first", "a")))
      accept(id, token, """{"a":1,"b":1}""")
      parses.set(0)
      between = _ => if (parses.get == 1) edit(id, "rowKey" -> rowKey("first", "b"))
      try accept(id, token, """{"a":1,"b":2}""")
      finally between = _ => ()
      parses.get shouldBe 2
      storedRows(id).size shouldBe 2
      accept(id, token, """{"a":9,"b":2}""")
      storedRows(id).size shouldBe 2
    }
  }

  "a run reading while a delivery replaces a row" should {
    "see the rows before the replacement, whole" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")))
      accept(id, token, """[{"id":1,"s":1},{"id":2,"s":1}]""")
      val pipeline = pipelineOver(id)
      // The delivery parks on the advisory lock right after it rewrote the older delivery, before it commits.
      await(superDb.run(sqlu"""CREATE OR REPLACE FUNCTION hel609_park() RETURNS trigger AS $$$$
        BEGIN PERFORM pg_advisory_xact_lock(609); RETURN NEW; END $$$$ LANGUAGE plpgsql"""))
      await(superDb.run(sqlu"CREATE TRIGGER hel609_park AFTER UPDATE OF rows ON webhook_payloads FOR EACH ROW EXECUTE FUNCTION hel609_park()"))
      try holding { c =>
        sqlOn(c, "SELECT pg_advisory_xact_lock(609)")
        val pending = sendF(delivery(id, Some(token), """{"id":1,"s":2}"""))
        eventually(lockWaiters() >= 1)
        val during = runResult(pipeline)
        during.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("s")) shouldBe Vector(JsNumber(1), JsNumber(1))
        pending.isCompleted shouldBe false
        c.commit()
        Await.result(pending, 20.seconds).status shouldBe 200
      } finally await(superDb.run(sqlu"DROP TRIGGER hel609_park ON webhook_payloads"))
      runResult(pipeline).fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("s")) shouldBe Vector(JsNumber(1), JsNumber(2))
    }
  }

  "a keyed source changed under a delivery" should {
    "refuse the delivery and leave nothing when it is deleted" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")), skip = true)
      accept(id, token, """{"id":1}""")
      between = _ => { await(privilegedDb.run(sqlu"DELETE FROM data_sources WHERE id = $id")); () }
      val reply = try post(id, token, """{"id":1}""") finally between = _ => ()
      reply.status shouldBe 401
      storedPayloads(id) shouldBe empty
      rememberedIds(id) shouldBe 0
      await(privilegedDb.run(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head)) shouldBe 0
    }

    "be stored as a replacing one when it is switched to replace" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")), skip = true)
      accept(id, token, """{"id":1,"s":1}""")
      parses.set(0)
      between = _ => if (parses.get == 1) edit(id, "syncMode" -> JsString("replace"))
      try accept(id, token, """{"id":1,"s":2}""")
      finally between = _ => ()
      parses.get shouldBe 2
      values(id, "s") shouldBe Vector("2")
      hashedPayloads(id) shouldBe 0
      rememberedIds(id) shouldBe 0
    }
  }

  "a change of the key while the source keeps receiving" should {
    "be refused with 503 and Retry-After after three tries, changing nothing" in {
      val (id, token) = newDeduped(Some(rowKey("first", "a")))
      accept(id, token, """{"a":1,"b":1}""")
      val before = (storedConfig(id), storedPayloads(id))
      val tries  = new AtomicInteger()
      // A delivery arrives between each hashing and its write, so the marker has moved every time.
      betweenEdit = _ => { tries.incrementAndGet(); accept(id, token, s"""{"a":${tries.get + 1},"b":1}""") }
      val reply = try patchConfig(id, "rowKey" -> rowKey("first", "b")) finally betweenEdit = _ => ()
      reply.status shouldBe 503
      reply.headers.map(_._1) should contain("Retry-After")
      tries.get shouldBe 3
      storedConfig(id) shouldBe before._1
      storedRows(id).size shouldBe 4
    }
  }

  "arming a run while an append holds the source and rewrites deliveries" should {
    "wait for the source and never deadlock" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")))
      accept(id, token, """{"id":1}""")
      accept(id, token, """{"id":2}""")
      val newest = await(privilegedDb.run(sql"SELECT id::text FROM webhook_payloads WHERE data_source_id = $id ORDER BY seq DESC LIMIT 1".as[String].head))
      holding { c =>
        // As an append does: the source row first, then payload rows in any order.
        sqlOn(c, s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        sqlOn(c, s"UPDATE webhook_payloads SET skipped_rows = skipped_rows WHERE data_source_id = '$id' AND seq = 2")
        val arming = repo().markWebhookRunArmed(UUID.fromString(newest))
        eventually(lockWaiters() >= 1)
        sqlOn(c, s"UPDATE webhook_payloads SET skipped_rows = skipped_rows WHERE data_source_id = '$id' AND seq = 1")
        c.commit()
        await(arming)
      }
      await(privilegedDb.run(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id AND run_armed".as[Int].head)) shouldBe 2
    }
  }
}
