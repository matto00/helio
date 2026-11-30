package com.helio.api.routes.pipelines

import com.helio.testsupport.{DraftSaveApiFixture, DraftSaveSeed}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import java.util.UUID
import spray.json._

/** HEL-1895: an insight-reads `400` from `POST /api/pipelines/:id/draft/save` names the subject Output by the key the client
 *  sent (the clientId of an Output the save creates, the stored id of an existing one), never by the id the server minted
 *  during the save (HEL-1733 D9; the lane messages did the same in HEL-1542). */
class DraftSaveInsightReadsRefusalSpec extends DraftSaveApiFixture {

  private val UuidShape = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}".r

  private def insightConfig(reads: String*): JsObject =
    JsObject("prompt" -> JsString("Summarise"), "reads" -> JsObject("outputs" -> JsArray(reads.map(JsString(_)).toVector)))

  private def seedInsight(seed: DraftSaveSeed, id: String, reads: String*): Unit =
    exec(
      s"""INSERT INTO outputs (id,pipeline_id,node_step_id,owner_id,name,kind,config,schema,position,created_at,updated_at,root_id) VALUES
          ('$id','${seed.pipeline}','${seed.t4}','${seed.owner}','$id','insight','${insightConfig(reads: _*).compactPrint}','[]',9,now(),now(),NULL)"""
    )

  "a created insight Output whose reads name an unknown Output" should {
    "400 naming the Output by its clientId, with only ids the request sent, and write nothing" in {
      val seed = seedPipeline()
      val (fingerprint, definition) = read(seed)
      val before = storedState(seed)
      val d = draftOf(fingerprint, definition)
      val unknown = UUID.randomUUID().toString
      val created = JsObject(
        "clientId" -> JsString("draft-out-1"), "name" -> JsString("Weekly"), "kind" -> JsString("insight"),
        "nodeStepId" -> JsString(seed.t4), "config" -> insightConfig(unknown)
      )
      val (code, body) = save(seed, userA, withOutputs(d, outputsOf(d) :+ created))
      withClue(body.compactPrint)(code shouldBe StatusCodes.BadRequest)
      val message = body.fields("message").convertTo[String]
      message should include("Output 'draft-out-1': reads.outputs must name")
      // The minted id is not otherwise observable (nothing is written): every UUID in the message is the request's own.
      withClue(message)(UuidShape.findAllIn(message).toSet shouldBe Set(unknown))
      storedState(seed) shouldBe before
    }
  }

  "an existing insight Output edited to read another insight" should {
    "400 naming both by their stored ids, and write nothing (guard: green before the change)" in {
      val seed = seedPipeline()
      val first  = seed.id("i1")
      val second = seed.id("i2")
      seedInsight(seed, first, seed.oa)
      seedInsight(seed, second, seed.oa)
      val (fingerprint, definition) = read(seed)
      val before = storedState(seed)
      val d = draftOf(fingerprint, definition)
      val outputs = replacing(outputsOf(d), first)(o => set(o, "config", insightConfig(second)))
      val (code, body) = save(seed, userA, withOutputs(d, outputs))
      withClue(body.compactPrint)(code shouldBe StatusCodes.BadRequest)
      val message = body.fields("message").convertTo[String]
      message should include(s"Output '$first': reads.outputs must name")
      message should include(second)
      storedState(seed) shouldBe before
    }
  }
}
