package com.helio.api

import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2083 D2: an image canvas is persisted only when its upload is owned by the DASHBOARD OWNER, on every write path
 *  (PATCH by owner and editor, import, duplicate; rollback and undo are in `DashboardImageCanvasRestoreSpec`). One fixed
 *  message for a foreign and a missing upload, written nothing, and a viewer is `403` before the guard is consulted. */
class ApiRoutesDashboardImageCanvasSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  private val Fixed = "canvas.uploadId does not name an image you can use as this dashboard's background"

  private def json(body: String) = HttpEntity(ContentTypes.`application/json`, body)

  private def upload(owner: String): String = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO image_uploads (id, owner_id, storage_key, mime_type, filename, size_bytes)
                        VALUES ($id, $owner::uuid, ${"k-" + id}, 'image/png', 'a.png', 1)"""))
    id
  }

  private def image(id: String, fit: String = "cover") = s"""{"kind":"image","uploadId":"$id","fit":"$fit"}"""

  private def body(canvas: Option[String]) =
    s"""{"appearance":{"background":"transparent","gridBackground":"transparent"${canvas.fold("")(c => s""","canvas":$c""")}}}"""

  private def newDashboard(): String = {
    var id = ""
    Post("/api/dashboards", CreateDashboardRequest(Some("Img"))) ~> routes() ~> check { id = responseAs[DashboardResponse].id }
    id
  }

  private def grant(id: String, role: String): Unit =
    Post(s"/api/dashboards/$id/permissions", json(s"""{"granteeId":"$otherUserId","role":"$role"}""")) ~> routes() ~> check {
      status shouldBe StatusCodes.Created
    }

  private def storedAppearance(id: String): String =
    await(db.run(sql"SELECT appearance FROM dashboards WHERE id = $id".as[String])).head

  private def seedCanvas(id: String, canvas: String): Unit =
    await(db.run(sqlu"""UPDATE dashboards SET appearance = ${s"""{"background":"transparent","gridBackground":"transparent","canvas":$canvas}"""} WHERE id = $id"""))

  "an image canvas" should {
    "be stored and returned for the owner's own upload" in {
      cleanDb()
      val id = newDashboard()
      val up = upload(testUserId)
      Patch(s"/api/dashboards/$id", json(body(Some(image(up))))) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("appearance").asJsObject.fields("canvas") shouldBe image(up).parseJson
      }
    }

    "refuse a foreign and a missing upload with the one fixed 400 and write nothing" in {
      cleanDb()
      val id      = newDashboard()
      val before  = storedAppearance(id)
      val foreign = upload(otherUserId)
      Seq(foreign, UUID.randomUUID().toString).foreach { up =>
        Patch(s"/api/dashboards/$id", json(body(Some(image(up))))) ~> routes() ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[String] should include(Fixed)
        }
      }
      storedAppearance(id) shouldBe before
    }

    "400 naming fit or uploadId for an invalid image canvas" in {
      cleanDb()
      val id = newDashboard()
      val up = upload(testUserId)
      Seq("fit" -> image(up, "stretch"), "uploadId" -> image(s"/api/uploads/image/$up")).foreach { case (field, c) =>
        Patch(s"/api/dashboards/$id", json(body(Some(c)))) ~> routes() ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[String] should include(field)
        }
      }
    }

    "refuse an editor's own upload but accept the editor resending the stored canvas" in {
      cleanDb()
      val id       = newDashboard()
      val ownerUp  = upload(testUserId)
      val editorUp = upload(otherUserId)
      Patch(s"/api/dashboards/$id", json(body(Some(image(ownerUp))))) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      grant(id, "editor")
      Patch(s"/api/dashboards/$id", json(body(Some(image(editorUp))))) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include(Fixed)
      }
      Patch(s"/api/dashboards/$id", json(body(Some(image(ownerUp, "contain"))))) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    "give a viewer the same 403 for an owner's, a foreign and a missing upload" in {
      cleanDb()
      val id = newDashboard()
      grant(id, "viewer")
      val ids = Seq(upload(testUserId), upload(otherUserId), UUID.randomUUID().toString)
      val before = storedAppearance(id)
      ids.foreach { up =>
        Patch(s"/api/dashboards/$id", json(body(Some(image(up))))) ~> otherUserRoutes() ~> check {
          status shouldBe StatusCodes.Forbidden
          responseAs[String] should not include "uploadId"
        }
      }
      storedAppearance(id) shouldBe before
    }

    "import: own upload round-trips, a foreign upload is 400 and creates no dashboard" in {
      cleanDb()
      val id = newDashboard()
      val up = upload(testUserId)
      Patch(s"/api/dashboards/$id", json(body(Some(image(up))))) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      var snapshot = ""
      Get(s"/api/dashboards/$id/export") ~> routes() ~> check { snapshot = responseAs[String] }
      Post("/api/dashboards/import", json(snapshot)) ~> routes() ~> check { status shouldBe StatusCodes.Created }
      val count = await(db.run(sql"SELECT count(*) FROM dashboards".as[Int])).head
      Post("/api/dashboards/import", json(snapshot)) ~> otherUserRoutes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include(Fixed)
      }
      await(db.run(sql"SELECT count(*) FROM dashboards".as[Int])).head shouldBe count
    }

    "duplicate keeps an owned image and is refused over a seeded foreign canvas" in {
      cleanDb()
      val id = newDashboard()
      val up = upload(testUserId)
      Patch(s"/api/dashboards/$id", json(body(Some(image(up))))) ~> routes() ~> check { status shouldBe StatusCodes.OK }
      Post(s"/api/dashboards/$id/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("dashboard").asJsObject.fields("appearance").asJsObject.fields("canvas") shouldBe image(up).parseJson
      }
      val before = await(db.run(sql"SELECT count(*) FROM dashboards".as[Int])).head
      seedCanvas(id, image(upload(otherUserId)))
      Post(s"/api/dashboards/$id/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include(Fixed)
      }
      await(db.run(sql"SELECT count(*) FROM dashboards".as[Int])).head shouldBe before
    }
  }
}
