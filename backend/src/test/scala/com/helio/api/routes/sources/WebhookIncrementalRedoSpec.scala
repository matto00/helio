package com.helio.api.routes.sources

import com.helio.domain.model.DataSourceId
import com.helio.services.sources.WebhookIngestSettings
import com.helio.testsupport.WebhookIncrementalFixture
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.concurrent.atomic.AtomicInteger

/** HEL-606 design D3, task 1.6: the mode and the decided paths can change between a delivery's parse and its write. The write sees it and
 *  the held body is parsed again, three times at most. The change is made at the hook between the two. */
class WebhookIncrementalRedoSpec extends WebhookIncrementalFixture {

  @volatile private var between: DataSourceId => Unit = _ => ()
  private val parses                                  = new AtomicInteger()

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    beforeDeliveryWrite = id => { parses.incrementAndGet(); between(id) }
  ))

  private def during(change: DataSourceId => Unit)(body: => Unit): Unit = {
    parses.set(0)
    between = change
    try body finally between = _ => ()
  }

  private def setShape(id: DataSourceId, json: String): Unit = {
    await(superDb.run(sqlu"UPDATE source_row_state SET shape = $json::jsonb WHERE data_source_id = ${id.value}"))
    ()
  }

  private def mapShape(path: String) = s"""{"structPaths":[],"mapPaths":["$path"],"untyped":[]}"""

  "a delivery" should {
    "be parsed again with a path another delivery decided in between" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"a":1}""")
      during(source => if (parses.get == 1) setShape(source, mapShape("m"))) {
        accept(id, token, """{"m":{"k":1}}""")
      }
      parses.get shouldBe 2
      // Parsed alone it would be the column `m.k`; `m` was decided to be a map in between.
      columns(id).keySet shouldBe Set("a", "m")
      previewRows(id).last.asJsObject.fields.keySet shouldBe Set("m")
    }

    "be answered 503 with Retry-After, storing nothing, when the paths change at every attempt" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"a":1}""")
      val before = (storedPayloads(id), storedSchema(id), tokenStatus(id).fields("lastUsedAt"))
      during(source => setShape(source, mapShape(s"moved${parses.get}"))) {
        val reply = post(id, token, """{"a":2}""")
        reply.status shouldBe 503
        reply.headers.map(_._1) should contain("Retry-After")
      }
      parses.get shouldBe 3
      (storedPayloads(id), storedSchema(id), tokenStatus(id).fields("lastUsedAt")) shouldBe before
    }

    "be parsed again as a replacing one when the source is switched in between" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"a":1}""")
      during(source => if (parses.get == 1) {
        await(superDb.run(sqlu"UPDATE data_sources SET config = '{}' WHERE id = ${source.value}"))
        ()
      }) {
        accept(id, token, """{"b":2}""")
      }
      parses.get shouldBe 2
      storedRows(id) shouldBe Vector(JsObject("b" -> JsNumber(2)))
      await(privilegedDb.run(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head)) shouldBe 0
    }
  }

  "a read over several deliveries" should {
    "not apply one delivery's limit on repeated nested names to their total" in {
      val (id, token) = newIncremental()
      val parent      = "p" * 2000
      val row         = (1 to 200).map(i => s""""k$i":$i""").mkString(s"""{"$parent":{""", ",", "}}")
      // Each delivery repeats about 2 million characters of the parent's name; three of them pass one batch's 4 MiB.
      (1 to 3).foreach(_ => accept(id, token, Vector.fill(5)(row).mkString("[", ",", "]")))
      previewRows(id) should have size 10
      rowCountOf(runResult(pipelineOver(id))) shouldBe 15
    }
  }
}
