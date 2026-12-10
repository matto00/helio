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
  ): Future[Option[Panel]] =
    applyPatchWithLayout(panelId, dashboardId, actor, title, appearance, configPatch, now).map(_.map(_._1))

  /** [[applyPatch]] plus, when the patch changed a group's members (HEL-2028), the layout that write stored. The group
   *  membership change runs FIRST, under the group lock sequence, so the title and config writes never take the group row
   *  lock ahead of the member rows. A membership the checks refuse fails with [[GroupMembershipRejected]]. */
  def applyPatchWithLayout(
      panelId: PanelId,
      dashboardId: DashboardId,
      actor: AuthenticatedUser,
      title: Option[String],
      appearance: Option[PanelAppearance],
      configPatch: Option[JsValue],
      now: Instant
  ): Future[Option[(Panel, Option[GroupLayoutResult])]] = {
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
    // The members a patch submits, when the stored panel is a group and the patch carries `members` at all.
    def membershipChange(row: Option[PanelRow]): Option[(Vector[String], Vector[String])] = (configPatch, row) match {
      case (Some(patch), Some(existing)) =>
        PanelConfigCodec.applyConfigPatch(rowToDomain(existing), patch).toOption.flatMap {
          case g: GroupPanel if GroupPanelConfig.Patch.decode(patch).members.isDefined =>
            val before = PanelGroupDbio.memberIdsOf(existing.groupConfig)
            // Always validated, even when the id set is unchanged: a deleted member id resubmitted as is gets the not-found 400.
            Some((before, g.memberIds))
          case _ => None
        }
      case _ => None
    }
    val action = for {
      _       <- guard.require(DashboardWriteSite.PanelPatch, dashboardId.value, actor)
      pre     <- byId.result.headOption
      stored  <- membershipChange(pre) match {
        case Some((before, after)) => PanelGroupDbio.changeMembers(dashboardId, panelId.value, before, after).map(Option(_))
        case None                  => DBIO.successful(Option.empty[GroupLayoutResult])
      }
      _       <- titleWrite
      _       <- appearanceWrite
      current <- byId.result.headOption
      _       <- configWrite(current)
      result  <- byId.result.headOption
    } yield result.map(r => (r, stored))
    ctx.withSystemContext(action.transactionally).map(_.map { case (r, stored) => (rowToDomain(r), stored) })
  }
}
