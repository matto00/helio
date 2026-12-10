package com.helio.services.panels

import com.helio.domain.model.{DashboardLayout, DashboardLayoutItem, PanelId}

/** Pure layout edits for panel groups (HEL-2028 design D3, D4): members are not grid items, so group create, a
 *  membership change and a group delete each rewrite the stored layout. No I/O; the repository runs these under the
 *  dashboard row lock. */
object GroupLayout {

  private val Bps = LayoutPolicy.Breakpoints

  private def mapBps(layout: DashboardLayout)(f: (String, Vector[DashboardLayoutItem]) => Vector[DashboardLayoutItem]): DashboardLayout =
    DashboardLayout(f("lg", layout.lg), f("md", layout.md), f("sm", layout.sm), f("xs", layout.xs))

  /** `layout` without any item of `ids`, in every breakpoint. */
  def remove(layout: DashboardLayout, ids: Set[PanelId]): DashboardLayout =
    mapBps(layout)((_, items) => items.filterNot(i => ids.contains(i.panelId)))

  private def intersects(a: DashboardLayoutItem, b: DashboardLayoutItem): Boolean =
    a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h

  /** The group's item in `bp`: the members' bounding box when every member has an item there AND the box intersects no
   *  non-member item, else `None` (the caller falls back to the default placement for that breakpoint). */
  private def boundingBox(items: Vector[DashboardLayoutItem], members: Set[PanelId], groupId: PanelId): Option[DashboardLayoutItem] = {
    val mine = items.filter(i => members.contains(i.panelId))
    if (mine.isEmpty || mine.map(_.panelId).toSet != members) None
    else {
      val x0  = mine.map(_.x).min
      val y0  = mine.map(_.y).min
      val box = DashboardLayoutItem(groupId, x0, y0, mine.map(i => i.x + i.w).max - x0, mine.map(i => i.y + i.h).max - y0)
      if (items.filterNot(i => members.contains(i.panelId)).exists(intersects(box, _))) None else Some(box)
    }
  }

  /** Group create: members leave the grid; the group takes the bounding box per breakpoint where that is free, else is
   *  appended below every item at `sizes`. */
  def createGroup(layout: DashboardLayout, groupId: PanelId, members: Set[PanelId], sizes: PlacementSizes): DashboardLayout = {
    val boxes    = Bps.map(bp => bp -> boundingBox(LayoutPolicy.stored(layout, bp), members, groupId)).toMap
    val stripped = remove(layout, members)
    val (_, placed) = CreatePlacement.append(stripped, Vector(groupId -> sizes))
    val appendedItem = Map("lg" -> placed.head.lg, "md" -> placed.head.md, "sm" -> placed.head.sm, "xs" -> placed.head.xs)
    mapBps(stripped)((bp, items) => items :+ boxes(bp).getOrElse(appendedItem(bp)))
  }

  /** A membership change of an existing group: `added` leave the grid, `removed` (still-live panels) are appended back. */
  def changeMembers(layout: DashboardLayout, added: Set[PanelId], removed: Vector[PanelId]): DashboardLayout =
    appendBack(remove(layout, added), removed)

  /** Group delete: the group's item goes, its live members are appended back. */
  def deleteGroup(layout: DashboardLayout, groupId: PanelId, liveMembers: Vector[PanelId]): DashboardLayout =
    appendBack(remove(layout, Set(groupId)), liveMembers)

  private def appendBack(layout: DashboardLayout, ids: Vector[PanelId]): DashboardLayout =
    if (ids.isEmpty) layout
    else CreatePlacement.append(layout, ids.map(_ -> PlacementSizes.ContentDefault))._1
}
