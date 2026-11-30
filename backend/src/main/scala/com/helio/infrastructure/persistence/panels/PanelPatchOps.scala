package com.helio.infrastructure.persistence.panels

import com.helio.domain.model._
import com.helio.domain.panels._
import com.helio.infrastructure.persistence.dashboards.DashboardWriteSite
import slick.jdbc.PostgresProfile.api._
import spray.json.JsValue

import java.time.Instant
import scala.concurrent.Future

/** The single-panel PATCH write, extracted from [[PanelRepository]] to keep that file inside its size budget. */
trait PanelPatchOps { self: PanelRepository =>

  import PanelRepository._

  /** Writes a validated PATCH (title, appearance, typed config) in ONE privileged transaction (HEL-1889): the grant
   *  re-check runs first, so a revoke or downgrade between the service's admission and this write refuses the whole
   *  PATCH with nothing stored (previously each field was its own transaction). A config patch the codec rejects fails
   *  the transaction with `IllegalArgumentException`, which the service maps to `400`. `None` when the panel is gone.
   *
   *  Config columns are written alone (identity/metadata columns of the codec's result are ignored), exactly as the
   *  three former per-field updates did; the config patch is applied to the row as the title/appearance updates left it. */
  def applyPatch(
      panelId: PanelId,
      dashboardId: DashboardId,
      actor: AuthenticatedUser,
      title: Option[String],
      appearance: Option[PanelAppearance],
      configPatch: Option[JsValue],
      now: Instant
  ): Future[Option[Panel]] = {
    val byId = table.filter(_.id === panelId.value)
    val titleWrite = title.fold[DBIO[Any]](DBIO.successful(()))(t => byId.map(r => (r.title, r.lastUpdated)).update((t, now)))
    val appearanceWrite =
      appearance.fold[DBIO[Any]](DBIO.successful(()))(a => byId.map(r => (r.appearance, r.lastUpdated)).update((a, now)))
    def configWrite(row: Option[PanelRow]): DBIO[Any] = (configPatch, row) match {
      case (Some(patch), Some(existing)) =>
        PanelConfigCodec.applyConfigPatch(rowToDomain(existing), patch) match {
          case Left(err)      => DBIO.failed(new IllegalArgumentException(err))
          case Right(updated) =>
            byId.map(r => (configColumnsOf(r), r.lastUpdated)).update((configColumnValuesOf(domainToRow(updated)), now))
        }
      case _ => DBIO.successful(())
    }
    val action = for {
      _       <- guard.require(DashboardWriteSite.PanelPatch, dashboardId.value, actor)
      _       <- titleWrite
      _       <- appearanceWrite
      current <- byId.result.headOption
      _       <- configWrite(current)
      result  <- byId.result.headOption
    } yield result
    ctx.withSystemContext(action.transactionally).map(_.map(rowToDomain))
  }
}
