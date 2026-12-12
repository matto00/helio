package com.helio.services.dashboards

import com.helio.domain.model.{DashboardCanvas, UserId}
import com.helio.infrastructure.persistence.sources.ImageUploadRepository

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2083 D2: the one ownership rule for an image canvas. It may be persisted on a dashboard only when its upload is
 *  owned by the DASHBOARD OWNER (the stored owner, or the user a new dashboard is created for), never the caller and
 *  never anything from the request. Non-image canvases pass without a query. One fixed message covers a missing and a
 *  foreign upload, so a `400` is not an existence oracle for upload ids. */
private[services] final class DashboardCanvasUploadGuard(uploads: ImageUploadRepository)(implicit ec: ExecutionContext) {

  def check(canvas: Option[DashboardCanvas], dashboardOwner: UserId): Future[Either[String, Unit]] =
    canvas match {
      case Some(DashboardCanvas.Image(uploadId, _)) =>
        uploads.existsOwnedBy(uploadId, dashboardOwner).map { owned =>
          if (owned) Right(()) else Left(DashboardCanvasUploadGuard.Message)
        }
      case _ => Future.successful(Right(()))
    }
}

private[services] object DashboardCanvasUploadGuard {
  val Message: String = "canvas.uploadId does not name an image you can use as this dashboard's background"
}
