package com.helio.api.routes.sources

import com.helio.api.protocols.sources.WebhookConfigCodec
import com.helio.domain.model.StoredJson
import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-606 with HEL-2270's two rules over this store: a stored U+FFFF is read, and a value that could not be read back is refused. */
class WebhookIncrementalStoredJsonSpec extends WebhookIncrementalFixture {

  private val Nonchar = 0xffff.toChar.toString

  /** Puts `rows` in place of the source's one stored delivery: ingest accepts none of the characters these cases store. */
  private def overwriteRows(id: String, rows: String): Unit = {
    await(privilegedDb.run(sqlu"UPDATE webhook_payloads SET rows = $rows WHERE data_source_id = $id")) shouldBe 1
    ()
  }

  private def stateRows(id: String): Int =
    await(privilegedDb.run(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head))

  /** A preview's `s` values. Its answer holds the raw character, which the fixture's plain parse cannot read. */
  private def previewS(id: String): Vector[JsValue] = {
    val reply = send(req(HttpMethods.GET, s"/api/sources/$id/preview", userA))
    reply.status shouldBe 200
    StoredJson.parse(reply.body).asJsObject.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("s"))
  }

  "a stored U+FFFF" should {
    "be read by a preview, by the pricing of a switch and by the runs after it" in {
      val (id, token) = newHook()
      accept(id, token, """{"s":"ab","n":1}""")
      overwriteRows(id, s"""[{"s":"a${Nonchar}b","n":1}]""")
      val value = JsString(s"a${Nonchar}b")
      previewS(id) shouldBe Vector(value)
      val switched = switchMode(id, "incremental")
      withClue(switched.body)(switched.status shouldBe 200)
      accept(id, token, """{"s":"c","n":2}""")
      previewS(id) shouldBe Vector(value, JsString("c"))
      // A run's answer holds the raw character too, so it is parsed as stored text is.
      val run = runReply(pipelineOver(id))
      run.status shouldBe 200
      StoredJson.parse(run.body).asJsObject.fields("rowCount") shouldBe JsNumber(2)
    }

    "be read in the stored shape by the next delivery and the next preview" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"n":1}""")
      val shape = JsObject("structPaths" -> JsArray(JsString(s"a$Nonchar")), "mapPaths" -> JsArray(), "untyped" -> JsArray()).compactPrint
      await(privilegedDb.run(sqlu"UPDATE source_row_state SET shape = $shape::jsonb WHERE data_source_id = $id")) shouldBe 1
      accept(id, token, """{"n":2}""")
      previewRows(id) should have size 2
    }

    "be read in a stored config" in {
      val config = s"""{"rootSelector":"a$Nonchar","syncMode":"incremental"}"""
      WebhookConfigCodec.decode(config).incremental shouldBe true
    }
  }

  "a value that could not be read back" should {
    "refuse the switch with nothing written, when it is a stored field name" in {
      // `\\u0000` and `\\ud800` as JSON escapes: jsonb takes neither in a shape.
      for (name <- Vector("o\\u0000", "o\\ud800")) withClue(name) {
        val (id, token) = newHook()
        accept(id, token, """{"o":{"a":1}}""")
        overwriteRows(id, s"""[{"$name":{"a":1}}]""")
        val reply = switchMode(id, "incremental")
        withClue(reply.body)(reply.status shouldBe 422)
        reply.json.fields("message") shouldBe JsString(
          "A field name in the rows this source holds has U+0000, U+FFFF or an unpaired surrogate, which cannot be stored and read back. " +
            "Switch again after a delivery has replaced these rows, or create a new source."
        )
        storedConfig(id) shouldBe JsObject.empty
        stateRows(id) shouldBe 0
      }
    }

    // A guard: ingest's own rule (HEL-604, `StorableJson`) is the same parse in both modes.
    "refuse a delivery to an incremental source and leave its rows and shape as they were" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"o":{"a":1}}""")
      val before = (storedPayloads(id), storedSchema(id))
      // `\\u....` reaches the server as a JSON escape; the last body holds the raw character.
      for (body <- Vector("{\"s\":\"\\u0000\"}", "{\"s\":\"\\uffff\"}", "{\"o\":{\"\\ud800\":1}}", s"""{"s":"$Nonchar"}"""))
        withClue(body)(post(id, token, body).status shouldBe 422)
      (storedPayloads(id), storedSchema(id)) shouldBe before
    }
  }
}
