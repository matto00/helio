// HEL-2028: stored `group` panels as story groups. A stored group is its own grid item (its members are not), so its
// box is the group's own layout item and its member order is the config's. Pure.

import type { DashboardLayoutItem } from "../../../../dashboards/types/dashboard";
import type { Panel } from "../../../types/panel";
import type { GroupArrangement, GroupRole } from "../../../types/panelConfigs";
import { groupMemberIds } from "../../../state/gridPanels";
import { panelDisplayTitle } from "../../../panelDisplayTitle";
import type { StoryGroup } from "./storyGroups";
import { defaultGroupRoles, resolveGroupRole } from "./groupRoles";
import {
  autoStoryArrangement,
  storyRole,
  type StoryArrangement,
  type StoryRole,
} from "./storyPlan";

/** What a stored group adds to a `StoryGroup`: the group panel itself, its arrangement and the stored member roles. */
export interface StoredGroupInfo {
  panel: Extract<Panel, { type: "group" }>;
  arrangement: GroupArrangement;
  roles: ReadonlyMap<string, GroupRole | undefined>;
  /** The group's width in 12-column (lg) units, whatever breakpoint it is drawn at: what `auto` decides on. */
  lgColumns: number;
}

/** The stored groups drawn at one breakpoint: a group with at least one live member and a layout item. A member id with
 *  no panel (deleted) is skipped, never an error. */
export function storedStoryGroups(
  panels: readonly Panel[],
  items: readonly DashboardLayoutItem[],
  breakpointColumns: number,
): StoryGroup[] {
  const byId = new Map(panels.map((p) => [p.id, p]));
  const itemById = new Map(items.map((item) => [item.panelId, item]));
  const out: StoryGroup[] = [];
  for (const panel of panels) {
    if (panel.type !== "group") continue;
    const item = itemById.get(panel.id);
    const live = panel.config.members.filter((m) => byId.has(m.panelId));
    if (!item || live.length === 0) continue;
    const ids = live.map((m) => m.panelId);
    out.push({
      key: panel.id,
      normalizedTitle: `group:${panel.id}`,
      title: panelDisplayTitle(panel.title), // HEL-2134: every card label built from group.title inherits the fallback
      memberIds: ids,
      readingOrderIds: ids,
      box: { x: item.x, y: item.y, w: item.w, h: item.h },
      stored: {
        panel,
        arrangement: panel.config.arrangement,
        roles: new Map(live.map((m) => [m.panelId, m.role])),
        lgColumns: (item.w / breakpointColumns) * 12,
      },
    });
  }
  return out;
}

/** The panels automatic (same-title) grouping may look at: no stored group and no member of one. */
export function automaticCandidates(panels: readonly Panel[]): Panel[] {
  const members = groupMemberIds(panels);
  return panels.filter((p) => p.type !== "group" && !members.has(p.id));
}

/** The story role a stored role stands for. A hero is the image when the member is one, else the chart-like block. */
export function storyRoleOfGroupRole(role: GroupRole, kindRole: StoryRole): StoryRole {
  switch (role) {
    case "hero":
      return kindRole === "media" ? "media" : "chart";
    case "headline":
      return "metric";
    case "body":
      return "text";
    case "detail":
      return "table";
    case "supporting":
      // Sized by its own kind (a text member is a text block, a chart a chart slot), never a fixed "other" slot; the
      // plan puts it in the supporting row (`storedGroupSupporting`).
      return kindRole;
  }
}

/** The arrangement a stored group is drawn in: `auto` is decided by the image and the group's width, any other value is
 *  kept as chosen (the caller then falls back to a stack when the content cannot take it). */
export function resolveStoredArrangement(
  arrangement: GroupArrangement,
  hasMedia: boolean,
  lgColumns: number,
): StoryArrangement {
  return arrangement === "auto" ? autoStoryArrangement(hasMedia, lgColumns) : arrangement;
}

/** Each member's group role: the stored role when there is one, else the ticket's default for its kind. */
function resolvedGroupRoles(
  members: readonly Panel[],
  storedRoles: ReadonlyMap<string, GroupRole | undefined>,
  outputKindOf: (panelId: string) => string | undefined,
): Map<string, GroupRole> {
  const defaults = defaultGroupRoles(
    members.map((m) => ({ id: m.id, type: m.type, outputKind: outputKindOf(m.id) })),
  );
  return new Map(
    members.map((m) => [m.id, resolveGroupRole(storedRoles.get(m.id), defaults[m.id])] as const),
  );
}

/** Each member's story role in a stored group: its group role (`resolvedGroupRoles`) mapped to the story vocabulary
 *  the layout draws. */
export function storedGroupStoryRoles(
  members: readonly Panel[],
  storedRoles: ReadonlyMap<string, GroupRole | undefined>,
  outputKindOf: (panelId: string) => string | undefined,
): Map<string, StoryRole> {
  const roles = resolvedGroupRoles(members, storedRoles, outputKindOf);
  return new Map(
    members.map((m) => {
      const role = roles.get(m.id) as GroupRole;
      return [m.id, storyRoleOfGroupRole(role, storyRole(m, outputKindOf(m.id)))] as const;
    }),
  );
}

/** The members whose group role is `supporting`: the plan draws them as one row. */
export function storedGroupSupporting(
  members: readonly Panel[],
  storedRoles: ReadonlyMap<string, GroupRole | undefined>,
  outputKindOf: (panelId: string) => string | undefined,
): Set<string> {
  const roles = resolvedGroupRoles(members, storedRoles, outputKindOf);
  return new Set(members.filter((m) => roles.get(m.id) === "supporting").map((m) => m.id));
}
