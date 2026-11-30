package com.helio.infrastructure.persistence.dashboards

import com.helio.infrastructure.persistence.panels.{PanelRepository, PanelRowLocks, PanelRowMapper}
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
// The `r.layout`/`r.lastUpdated` partial-column update below defines a NEW
// ad-hoc projection (distinct from DashboardTable's whole-row `*` shape), so
// it needs these column-type implicits in scope here too — they're defined
// once on DashboardRepository's companion object and reused across every
// file in this package that needs them (mirrors the former DashboardRepository.update's
// own `(r.name, r.lastUpdated, r.appearance, r.layout)` partial update).
import DashboardRepository.{dashboardLayoutColumnType, instantColumnType}

import java.time.Instant
import scala.concurrent.Future

/** Atomic dashboard-contents replace (HEL-363), extracted alongside
 *  [[DashboardSnapshotOps]] (mixin, mirrors its self-type pattern) so
 *  [[DashboardRepository]] stays under the 250-line budget. Mixed in via
 *  self-type so all protected members of [[DashboardRepository]] remain
 *  accessible.
 *
 *  design.md D1: the target dashboard already EXISTS (unlike
 *  `importSnapshot`/`duplicate`, which mint a brand-new dashboard row), so
 *  "rollback on failure" must be a REAL Postgres transaction rather than the
 *  service-composed delete-the-whole-thing-on-failure pattern
 *  `DashboardProposalService` uses — destroying an existing user's dashboard
 *  on a mid-rebuild failure is unacceptable. `DashboardContentsService`
 *  (services layer) validates every panel BEFORE calling this method, with
 *  zero DB writes, so a bad payload never reaches here at all. */
trait DashboardContentsOps { self: DashboardRepository =>

  /** Replace ALL panels belonging to `dashboardId` with `newPanels` — one
   *  `.transactionally` DBIO via `ctx.withSystemContext` (the caller has already
   *  ACL-checked, same privilege pattern as `importSnapshot`/`duplicate`):
   *
   *  1. lock every panel row of the dashboard in id order ([[PanelRowLocks]]; HEL-1498 -- the first write, so a
   *     dashboard delete or any other panel writer cannot deadlock it over two or more shared panels);
   *  2. lock the dashboard row `FOR UPDATE` and read it (`None` if it does not exist -- defensive; the service
   *     layer's prior ACL/existence check makes this the rare/race case);
   *  3. delete the old panels, insert the new ones, store `layout` and `last_updated`;
   *  4. re-read the row and return it, so the response carries the stored `layoutVersion` (V127 bumps it).
   *
   *  HEL-1526: `layout` is REQUIRED and is the only layout ever written -- the one computed for exactly the panel
   *  set supplied. The method never reads a layout and writes it back, so a layout write that committed between
   *  an earlier read and this write cannot be reverted (the dashboard row is locked before anything is written).
   *
   *  design.md D4 (named, not engineered around): two overlapping calls for the SAME dashboard serialize on the
   *  locks above; the later commit's panel set wins and silently supersedes the earlier one (both still return
   *  200 from their own caller's perspective) — accepted last-writer-wins behavior for v1. */
  def replaceContents(
      dashboardId: DashboardId,
      newPanels: Vector[Panel],
      layout: DashboardLayout,
      actor: AuthenticatedUser
  ): Future[Option[(Dashboard, Vector[Panel])]] = {
    val panelTable = TableQuery[PanelRepository.PanelTable]
    val newPanelRows: Seq[PanelRepository.PanelRow] = newPanels.map(PanelRowMapper.domainToRow)
    val now = Instant.now()

    val action = (for {
      _      <- PanelRowLocks.lockForDeletion(dashboards = Seq(dashboardId.value))
      locked <- table.filter(_.id === dashboardId.value).forUpdate.result.headOption
      result <- locked match {
        case None => DBIO.successful(None)
        case Some(_) =>
          // HEL-1889: after both locks, before the first row change.
          val recheck      = guard.require(DashboardWriteSite.ContentsReplace, dashboardId.value, actor)
          val deleteAction = panelTable.filter(_.dashboardId === dashboardId.value).delete
          val insertAction = DBIO.sequence(newPanelRows.map(pr => panelTable += pr))
          val layoutAction =
            table.filter(_.id === dashboardId.value).map(r => (r.layout, r.lastUpdated)).update((layout, now))
          (recheck andThen deleteAction andThen insertAction andThen layoutAction andThen table.filter(_.id === dashboardId.value).result.head)
            .map(row => Some((rowToDomain(row), newPanels)))
      }
    } yield result).transactionally

    ctx.withSystemContext(action)
  }
}
