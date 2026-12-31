package com.helio.services.dashboards

import com.helio.domain.engine.DistinctNames
import com.helio.domain.model.{DashboardLayout, DashboardLayoutItem, PanelId}
import com.helio.services.panels.{LayoutBreakpointScaling, LayoutPolicy, LayoutValidator}

/** Pure decision logic for the owner-only stored-layout repair (HEL-1233, widened by HEL-1260).
 *
 *  A breakpoint is repairable when the stored one is stored-bad (as stored, including entries for
 *  deleted panels) or incomplete (valid, but missing an item for a live panel; an empty breakpoint on
 *  a dashboard with live panels is incomplete). A supplied breakpoint is acted on only when its stored
 *  counterpart is repairable; a complete valid stored breakpoint is never overwritten. Each accepted
 *  replacement must be valid, hold each panel at most once, reference only panels of the dashboard
 *  and keep every live panel the stored breakpoint held, so a stale or truncated client panel list
 *  can never make the server drop a panel.
 *
 *  Precedence: stored-bad wins. Fixing an overlap must move items, so a breakpoint that is both
 *  stored-bad and missing a panel gets only the stored-bad checks. An incomplete-only breakpoint is
 *  additionally append-only: every live panel's stored item (its FIRST stored entry, matching the
 *  client's `liveEntries`) must come back unchanged; entries for deleted panels may be dropped.
 *  Owner ruling `extend-owner-repair` (HEL-1260) reversed the earlier "missing panels are never
 *  written by the repair". */
object DashboardLayoutRepair {

  def isStoredBad(items: Vector[DashboardLayoutItem], bp: String): Boolean =
    !LayoutValidator.isValid(items.map(LayoutValidator.toRect), LayoutBreakpointScaling.breakpointCols(bp))

  /** Valid as stored but lacking an item for at least one live panel. */
  def isIncomplete(items: Vector[DashboardLayoutItem], bp: String, panelIds: Set[PanelId]): Boolean =
    !isStoredBad(items, bp) && {
      // Live panels only: a stored layout may hold ids that no write ever checked.
      val held = items.iterator.map(_.panelId).filter(panelIds.contains).toSet
      panelIds.exists(id => !held.contains(id))
    }

  /** The breakpoints to write, or `Left(400 message)` naming the first offending breakpoint. */
  def plan(
      stored: DashboardLayout,
      patch: LayoutPolicy.Patch,
      panelIds: Set[PanelId]
  ): Either[String, LayoutPolicy.Patch] = {
    val candidates = LayoutPolicy.Breakpoints.flatMap { bp =>
      val items = LayoutPolicy.stored(stored, bp)
      patch.get(bp).filter(_ => isStoredBad(items, bp) || isIncomplete(items, bp, panelIds)).map(bp -> _)
    }
    val checked = candidates.foldLeft[Either[String, Vector[(String, Vector[DashboardLayoutItem])]]](Right(Vector.empty)) {
      case (Left(e), _)            => Left(e)
      case (Right(acc), (bp, items)) => check(bp, LayoutPolicy.stored(stored, bp), items, panelIds).map(_ => acc :+ (bp -> items))
    }
    checked.map { ok =>
      val m = ok.toMap
      LayoutPolicy.Patch(m.get("lg"), m.get("md"), m.get("sm"), m.get("xs"))
    }
  }

  private def check(
      bp: String,
      stored: Vector[DashboardLayoutItem],
      items: Vector[DashboardLayoutItem],
      panelIds: Set[PanelId]
  ): Either[String, Unit] = {
    val cols = LayoutBreakpointScaling.breakpointCols(bp)
    val vs   = LayoutValidator.violations(items.map(LayoutValidator.toRect), cols)
    val ids  = items.map(_.panelId)
    lazy val unknown = DistinctNames.of(ids.filterNot(panelIds.contains).map(_.value))
    lazy val dropped = {
      val supplied = ids.toSet
      stored.map(_.panelId).filter(panelIds.contains).filterNot(supplied.contains).distinct.map(_.value)
    }
    // Read only once `items` holds each panel at most once and live ones only, so one item per id is the whole list.
    lazy val moved =
      if (isStoredBad(stored, bp)) Vector.empty
      else {
        val byPanel = items.iterator.map(i => i.panelId -> i).toMap
        storedLiveItems(stored, panelIds).filterNot(s => byPanel.get(s.panelId).contains(s)).map(_.panelId.value)
      }
    def rejected(detail: String) = Left(s"Layout repair rejected: breakpoint '$bp'$detail")
    def listed(panels: Vector[String]) = LayoutPolicy.firstReported(panels.map(LayoutValidator.shortened), ", ")
    if (vs.nonEmpty)
      rejected(": " + LayoutPolicy.firstReported(vs.map(LayoutValidator.describe), "; ", capped = vs.size >= LayoutValidator.MaxProblems))
    else if (DistinctNames.of(ids.map(_.value)).size != ids.size) rejected(" lists a panel more than once")
    else if (unknown.nonEmpty) rejected(s" references unknown panels ${listed(unknown)}")
    else if (dropped.nonEmpty) rejected(s" would drop panels ${listed(dropped)}")
    else if (moved.nonEmpty) rejected(s" would move stored panels ${listed(moved)}")
    else Right(())
  }

  /** The first stored entry of each live panel, in stored order. */
  private def storedLiveItems(stored: Vector[DashboardLayoutItem], panelIds: Set[PanelId]): Vector[DashboardLayoutItem] =
    stored.filter(i => panelIds.contains(i.panelId)).groupBy(_.panelId).values.map(_.head).toVector
}
