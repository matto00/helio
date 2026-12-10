// POC: "Tidy layout" with stories. Tidy compacts a breakpoint upward item by item; compacting a story's members one by
// one could pull them apart (side-by-side members whose columns free up by different amounts) or let a foreign panel
// into their box, and the story would stop forming. So each story is compacted as ONE block at its bounding box, and its
// members move by exactly the block's vertical shift. Only `y` changes, as for every other item.

import type { DashboardLayoutItem } from "../../../../dashboards/types/dashboard";
import type { Panel } from "../../../types/panel";
import { computeStoryGroups } from "./storyGroups";
import { automaticCandidates } from "./storedGroups";

export function compactWithStories(
  entries: readonly DashboardLayoutItem[],
  panels: readonly Panel[],
  compact: (items: readonly DashboardLayoutItem[]) => DashboardLayoutItem[],
): DashboardLayoutItem[] {
  const groups = computeStoryGroups(automaticCandidates(panels), entries);
  if (groups.length === 0) return compact(entries);
  const memberIds = new Set(groups.flatMap((g) => g.memberIds));
  const blocks = groups.map((g) => ({ panelId: g.key, ...g.box }));
  const compacted = compact([...entries.filter((e) => !memberIds.has(e.panelId)), ...blocks]);
  const byId = new Map(compacted.map((item) => [item.panelId, item]));
  const shiftOf = new Map<string, number>();
  for (const g of groups) {
    const moved = byId.get(g.key);
    for (const id of g.memberIds) shiftOf.set(id, moved ? moved.y - g.box.y : 0);
  }
  return entries.map((e) =>
    memberIds.has(e.panelId)
      ? { ...e, y: e.y + (shiftOf.get(e.panelId) ?? 0) }
      : (byId.get(e.panelId) ?? e),
  );
}
