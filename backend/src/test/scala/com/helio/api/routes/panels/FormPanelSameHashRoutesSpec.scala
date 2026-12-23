package com.helio.api.routes.panels

import com.helio.api.routes.proposals.ApplyProposalSpecBase
import com.helio.testsupport.SameHashNames
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2221: a form panel whose config names more than 8 `sourceField`s sharing one hash code is refused (400, the plain `ErrorResponse`, no name quoted); 8 are
 *  accepted. */
class FormPanelSameHashRoutesSpec extends ApplyProposalSpecBase {

  private val names9 = SameHashNames.sameHash(9)

  private def createDashboard(name: String): String =
    Post("/api/dashboards", json(s"""{"name":"$name"}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
    }

  private def body(dashboardId: String, sourceFields: Seq[String]): String = {
    val fields = JsArray(sourceFields.map(n => JsObject("sourceField" -> JsString(n), "control" -> JsString("text")): JsValue).toVector).compactPrint
    s"""{"dashboardId":"$dashboardId","title":"Same Hash Form","type":"form",
       |"config":{"dataSourceId":"$datasetSourceId","fields":$fields,"submit":{"writeMode":"append"}}}""".stripMargin
  }

  "POST /api/panels (form)" should {
    "refuse nine same-hash sourceFields with 400 and no name, and not refuse eight for their hash codes" in {
      val dashboardId = createDashboard("Same Hash Form Target")
      Post("/api/panels", json(body(dashboardId, names9))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        val text = responseAs[String]
        text should include("hash code")
        names9.foreach(n => text should not include n)
      }
      Post("/api/panels", json(body(dashboardId, names9.take(8)))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        // The eight names are not declared by the dataset, so the panel is refused for THAT, never for their hash codes.
        responseAs[String] should not include "hash code"
      }
    }
  }
}
