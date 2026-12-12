package com.helio.services.assistant

import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.infrastructure.persistence.sources.ImageUploadRepository
import com.helio.services.auth.AccessChecker
import com.helio.services.dashboards.DashboardService
import org.mockito.Mockito.{mock, when}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Future

/** HEL-2084 D2a: the workspace assistant's `propose_dashboard` tool accepts an `appearance` and validates it through the
 *  same `DashboardProposalService.validate` as the HTTP routes, so a foreign image upload is refused with the PATCH
 *  route's fixed message and no proposal is captured. */
class AssistantProposeDashboardBackgroundSpec extends AnyWordSpec with Matchers with AssistantToolExecutorSupport {

  private val Fixed = "canvas.uploadId does not name an image you can use as this dashboard's background"
  private val upload = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90"

  private def executorWithUploadOwned(owned: Boolean): AssistantToolExecutor = {
    val uploads = mock(classOf[ImageUploadRepository])
    when(uploads.existsOwnedBy(upload, ownerId)).thenReturn(Future.successful(owned))
    val repo = mock(classOf[DashboardRepository])
    when(repo.imageUploads).thenReturn(uploads)
    val service = new DashboardService(repo, mock(classOf[AccessChecker]), outputRepo = mock(classOf[OutputRepository]))
    newExecutor(dashboardService = service)
  }

  private val input: JsValue =
    s"""{"dashboardName":"Sales","panels":[],"appearance":{"background":"#20232f","gridBackground":"#263040","canvas":{"kind":"image","uploadId":"$upload","fit":"cover"}}}""".parseJson

  "execute(\"propose_dashboard\") with an appearance" should {

    "refuse an image upload the user does not own, capturing nothing" in {
      val executor = executorWithUploadOwned(owned = false)
      await(executor.execute("propose_dashboard", input)) shouldBe Left(Fixed)
      executor.proposal shouldBe None
      executor.proposeValidationFailures shouldBe 1
    }

    "accept an own image upload and echo the appearance back" in {
      val executor = executorWithUploadOwned(owned = true)
      val result   = await(executor.execute("propose_dashboard", input))
      result shouldBe a[Right[_, _]]
      result.toOption.get.parseJson.asJsObject.fields("appearance") shouldBe input.asJsObject.fields("appearance")
      executor.proposal should not be None
    }
  }
}
