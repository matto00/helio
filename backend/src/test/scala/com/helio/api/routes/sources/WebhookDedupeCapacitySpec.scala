package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, WeightedReadPool}
import com.helio.domain.model.DataSourceId
import com.helio.services.sources.WebhookIngestSettings
import com.helio.testsupport.WebhookDedupeFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._

/** HEL-609 D6: a delivery to a source that keeps the newest row reserves at least 56 MiB of the parse pool, for the rewrites under the
 *  lock (1.25 times the highest peak measured, `measurements.md`). A key set after admission claims the difference without waiting, or
 *  is answered busy. */
class WebhookDedupeCapacitySpec extends WebhookDedupeFixture {

  private val Floor = 56L * 1024 * 1024
  private val parse = new WeightedReadPool(2 * Floor)
  private val pools = new DefaultReadPools(parse = parse)

  @volatile private var between: DataSourceId => Unit = _ => ()

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] =
    Some(WebhookIngestSettings(readPools = pools, beforeDeliveryWrite = id => between(id)))

  private def heldAtWrite(id: String, token: String): Long = {
    var held = -1L
    between = _ => held = parse.inUse
    try accept(id, token, """{"id":1}""")
    finally between = _ => ()
    eventually(parse.inUse == 0)
    held
  }

  "the reservation of a delivery" should {
    "be at least the floor only while the source keeps the newest row" in {
      val (last, lastToken)   = newDeduped(Some(rowKey("last", "id")))
      val (first, firstToken) = newDeduped(Some(rowKey("first", "id")))
      val (none, noneToken)   = newDeduped(None)
      heldAtWrite(last, lastToken) shouldBe Floor
      // Keep-first and no key take the default reservation alone, the same for the same body.
      val plain = heldAtWrite(none, noneToken)
      heldAtWrite(first, firstToken) shouldBe plain
      plain should be < 1024L * 1024
    }

    "leave every stored payload as it was, for a source that keeps the first row" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")))
      accept(id, token, """[{"id":1,"s":1},{"id":2,"s":1}]""")
      accept(id, token, """{"id":3,"s":1}""")
      // `xmin` changes whenever a row version is written, whatever its content.
      def versions() = await(privilegedDb.run(
        sql"SELECT seq, xmin::text, rows FROM webhook_payloads WHERE data_source_id = $id ORDER BY seq".as[(Long, String, String)]))
      val before = versions()
      accept(id, token, """[{"id":1,"s":2},{"id":4,"s":2}]""")
      versions().take(before.size) shouldBe before
      versions().size shouldBe before.size + 1
    }

    "keep deliveries arriving together within the pool, and answer the ones over it busy" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")))
      accept(id, token, """{"id":0}""")
      eventually(parse.inUse == 0)
      holding { c =>
        // The writes wait for the source row, so their reservations are held while the others arrive.
        sqlOn(c, s"SELECT 1 FROM data_sources WHERE id = '$id' FOR UPDATE")
        val replies = (1 to 4).map(i => sendF(delivery(id, Some(token), s"""{"id":$i}""")))
        eventually(replies.count(_.isCompleted) == 2)
        parse.inUse shouldBe 2 * Floor
        parse.inUse should be <= parse.capacity
        c.commit()
        val answered = replies.map(await(_))
        answered.map(_.status).sorted shouldBe Seq(200, 200, 503, 503)
        answered.filter(_.status == 503).foreach(_.headers.map(_._1) should contain("Retry-After"))
      }
      storedRows(id).size shouldBe 3
      eventually(parse.inUse == 0)
    }

    "claim the difference when the key is set after admission, and give it back" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")))
      var held        = Vector.empty[Long]
      between = _ => { held :+= parse.inUse; if (held.size == 1) edit(id, "rowKey" -> rowKey("last", "id")) }
      try accept(id, token, """{"id":1}""")
      finally between = _ => ()
      held.last shouldBe Floor
      eventually(parse.inUse == 0)
    }

    "be answered busy, storing nothing, when the pool has no room for the difference" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")))
      var taken       = 0L
      between = _ => if (taken == 0L) {
        edit(id, "rowKey" -> rowKey("last", "id"))
        taken = parse.capacity - parse.inUse
        assert(parse.tryGrow(taken))
      }
      val reply = try post(id, token, """{"id":1}""") finally between = _ => ()
      reply.status shouldBe 503
      reply.headers.map(_._1) should contain("Retry-After")
      storedPayloads(id) shouldBe empty
      parse.release(taken)
      eventually(parse.inUse == 0)
    }
  }
}
