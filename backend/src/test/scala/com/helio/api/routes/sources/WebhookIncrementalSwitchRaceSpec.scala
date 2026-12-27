package com.helio.api.routes.sources

import com.helio.domain.model.DataSourceId
import com.helio.services.sources.WebhookIngestSettings
import com.helio.testsupport.WebhookIncrementalFixture
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.concurrent.atomic.AtomicInteger

/** HEL-606 design D7: a delivery can replace the stored payload between a switch's pricing and its write. The write sees it and the switch
 *  starts again, three times at most, so an `incremental` source never holds a payload it did not price. */
class WebhookIncrementalSwitchRaceSpec extends WebhookIncrementalFixture {

  @volatile private var between: DataSourceId => Unit = _ => ()
  private val writes                                  = new AtomicInteger()

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    beforeModeWrite = id => { writes.incrementAndGet(); between(id) }
  ))

  /** What a replacing delivery does to the stored payload: a new one, with other columns. */
  private def replacePayload(id: DataSourceId, rows: String): Unit = {
    await(superDb.run(DBIO.seq(
      sqlu"DELETE FROM webhook_payloads WHERE data_source_id = ${id.value}",
      sqlu"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows)
             VALUES (gen_random_uuid(), ${id.value}, 2, now(), 1, ${rows.length}, $rows)"""
    ).transactionally))
    ()
  }

  private def switching(change: DataSourceId => Unit)(body: => Unit): Unit = {
    writes.set(0)
    between = change
    try body finally between = _ => ()
  }

  private def states(id: String): Int =
    await(privilegedDb.run(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head))

  "a switch to incremental" should {
    "start again when the payload is replaced after it was priced, and price the new one" in {
      val (id, token) = newHook()
      accept(id, token, """[{"a":1}]""")
      switching(source => if (writes.get == 1) replacePayload(source, """[{"o":{"n":2}}]""")) {
        val reply = switchMode(id, "incremental")
        withClue(reply.body)(reply.status shouldBe 200)
      }
      writes.get shouldBe 2
      storedConfig(id) shouldBe JsObject("syncMode" -> JsString("incremental"))
      await(privilegedDb.run(sql"SELECT heap_bytes IS NOT NULL FROM webhook_payloads WHERE data_source_id = $id".as[Boolean])) shouldBe Vector(true)
      val paths = await(privilegedDb.run(sql"SELECT shape ->> 'structPaths' FROM source_row_state WHERE data_source_id = $id".as[String].head))
      paths.parseJson shouldBe JsArray(JsString("o"))
    }

    "answer 503 with Retry-After and leave the mode replace when the payload changes at every attempt" in {
      val (id, token) = newHook()
      accept(id, token, """[{"a":1}]""")
      switching(source => replacePayload(source, s"""[{"a":${writes.get}}]""")) {
        val reply = switchMode(id, "incremental")
        withClue(reply.body)(reply.status shouldBe 503)
        reply.headers.map(_._1) should contain("Retry-After")
      }
      writes.get shouldBe 3
      storedConfig(id) shouldBe JsObject.empty
      states(id) shouldBe 0
    }
  }
}
