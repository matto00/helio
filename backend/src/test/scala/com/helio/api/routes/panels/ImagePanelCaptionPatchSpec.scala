package com.helio.api.routes.panels

import com.helio.api.routes.LayoutRouteFixtures
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import scala.collection.mutable

/** HEL-1588: an image panel's `config.caption` is stored by `PATCH /api/panels/:id` and by the `fields: ["config"]`
 *  batch update. Every case reads the stored value back through a fresh GET (and the dashboard export for the
 *  ticket's repro) AND checks the PATCH response's own `config`: the write path re-reads the row it just wrote, so
 *  both used to show the OLD caption, and the spec says they must agree. */
class ImagePanelCaptionPatchSpec extends ApplyProposalSpecBase with LayoutRouteFixtures {

  private val UrlA = "https://example.com/a.png"
  private val UrlB = "https://example.com/b.png"

  private def createImage(d: String, caption: Option[String]): String = {
    val cap = caption.fold("")(c => s""","caption":${JsString(c).compactPrint}""")
    send(Post("/api/panels", json(s"""{"dashboardId":"$d","title":"img","type":"image","config":{"imageUrl":"$UrlA","imageFit":"contain"$cap}}"""))) {
      status shouldBe StatusCodes.Created
      val id = responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
      dashboardOf(id) = d
      id
    }
  }

  /** PATCHes the panel's config and returns the response's `config`. */
  private def patch(id: String, config: String): JsObject =
    send(Patch(s"/api/panels/$id", json(s"""{"config":$config}"""))) {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("config").asJsObject
    }

  private def batch(id: String, config: String): Unit =
    send(Post("/api/panels/updateBatch", json(s"""{"fields":["config"],"panels":[{"id":"$id","config":$config}]}"""))) {
      status shouldBe StatusCodes.OK
    }

  private val dashboardOf = mutable.Map.empty[String, String]

  /** A fresh read of the stored panel through the dashboard's panel list (there is no single-panel GET). */
  private def configOfGet(id: String): JsObject =
    send(Get(s"/api/dashboards/${dashboardOf(id)}/panels")) {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("items").convertTo[Vector[JsObject]]
        .find(_.fields("id") == JsString(id)).get.fields("config").asJsObject
    }

  private def configOfExport(d: String, id: String): JsObject =
    send(Get(s"/api/dashboards/$d/export")) {
      responseAs[String].parseJson.asJsObject.fields("panels").convertTo[Vector[JsObject]]
        .find(_.fields("id") == JsString(id)).get.fields("config").asJsObject
    }

  private def caption(c: JsObject): Option[String] = c.fields.get("caption").collect { case JsString(s) => s }

  "PATCH /api/panels/:id on an image panel" should {
    "replace the caption together with imageUrl and imageFit (the ticket's repro), in the response, GET and export" in {
      val d = createDashboard("cap-patch-set")
      val id = createImage(d, Some("Old caption"))
      val response = patch(id, s"""{"imageUrl":"$UrlB","caption":"New caption","imageFit":"cover"}""")
      for (c <- Seq(response, configOfGet(id), configOfExport(d, id))) {
        caption(c) shouldBe Some("New caption")
        c.fields("imageUrl") shouldBe JsString(UrlB)
        c.fields("imageFit") shouldBe JsString("cover")
      }
    }
    "set a caption on a panel that had none" in {
      val id = createImage(createDashboard("cap-patch-first"), None)
      caption(patch(id, """{"caption":"First"}""")) shouldBe Some("First")
      caption(configOfGet(id)) shouldBe Some("First")
    }
    "leave the caption unchanged when caption is absent" in {
      val id = createImage(createDashboard("cap-patch-leave"), Some("Keep me"))
      val response = patch(id, s"""{"imageUrl":"$UrlB"}""")
      for (c <- Seq(response, configOfGet(id))) {
        caption(c) shouldBe Some("Keep me")
        c.fields("imageUrl") shouldBe JsString(UrlB)
      }
    }
    "clear the caption on null" in {
      val id = createImage(createDashboard("cap-patch-null"), Some("Gone"))
      caption(patch(id, """{"caption":null}""")) shouldBe None
      caption(configOfGet(id)) shouldBe None
    }
    "clear the caption on a blank string" in {
      val id = createImage(createDashboard("cap-patch-blank"), Some("Gone"))
      caption(patch(id, """{"caption":"   "}""")) shouldBe None
      caption(configOfGet(id)) shouldBe None
    }
  }

  "POST /api/panels/updateBatch with fields [config] on an image panel" should {
    "store a replaced caption" in {
      val id = createImage(createDashboard("cap-batch-set"), Some("Old caption"))
      batch(id, """{"caption":"New caption"}""")
      caption(configOfGet(id)) shouldBe Some("New caption")
    }
    "clear the caption on null" in {
      val id = createImage(createDashboard("cap-batch-null"), Some("Gone"))
      batch(id, """{"caption":null}""")
      caption(configOfGet(id)) shouldBe None
    }
    "clear the caption on a blank string" in {
      val id = createImage(createDashboard("cap-batch-blank"), Some("Gone"))
      batch(id, """{"caption":"   "}""")
      caption(configOfGet(id)) shouldBe None
    }
  }
}
