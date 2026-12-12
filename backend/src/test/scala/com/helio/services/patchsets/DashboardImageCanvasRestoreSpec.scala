package com.helio.services.patchsets

import com.helio.api.http.{AccessCheckerImpl, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.api.{ApiRoutesSupport, DashboardResponse, JsonProtocols}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.services.ServiceError
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.LayoutWritePolicy
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.UUID

/** HEL-2083 D2: patch-set rollback and undo restore a dashboard appearance through `DashboardService.update` with
 *  `RestorePriorStored`. The API cannot produce a stored foreign-upload canvas, so these tests seed one directly in the
 *  DB; the restore is then refused with the fixed `400` and writes nothing. A restore of an owned canvas succeeds. */
class DashboardImageCanvasRestoreSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiRoutesSupport {

  private val Fixed = "canvas.uploadId does not name an image you can use as this dashboard's background"

  private def upload(owner: String): String = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO image_uploads (id, owner_id, storage_key, mime_type, filename, size_bytes)
                        VALUES ($id, $owner::uuid, ${"k-" + id}, 'image/png', 'a.png', 1)"""))
    id
  }

  private def seed(ownerUpload: String): String = {
    val id = UUID.randomUUID().toString
    val appearance = s"""{"background":"transparent","gridBackground":"transparent","canvas":{"kind":"image","uploadId":"$ownerUpload","fit":"cover"}}"""
    await(db.run(sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
                        VALUES ($id, 'Restore', $testUserId, now(), now(), $appearance,
                                '{"lg":[],"md":[],"sm":[],"xs":[]}', ${testUserId}::uuid)"""))
    id
  }

  private def service(): DashboardService = {
    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value)))
    )
    new DashboardService(dashboardRepo, new AccessCheckerImpl(permissionRepo, registry), outputRepo = new OutputRepository(ctx))
  }

  private def stored(id: String): String = await(db.run(sql"SELECT appearance FROM dashboards WHERE id = $id".as[String])).head

  "restoring a dashboard appearance" should {
    "be refused with the fixed 400 for a seeded foreign upload, by rollback and by undo" in {
      cleanDb()
      val foreign = upload(otherUserId)
      val id      = seed(foreign)
      val prior   = await(dashboardRepo.findByIdInternal(DashboardId(id))).get
      prior.appearance.canvas shouldBe Some(DashboardCanvas.Image(foreign, "cover"))
      val before = stored(id)
      val rollback = PatchSetApplyRollback.fullDashboardInverse(prior)
      val undo     = PatchSetUndoInverse.fullDashboardInverse(DashboardResponse.fromDomain(prior))
      Seq("rollback" -> rollback, "undo" -> undo).foreach { case (name, inverse) =>
        withClue(name) {
          await(service().update(DashboardId(id), inverse, testUser, LayoutWritePolicy.RestorePriorStored)) match {
            case Left(ServiceError.BadRequest(m)) => m should include(Fixed)
            case other                            => fail(s"expected the fixed BadRequest, got $other")
          }
        }
      }
      stored(id) shouldBe before
    }

    "succeed for an upload the dashboard owner owns" in {
      cleanDb()
      val own   = upload(testUserId)
      val id    = seed(own)
      val prior = await(dashboardRepo.findByIdInternal(DashboardId(id))).get
      await(service().update(DashboardId(id), PatchSetApplyRollback.fullDashboardInverse(prior), testUser, LayoutWritePolicy.RestorePriorStored)).isRight shouldBe true
      await(service().update(DashboardId(id), PatchSetUndoInverse.fullDashboardInverse(DashboardResponse.fromDomain(prior)), testUser, LayoutWritePolicy.RestorePriorStored)).isRight shouldBe true
    }
  }
}
