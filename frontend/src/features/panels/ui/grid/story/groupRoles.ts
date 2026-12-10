// HEL-2028: a group member's role. A stored role wins; otherwise it comes from the member's kind (the ticket's table).

import type { GroupRole, PanelKind } from "../../../types/panelConfigs";

export interface RoleMember {
  id: string;
  type: PanelKind;
  /** The bound Output's kind for an `output` panel; unknown until its Output has loaded. */
  outputKind?: string;
}

/** The default role of every member: image -> hero (else the first chart is the hero and later charts are
 *  supporting); single-value metric -> headline; markdown, text and insight -> body; table and collection -> detail;
 *  anything else (form, divider, an Output not loaded yet) -> supporting. */
export function defaultGroupRoles(members: readonly RoleMember[]): Record<string, GroupRole> {
  const isChart = (m: RoleMember) =>
    m.type === "output" && (m.outputKind === "chart" || m.outputKind === "timeline");
  const hasImage = members.some((m) => m.type === "image");
  const firstChart = members.find(isChart)?.id;
  const out: Record<string, GroupRole> = {};
  for (const m of members) {
    if (m.type === "image") out[m.id] = "hero";
    else if (m.type === "markdown" || m.type === "text") out[m.id] = "body";
    else if (isChart(m)) out[m.id] = !hasImage && m.id === firstChart ? "hero" : "supporting";
    else if (m.type === "output" && m.outputKind === "metric") out[m.id] = "headline";
    else if (m.type === "output" && (m.outputKind === "markdown" || m.outputKind === "insight"))
      out[m.id] = "body";
    else if (m.type === "output" && (m.outputKind === "table" || m.outputKind === "collection"))
      out[m.id] = "detail";
    else out[m.id] = "supporting";
  }
  return out;
}

/** A stored role when there is one, else the default. */
export function resolveGroupRole(stored: GroupRole | undefined, fallback: GroupRole): GroupRole {
  return stored ?? fallback;
}
