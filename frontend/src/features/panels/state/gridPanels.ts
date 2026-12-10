// HEL-2028 D4: the panels that take a dashboard grid item. A stored group's members are placed by their group, so they
// are not grid items; layout repair, the layout save and tidy must never treat them as panels missing from the layout.
// The server twin is `DashboardRepository.gridPanelIdsInternal`.

import type { Panel } from "../types/panel";

/** Every id any group lists as a member, including ids of panels that no longer exist (dangling ids are tolerated). */
export function groupMemberIds(panels: readonly Panel[]): Set<string> {
  const ids = new Set<string>();
  for (const p of panels) {
    if (p.type === "group") for (const m of p.config.members) ids.add(m.panelId);
  }
  return ids;
}

/** `panels` without any member of a stored group; the same list when there is no group. */
export function gridPanels<T extends Panel>(panels: readonly T[]): T[] {
  const members = groupMemberIds(panels);
  return members.size === 0 ? [...panels] : panels.filter((p) => !members.has(p.id));
}
