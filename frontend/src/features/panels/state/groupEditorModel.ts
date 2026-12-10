// HEL-2028: the pure edits behind the group editor and the "Add group" picker. The server is the authority (it checks
// 2..8 members, no nesting, no panel in two groups); these keep the UI from offering what it would refuse.

import type { Panel } from "../types/panel";
import type { GroupMember } from "../types/panelConfigs";
import { groupMemberIds } from "./gridPanels";

export const GROUP_MIN_MEMBERS = 2;
export const GROUP_MAX_MEMBERS = 8;

/** Panels that may join `groupId` (or a new group when it is undefined): not a group, and not a member of another one. */
export function eligibleForGroup(panels: readonly Panel[], groupId?: string): Panel[] {
  const taken = groupMemberIds(panels.filter((p) => p.id !== groupId));
  return panels.filter((p) => p.type !== "group" && !taken.has(p.id));
}

export function moveMember(
  members: readonly GroupMember[],
  index: number,
  by: -1 | 1,
): GroupMember[] {
  const to = index + by;
  if (to < 0 || to >= members.length) return [...members];
  const next = [...members];
  [next[index], next[to]] = [next[to], next[index]];
  return next;
}

/** A role of `undefined` clears the stored role (the member follows its kind's default again). */
export function setMemberRole(
  members: readonly GroupMember[],
  panelId: string,
  role: GroupMember["role"],
): GroupMember[] {
  return members.map((m) => {
    if (m.panelId !== panelId) return m;
    return role === undefined ? { panelId } : { panelId, role };
  });
}

export function sameMembers(a: readonly GroupMember[], b: readonly GroupMember[]): boolean {
  return (
    a.length === b.length &&
    a.every((m, i) => m.panelId === b[i].panelId && (m.role ?? null) === (b[i].role ?? null))
  );
}

const KIND_LABELS: Record<string, string> = {
  output: "Output",
  markdown: "Markdown",
  text: "Text",
  image: "Image",
  divider: "Divider",
  form: "Form",
};

/** A short kind name shown beside a panel title, so two panels with the same title can be told apart. */
export function panelKindLabel(panel: Panel): string {
  return KIND_LABELS[panel.type] ?? panel.type;
}
