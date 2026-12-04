package com.helio.api.routes.pipelines

import com.helio.testsupport.{DraftSaveApiFixture, DraftSaveSeed}
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods, StatusCode}
import spray.json._
import spray.json.DefaultJsonProtocol._

/** HEL-1951 task 4.2: an unknown `chartOptions` key is rejected with a 400 naming `chartOptions.bar.stacked` on every
 *  Output config write path (create, PATCH, single-call pipeline create, patch-set output create and update, draft
 *  save), through the real route tree over a non-BYPASSRLS pool, and nothing is written. Rejections never echo a
 *  request value. */
class OutputChartOptionsWriteSurfacesSpec extends DraftSaveApiFixture {

  private val Path       = "chartOptions.bar.stacked"
  private val Sentinel   = "SECRET-VALUE-1951"
  private val typoConfig = JsObject("chartType" -> JsString("bar"), "chartOptions" -> JsObject("bar" -> JsObject("stacked" -> JsString(Sentinel))))
  private val goodConfig = JsObject("chartType" -> JsString("bar"), "chartOptions" -> JsObject("bar" -> JsObject("stacking" -> JsString("stacked"))))

  private def call(method: HttpMethod, path: String, body: Option[JsObject] = None): (StatusCode, String) =
    req(method, path, userA, body.map(_.compactPrint)) ~> routes ~> check { (status, responseAs[String]) }

  private def seedChart(seed: DraftSaveSeed, config: JsObject = goodConfig): String = {
    val id = seed.id("ch")
    exec(s"""INSERT INTO outputs (id,pipeline_id,node_step_id,owner_id,name,kind,config,schema,position,created_at,updated_at,root_id)
             VALUES ('$id','${seed.pipeline}','${seed.t2}','$userA','chart','chart','${config.compactPrint}','[]',9,now(),now(),NULL)""")
    id
  }

  private def storedConfig(id: String): String = queryStrings(s"SELECT config::text FROM outputs WHERE id='$id'").head
  private def outputCount(seed: DraftSaveSeed): Int = queryStrings(s"SELECT count(*) FROM outputs WHERE pipeline_id='${seed.pipeline}'").head.toInt

  private def assertRefused(code: StatusCode, body: String): Unit = {
    withClue(body)(code.intValue shouldBe 400)
    body should include(Path)
    body should not include Sentinel
  }

  "POST /api/pipelines/:id/outputs" should {
    "400 naming chartOptions.bar.stacked, without echoing the value, writing nothing" in {
      val seed = seedPipeline(); val before = outputCount(seed)
      val (code, body) = call(HttpMethods.POST, s"/api/pipelines/${seed.pipeline}/outputs", Some(JsObject("kind" -> JsString("chart"), "name" -> JsString("typo"), "nodeStepId" -> JsString(seed.t2), "config" -> typoConfig)))
      assertRefused(code, body)
      outputCount(seed) shouldBe before
    }
  }

  "PATCH /api/outputs/:id" should {
    "400 naming chartOptions.bar.stacked and leave the stored config unchanged" in {
      val seed = seedPipeline(); val id = seedChart(seed); val before = storedConfig(id)
      val (code, body) = call(HttpMethods.PATCH, s"/api/outputs/$id", Some(JsObject("config" -> JsObject("chartOptions" -> typoConfig.fields("chartOptions")))))
      assertRefused(code, body)
      storedConfig(id) shouldBe before
    }
  }

  "single-call POST /api/pipelines" should {
    "400 naming chartOptions.bar.stacked, creating no pipeline" in {
      val seed = seedPipeline(); val name = s"typo-${seed.prefix}"
      val body = JsObject("name" -> JsString(name), "roots" -> JsArray(JsObject("sourceId" -> JsString(seed.ds1))),
        "outputs" -> JsArray(JsObject("kind" -> JsString("chart"), "name" -> JsString("o"), "config" -> typoConfig)))
      val (code, resp) = call(HttpMethods.POST, "/api/pipelines", Some(body))
      assertRefused(code, resp)
      queryStrings(s"SELECT count(*) FROM pipelines WHERE name='$name'").head shouldBe "0"
    }
  }

  "POST /api/patch-sets/apply" should {
    "refuse an output create naming chartOptions.bar.stacked, creating no Output" in {
      val seed = seedPipeline(); val before = outputCount(seed)
      val edit = JsObject("target" -> JsObject("kind" -> JsString("output"), "parentId" -> JsString(seed.pipeline)), "op" -> JsString("create"),
        "patch" -> JsObject("name" -> JsString("typo"), "kind" -> JsString("chart"), "nodeStepId" -> JsString(seed.t2), "config" -> typoConfig))
      val (code, body) = call(HttpMethods.POST, "/api/patch-sets/apply", Some(JsObject("edits" -> JsArray(edit))))
      body should include(Path)
      body should not include Sentinel
      outputCount(seed) shouldBe before
      code.intValue shouldBe 400
    }

    "refuse an output update naming chartOptions.bar.stacked, leaving the config unchanged" in {
      val seed = seedPipeline(); val id = seedChart(seed); val before = storedConfig(id)
      val edit = JsObject("target" -> JsObject("kind" -> JsString("output"), "id" -> JsString(id)), "op" -> JsString("update"),
        "patch" -> JsObject("config" -> JsObject("chartOptions" -> typoConfig.fields("chartOptions"))))
      val (code, body) = call(HttpMethods.POST, "/api/patch-sets/apply", Some(JsObject("edits" -> JsArray(edit))))
      body should include(Path)
      body should not include Sentinel
      storedConfig(id) shouldBe before
      // The existing patch-set contract: an edit failure after admission is a 200 with `edits: []` and a `failure`.
      code.intValue shouldBe 200
      body.parseJson.asJsObject.fields("edits") shouldBe JsArray.empty
      body.parseJson.asJsObject.fields("failure").convertTo[String] should include(Path)
    }
  }

  "POST /api/pipelines/:id/draft/save" should {
    "400 a new Output naming chartOptions.bar.stacked, writing nothing" in {
      val seed = seedPipeline(); val (fp, definition) = read(seed); val before = storedState(seed)
      val fresh = JsObject("clientId" -> JsString("nc"), "name" -> JsString("nc"), "kind" -> JsString("chart"), "nodeStepId" -> JsString(seed.t2), "config" -> typoConfig)
      val draft = withOutputs(draftOf(fp, definition), outputsOf(draftOf(fp, definition)) :+ fresh)
      val (code, body) = save(seed, userA, draft)
      assertRefused(code, body.compactPrint)
      storedState(seed) shouldBe before
    }

    "400 an Output config change naming chartOptions.bar.stacked, writing nothing" in {
      val seed = seedPipeline(); val id = seedChart(seed); val (fp, definition) = read(seed); val before = storedState(seed)
      val draft0 = draftOf(fp, definition)
      val draft  = withOutputs(draft0, replacing(outputsOf(draft0), id)(o => set(o, "config", typoConfig)))
      val (code, body) = save(seed, userA, draft)
      assertRefused(code, body.compactPrint)
      storedState(seed) shouldBe before
    }
  }
}
