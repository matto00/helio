package com.helio.api.routes.panels

import com.helio.api.routes.LayoutRouteFixtures
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.nio.file.{Files, Paths}

/** Server half of the client/server seam for the `group` panel kind (HEL-2028). The real create, members-PATCH and
 *  arrangement-PATCH routes run, their bodies are normalised (real ids become `g1`/`m1`/`m2`..., volatile fields are
 *  dropped) and must equal the JSON files of `shared-test-fixtures/panel-group`, which the web client's
 *  `groupSeam.test.ts` reads to prove it decodes exactly this wire shape. Set `HELIO_UPDATE_FIXTURES=1` to rewrite
 *  the fixtures after an intended change. sbt runs with cwd `backend/`. */
class PanelGroupSeamSpec extends ApplyProposalSpecBase with LayoutRouteFixtures {

  private val dir = Paths.get("../shared-test-fixtures/panel-group")

  private def normalise(v: JsValue, ids: Map[String, String]): JsValue = v match {
    case JsObject(fs) =>
      JsObject(fs.collect {
        case (k, x) if !Set("meta", "ownerId", "dashboardId").contains(k) =>
          k -> (if (k == "layoutVersion") JsNumber(0) else normalise(x, ids))
      })
    case JsArray(xs)  => JsArray(xs.map(normalise(_, ids)))
    case JsString(s)  => JsString(ids.getOrElse(s, s))
    case other        => other
  }

  private def check(name: String, body: JsValue, ids: Map[String, String]): Unit = {
    val actual = normalise(body, ids).prettyPrint + "\n"
    val file   = dir.resolve(name)
    if (sys.env.contains("HELIO_UPDATE_FIXTURES")) {
      Files.createDirectories(dir)
      Files.writeString(file, actual)
    }
    JsonParser(Files.readString(file)) shouldBe JsonParser(actual)
  }

  "the group routes" should {
    "write exactly the shared fixtures" in {
      val d = createDashboard("grp-seam")
      val Vector(m1, m2, m3) = Vector.fill(3)(createPanel(d))
      def members(ids: Seq[(String, String)]) = ids.map { case (id, role) => s"""{"panelId":"$id","role":"$role"}""" }.mkString("[", ",", "]")

      val created = send(Post("/api/panels", json(s"""{"dashboardId":"$d","title":"Story","type":"group","config":{"members":${members(Seq(m1 -> "hero", m2 -> "hero"))}}}"""))) {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject
      }
      val g  = created.fields("id").convertTo[String]
      val ids = Map(g -> "g1", m1 -> "m1", m2 -> "m2", m3 -> "m3")
      check("create-201.json", created.copy(fields = created.fields - "id"), ids)

      val membersPatched = send(Patch(s"/api/panels/$g", json(s"""{"config":{"members":${members(Seq(m1 -> "hero", m3 -> "body"))}}}"""))) {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject
      }
      check("members-patch-200.json", membersPatched.copy(fields = membersPatched.fields - "id"), ids)

      val arranged = send(Patch(s"/api/panels/$g", json("""{"config":{"arrangement":"media-left"}}"""))) {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject
      }
      check("arrangement-patch-200.json", arranged.copy(fields = arranged.fields - "id"), ids)
    }
  }
}
