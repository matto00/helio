package com.helio.api.routes.dashboards

import com.helio.api.protocols.dashboards.DashboardSnapshotPayload
import com.helio.api.routes.proposals.ApplyProposalSpecBase
import com.helio.domain.engine.RequestNameLimits
import com.helio.testsupport.SameHashNames
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** Bounds of the dashboard import, layout write and layout repair routes. */
class DashboardImportBoundsSpec extends ApplyProposalSpecBase {

  private val Breakpoints = Vector("lg", "md", "sm", "xs")
  private val EmptyLayout = """{"lg":[],"md":[],"sm":[],"xs":[]}"""

  private def message: String = responseAs[String].parseJson.asJsObject.fields("message").convertTo[String]

  private def item(id: String, x: Int, y: Int, w: Int = 1, h: Int = 1): JsValue =
    JsObject("panelId" -> JsString(id), "x" -> JsNumber(x), "y" -> JsNumber(y), "w" -> JsNumber(w), "h" -> JsNumber(h))

  private def layout(items: Map[String, Seq[JsValue]]): JsObject =
    JsObject(Breakpoints.map(bp => bp -> (JsArray(items.getOrElse(bp, Nil).toVector): JsValue)).toMap)

  private def panel(id: String, kind: String = "divider", config: JsObject = JsObject()): JsValue =
    JsObject("snapshotId" -> JsString(id), "title" -> JsString("t"), "type" -> JsString(kind), "appearance" -> JsObject(), "config" -> config)

  private def group(id: String, members: Seq[String]): JsValue =
    panel(id, "group", JsObject("members" -> JsArray(members.map(m => JsObject("panelId" -> JsString(m))).toVector)))

  private def snapshot(panels: Seq[JsValue], items: Map[String, Seq[JsValue]] = Map.empty): String =
    JsObject(
      "version"   -> JsNumber(DashboardSnapshotPayload.CurrentVersion),
      "dashboard" -> JsObject("name" -> JsString("bounds"), "appearance" -> JsObject(), "layout" -> layout(items)),
      "panels"    -> JsArray(panels.toVector)
    ).compactPrint

  private def importing(body: String) =
    Post("/api/dashboards/import", json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def export(dashboardId: String): JsObject =
    Get(s"/api/dashboards/$dashboardId/export").addHeader(sessionCookie) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject
    }

  private def imported(body: String): String =
    importing(body) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("id").convertTo[String]
    }

  private def refusedForNames(body: String, names: Seq[String]) = {
    val before = dashboardCount()
    importing(body) ~> routes ~> check {
      status shouldBe StatusCodes.BadRequest
      message shouldBe RequestNameLimits.Message
      names.filter(responseAs[String].contains) shouldBe empty
    }
    dashboardCount() shouldBe before
  }

  private def repair(id: String, items: Map[String, Seq[JsValue]]) =
    Post(s"/api/dashboards/$id/layout/repair", json(JsObject(items.map { case (k, v) => k -> (JsArray(v.toVector): JsValue) }).compactPrint))
      .addHeader(sessionCookie).addHeader(csrfHeader)

  private def write(id: String, items: Map[String, Seq[JsValue]]) =
    Patch(
      s"/api/dashboards/$id",
      json(JsObject("layout" -> JsObject(items.map { case (k, v) => k -> (JsArray(v.toVector): JsValue) })).compactPrint)
    ).addHeader(sessionCookie).addHeader(csrfHeader)

  /** A dashboard whose stored xs holds two items on one cell, so the repair route acts on a replacement of it. */
  private def overlappingStored(name: String): String =
    seedDashboardWithLayout(name, userId, layout(Map("xs" -> Seq(item("a", 0, 0), item("b", 0, 0)))).compactPrint)

  private def stacked(ids: Seq[String]): Seq[JsValue] = ids.zipWithIndex.map { case (id, i) => item(id, 0, i) }

  "POST /api/dashboards/import" should {
    "refuse panel ids over the name limit" in {
      val ids = SameHashNames.sameHash(9)
      refusedForNames(snapshot(ids.map(panel(_))), ids)
    }

    "refuse layout ids over the name limit, counting every breakpoint together" in {
      val ids = SameHashNames.sameHash(9)
      refusedForNames(snapshot(Seq(panel("p")), Map("lg" -> stacked(ids.take(5)), "xs" -> stacked(ids.drop(5)))), ids)
    }

    "count panel ids and group member ids together" in {
      val ids = SameHashNames.sameHash(9)
      refusedForNames(snapshot(ids.take(5).map(panel(_)) :+ group("g", ids.drop(5))), ids)
    }

    "create a dashboard whose ids are exactly at the limit" in {
      val ids = SameHashNames.sameHash(8)
      imported(snapshot(ids.map(panel(_)), Map("lg" -> stacked(ids), "xs" -> stacked(ids))))
    }

    "give the same dashboard back from an export of an imported one" in {
      val panels = Seq(
        panel("out", "output", JsObject("outputId" -> JsString(pipelineOutputId))),
        panel("one", "text"),
        panel("two", "text"),
        group("grp", Seq("one", "two"))
      )
      val items = Breakpoints.map(bp => bp -> Seq(item("out", 0, 0), item("grp", 0, 1))).toMap

      /** Panel ids replaced by the panel's position, so two exports compare whatever ids they were given. */
      def withoutIds(exported: JsObject): String = {
        val ids = exported.fields("panels").convertTo[Vector[JsObject]].map(_.fields("snapshotId").convertTo[String])
        ids.zipWithIndex.foldLeft(exported.compactPrint) { case (text, (id, i)) => text.replace("\"" + id + "\"", "\"#" + i + "\"") }
      }

      val first  = export(imported(snapshot(panels, items)))
      val second = export(imported(first.compactPrint))
      withoutIds(second) shouldBe withoutIds(first)
      second.fields("panels").convertTo[Vector[JsValue]].size shouldBe panels.size
      second.fields("dashboard").asJsObject.fields("layout").asJsObject.fields("xs").convertTo[Vector[JsValue]].size shouldBe 2
    }
  }

  "a layout write and a layout repair" should {
    "refuse item ids over the name limit, counted without surrounding spaces, and store nothing" in {
      // Padded by different amounts: as sent the ids differ in hash code, as stored they share one.
      val padded = SameHashNames.sameHash(9).zipWithIndex.map { case (id, i) => " " * i + id }
      val id     = overlappingStored("bounds-names")
      val before = storedLayoutJson(id)
      val items  = Map("xs" -> stacked(padded.take(5)), "lg" -> stacked(padded.drop(5)))
      Seq(write(id, items), repair(id, items)).foreach { request =>
        request ~> routes ~> check {
          status shouldBe StatusCodes.BadRequest
          message shouldBe RequestNameLimits.Message
        }
      }
      storedLayoutJson(id) shouldBe before
    }
  }

  "a refused layout repair" should {
    "stay short when a long id overlaps many items" in {
      val id    = overlappingStored("bounds-long-id")
      val items = item("z" * 20000, 0, 0, 1, 40) +: (0 until 40).map(i => item(s"p$i", 0, i))
      repair(id, Map("xs" -> items)) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        message should startWith("Layout repair rejected: breakpoint 'xs': panels '" + "z" * 100 + "...' and 'p0' overlap; ")
        message should endWith("; and 30 more")
        message.length should be < 3000
      }
    }

    "show ten unknown panels, each shortened" in {
      val id      = overlappingStored("bounds-unknown")
      val unknown = ("y" * 20000) +: (1 until 13).map(i => s"gone-$i")
      repair(id, Map("xs" -> stacked(unknown))) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        message shouldBe "Layout repair rejected: breakpoint 'xs' references unknown panels " +
          (("y" * 100 + "...") +: (1 until 10).map(i => s"gone-$i")).mkString(", ") + ", and 3 more"
      }
    }
  }
}
