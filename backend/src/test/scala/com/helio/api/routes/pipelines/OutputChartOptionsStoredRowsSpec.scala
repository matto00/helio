package com.helio.api.routes.pipelines

import com.helio.testsupport.{DraftSaveApiFixture, DraftSaveSeed}
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods, StatusCode}
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1951 tasks 4.3 and the route half of 4.4. An Output written directly to the database with unknown `chartOptions`
 *  keys (what a pre-validation write left behind) keeps loading, serving rows, being placed by a panel and updating on
 *  an unrelated key; a PATCH touching `chartOptions` judges only what it changes (three cases); and the config the Output
 *  editor writes (`shared-test-fixtures/chart-options/editor-full.json`, the same file the frontend seam test compares the
 *  real editor against) is accepted by the real create route and read back unchanged. */
class OutputChartOptionsStoredRowsSpec extends DraftSaveApiFixture {

  private val legacyOptions = """{"bar":{"stacked":true,"stacking":"stacked"}}"""
  private val legacyConfig  = s"""{"chartType":"bar","chartOptions":$legacyOptions}"""

  private def call(method: HttpMethod, path: String, body: Option[JsObject] = None): (StatusCode, JsObject) =
    req(method, path, userA, body.map(_.compactPrint)) ~> routes ~> check { (status, responseAs[String].parseJson.asJsObject) }

  private def seedLegacy(seed: DraftSaveSeed): String = {
    val id = seed.id("lg")
    exec(s"""INSERT INTO outputs (id,pipeline_id,node_step_id,owner_id,name,kind,config,schema,position,created_at,updated_at,root_id)
             VALUES ('$id','${seed.pipeline}','${seed.t2}','$userA','legacy','chart','$legacyConfig','[]',9,now(),now(),NULL)""")
    id
  }

  private def storedOptions(id: String): JsValue = queryStrings(s"SELECT config->'chartOptions' FROM outputs WHERE id='$id'").head.parseJson
  private def patchOptions(id: String, options: String) =
    call(HttpMethods.PATCH, s"/api/outputs/$id", Some(JsObject("config" -> JsObject("chartOptions" -> options.parseJson))))

  "a stored Output holding an unknown chartOptions key" should {
    "load, serve rows, sit in a panel and take an unrelated PATCH, with chartOptions unchanged" in {
      val seed = seedPipeline(); val id = seedLegacy(seed)
      val panel = seed.id("lgp")
      exec(s"""INSERT INTO panels (id,dashboard_id,title,created_by,created_at,last_updated,appearance,owner_id,kind,output_id)
               VALUES ('$panel','${seed.d1}','legacy','u',now(),now(),'${DraftSaveSeed.PanelAppearance}','$userA','output','$id')""")
      val (getCode, got) = call(HttpMethods.GET, s"/api/outputs/$id")
      getCode.intValue shouldBe 200
      got.fields("config").asJsObject.fields("chartOptions") shouldBe legacyOptions.parseJson
      call(HttpMethods.GET, s"/api/outputs/$id/rows")._1.intValue should be < 300
      val (panelsCode, panels) = call(HttpMethods.GET, s"/api/dashboards/${seed.d1}/panels")
      panelsCode.intValue shouldBe 200
      panels.compactPrint should include(panel)
      val (patchCode, patched) = call(HttpMethods.PATCH, s"/api/outputs/$id", Some(JsObject("config" -> JsObject("annotation" -> JsString("note")))))
      patchCode.intValue shouldBe 200
      patched.fields("config").asJsObject.fields("chartOptions") shouldBe legacyOptions.parseJson
      storedOptions(id) shouldBe legacyOptions.parseJson
    }

    "accept a PATCH re-sending the stored unknown key unchanged with a valid change beside it" in {
      val seed = seedPipeline(); val id = seedLegacy(seed)
      patchOptions(id, """{"bar":{"stacked":true,"stacking":"normalized"}}""")._1.intValue shouldBe 200
      storedOptions(id) shouldBe """{"bar":{"stacked":true,"stacking":"normalized"}}""".parseJson
    }

    "refuse a PATCH changing the stored unknown key, naming its path, and write nothing" in {
      val seed = seedPipeline(); val id = seedLegacy(seed)
      val (code, body) = patchOptions(id, """{"bar":{"stacked":false,"stacking":"stacked"}}""")
      code.intValue shouldBe 400
      body.fields("message").convertTo[String] should include("chartOptions.bar.stacked")
      storedOptions(id) shouldBe legacyOptions.parseJson
    }

    "accept a PATCH of chartOptions that omits the unknown key, which then no longer holds it" in {
      val seed = seedPipeline(); val id = seedLegacy(seed)
      patchOptions(id, """{"bar":{"stacking":"none"}}""")._1.intValue shouldBe 200
      storedOptions(id) shouldBe """{"bar":{"stacking":"none"}}""".parseJson
    }

    "accept null clearing the stored unknown key" in {
      val seed = seedPipeline(); val id = seedLegacy(seed)
      patchOptions(id, """{"bar":{"stacked":null,"stacking":"stacked"}}""")._1.intValue shouldBe 200
    }
  }

  "the config the Output editor writes (shared fixture editor-full.json)" should {
    "be accepted by the create route and read back unchanged" in {
      val seed    = seedPipeline()
      val options = JsonParser(Files.readString(Paths.get("../shared-test-fixtures/chart-options/editor-full.json")))
      val config  = JsObject("chartType" -> JsString("bar"), "chartOptions" -> options)
      val (code, created) = call(HttpMethods.POST, s"/api/pipelines/${seed.pipeline}/outputs",
        Some(JsObject("kind" -> JsString("chart"), "name" -> JsString("editor"), "nodeStepId" -> JsString(seed.t2), "config" -> config)))
      withClue(created.compactPrint)(code.intValue shouldBe 201)
      val id = created.fields("id").convertTo[String]
      storedOptions(id) shouldBe options
      call(HttpMethods.GET, s"/api/outputs/$id")._2.fields("config").asJsObject.fields("chartOptions") shouldBe options
    }
  }
}
