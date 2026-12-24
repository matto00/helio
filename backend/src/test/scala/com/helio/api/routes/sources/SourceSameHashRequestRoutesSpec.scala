package com.helio.api.routes.sources

import com.helio.api._
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import com.helio.testsupport.{RequestCpu, SameHashNames}
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID

/** HEL-2221: the source request bodies that carry caller-chosen names (REST `headers` and `parameters`, `fieldOverrides`, a static dataset's columns, a
 *  dataset schema edit) answer 400 with the route's usual error body when more than 8 names share one hash code, quote no name, accept 8, and cost far less
 *  CPU than a hashed map of 16,000 of them. */
class SourceSameHashRequestRoutesSpec
    extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll with TempDirectorySupport with DataSourceRoutesFixtures {

  private val names9 = SameHashNames.sameHash(9)
  private val probe  = SameHashNames.sameHash(RequestCpu.Probe)
  private val Marker = "hash code"

  private def strMap(names: Seq[String]): JsObject = RequestCpu.jsonObject(names.map(_ -> (JsString("v"): JsValue)))

  private def connectorId(): String = await(connectorRepo.create(ownerId = testUser.id, name = s"c-${UUID.randomUUID()}", kind = "rest_api",
    baseUrl = "http://example.com", config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred")).id.value

  private def restBody(cid: String, extra: (String, JsValue)*): String =
    JsObject("name" -> JsString("S"), "type" -> JsString("rest_api"), "config" -> JsObject(Map("connectorId" -> JsString(cid)) ++ extra)).compactPrint

  private def postSource(body: String)(assertion: => Any): Unit =
    // The body is consumed: REST create holds its schema unit (a per-user slot in a JVM-wide pool) until the streamed body is written.
    Post("/api/sources", HttpEntity(ContentTypes.`application/json`, body)) ~> routes() ~> check { responseAs[String]; assertion }

  private def refused(): Unit = {
    status shouldBe StatusCodes.BadRequest
    val body = responseAs[String]
    body should include(Marker)
    names9.foreach(n => body should not include n)
  }

  "POST /api/sources" should {
    "refuse nine same-hash header names and parameter names, and accept eight" in {
      cleanDb(); val cid = connectorId()
      postSource(restBody(cid, "headers" -> strMap(names9)))(refused())
      postSource(restBody(cid, "parameters" -> strMap(names9)))(refused())
      postSource(restBody(cid, "headers" -> strMap(names9.take(8)))) { status shouldBe StatusCodes.Created }
      postSource(restBody(cid, "parameters" -> strMap(names9.take(8)))) { status shouldBe StatusCodes.Created }
    }

    "refuse nine same-hash field override names" in {
      cleanDb(); val cid = connectorId()
      val overrides = JsArray(names9.map(n => JsObject("name" -> JsString(n), "displayName" -> JsString("d"), "dataType" -> JsString("string"))).toVector)
      val body = JsObject("name" -> JsString("S"), "type" -> JsString("rest_api"), "config" -> JsObject("connectorId" -> JsString(cid)), "fieldOverrides" -> overrides)
      postSource(body.compactPrint)(refused())
    }

    "refuse 16,000 same-hash headers and parameters in a fraction of the CPU a hashed map costs" in {
      cleanDb(); val cid = connectorId()
      // Warm-up at the probe's own size with names that hash apart: JIT and class loading stay out of the figures below.
      postSource(restBody(cid, "headers" -> strMap(SameHashNames.plain(RequestCpu.Probe)))) { status shouldBe StatusCodes.Created }
      postSource(restBody(cid, "parameters" -> strMap(SameHashNames.plain(RequestCpu.Probe)))) { status shouldBe StatusCodes.Created }
      RequestCpu.belowHashedMap("source create, 16,000 same-hash headers", probe) { postSource(restBody(cid, "headers" -> strMap(probe)))(refused()) }
      RequestCpu.belowHashedMap("source create, 16,000 same-hash parameters", probe) { postSource(restBody(cid, "parameters" -> strMap(probe)))(refused()) }
    }
  }

  "POST /api/data-sources (static)" should {
    def staticBody(names: Seq[String]): String =
      JsObject("name" -> JsString("D"), "type" -> JsString("static"),
        "columns" -> JsArray(names.map(n => JsObject("name" -> JsString(n), "type" -> JsString("string"))).toVector), "rows" -> JsArray.empty).compactPrint

    def postStatic(names: Seq[String])(assertion: => Any): Unit =
      Post("/api/data-sources", HttpEntity(ContentTypes.`application/json`, staticBody(names))) ~> routes() ~> check { assertion }

    "refuse nine same-hash column names, accept eight, and refuse 16,000 quickly" in {
      cleanDb()
      postStatic(names9)(refused())
      postStatic(names9.take(8)) { status shouldBe StatusCodes.Created }
      postStatic(SameHashNames.plain(RequestCpu.Probe)) { status shouldBe StatusCodes.Created } // warm-up at the probe's size
      RequestCpu.belowHashedMap("static dataset create, 16,000 same-hash columns", probe) { postStatic(probe)(refused()) }
    }
  }

  "POST /api/data-sources (CSV, multipart)" should {
    def postCsv(names: Seq[String])(assertion: => Any): Unit = {
      val overrides = JsArray(names.map(n => JsObject("name" -> JsString(n), "displayName" -> JsString("d"), "dataType" -> JsString("string"))).toVector)
      val formData = Multipart.FormData(
        Multipart.FormData.BodyPart.Strict("name", HttpEntity(ContentTypes.`text/plain(UTF-8)`, "C")),
        Multipart.FormData.BodyPart.Strict("file", HttpEntity(ContentTypes.`text/plain(UTF-8)`, validCsv)),
        Multipart.FormData.BodyPart.Strict("fields", HttpEntity(ContentTypes.`application/json`, overrides.compactPrint))
      )
      Post("/api/data-sources", formData) ~> routes() ~> check { assertion }
    }

    "refuse nine same-hash field override names with 400 and accept eight for their hash codes" in {
      cleanDb()
      postCsv(names9)(refused())
      postCsv(names9.take(8)) { responseAs[String] should not include Marker }
    }
  }

  "POST /api/sources/infer and /api/sources/test (a bare url, no connector)" should {
    "refuse nine same-hash header names and parameter names with 400, never reaching the network" in {
      Seq("/api/sources/infer", "/api/sources/test").foreach { path =>
        Seq("headers", "parameters").foreach { field =>
          val body = JsObject("url" -> JsString("https://example.com/x"), field -> strMap(names9))
          Post(path, HttpEntity(ContentTypes.`application/json`, body.compactPrint)) ~> routes() ~> check { refused() }
        }
      }
    }
  }

  "PATCH /api/data-sources/:id/schema" should {
    def patchSchema(id: String, names: Seq[String])(assertion: => Any): Unit = {
      val body = JsObject("fields" -> JsArray(names.map(n => JsObject("name" -> JsString(n), "type" -> JsString("string"))).toVector))
      Patch(s"/api/data-sources/$id/schema", HttpEntity(ContentTypes.`application/json`, body.compactPrint)) ~> routes() ~> check { assertion }
    }

    "refuse nine same-hash field names, accept eight, and refuse 16,000 quickly" in {
      cleanDb()
      val id = createDatasetSource("Schema Edit", """[{"name": "a", "type": "string"}]""", "[]")
      patchSchema(id, names9)(refused())
      patchSchema(id, names9.take(8)) { status shouldBe StatusCodes.OK }
      patchSchema(id, SameHashNames.plain(RequestCpu.Probe)) { status shouldBe StatusCodes.OK } // warm-up at the probe's size
      RequestCpu.belowHashedMap("dataset schema edit, 16,000 same-hash fields", probe) { patchSchema(id, probe)(refused()) }
    }
  }
}
