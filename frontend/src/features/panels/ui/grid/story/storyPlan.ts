// POC: how a story composite lays out its members, decided from their content. Pure; see `StoryPanelCard`.

import type { Panel } from "../../../types/panel";

export type StoryRole = "media" | "metric" | "chart" | "table" | "text" | "other";

/** A member's role from its panel type and (for an Output panel) its Output kind; an unknown kind is "other". */
export function storyRole(panel: Panel, outputKind?: string): StoryRole {
  switch (panel.type) {
    case "image":
      return "media";
    case "markdown":
    case "text":
      return "text";
    case "output":
      switch (outputKind) {
        case "metric":
          return "metric";
        case "chart":
        case "timeline":
          return "chart";
        case "markdown":
        case "insight":
          return "text";
        case "table":
        case "collection":
          return "table";
        default:
          return "other";
      }
    default:
      return "other";
  }
}

/** Composite order: image, then chart/metric, then markdown/text, then table, then anything else. */
export const STORY_ROLE_RANK: Record<StoryRole, number> = {
  media: 0,
  metric: 1,
  chart: 1,
  text: 2,
  table: 3,
  other: 4,
};

export const STORY_ARRANGEMENTS = ["stack", "media-left", "media-right", "overlay"] as const;
export type StoryArrangement = (typeof STORY_ARRANGEMENTS)[number];

/** Arrangements that mean something for this content: the media presets need an image member. */
export function applicableStoryArrangements(hasMedia: boolean): StoryArrangement[] {
  return hasMedia ? [...STORY_ARRANGEMENTS] : ["stack"];
}

/** The stored choice when it still applies, else `stack`. */
export function effectiveStoryArrangement(
  stored: StoryArrangement,
  applicable: readonly StoryArrangement[],
): StoryArrangement {
  return applicable.includes(stored) ? stored : "stack";
}

export type StorySection =
  /** One or more single-value metrics as a headline strip (equal columns). */
  | { kind: "metrics"; ids: string[] }
  /** A chart and a table side by side when wide (chart first), stacked otherwise. */
  | { kind: "pair"; chart: string; table: string }
  | { kind: "member"; id: string; role: StoryRole };

export interface StoryPlan {
  /** Image members, in reading order. */
  media: string[];
  /** Everything else, top to bottom: the metric strip first, then members by role rank, then reading order. */
  sections: StorySection[];
  arrangements: StoryArrangement[];
}

/** Optional per-group plan input. */
export interface StoryPlanOptions {
  /**
   * SEAM for HEL-2028 (explicit panel groups), unused by the POC: a group config's member order. When given, it
   * replaces the fixed role order for everything below the media slot (members it does not list follow, in reading
   * order); the metric strip sits where its first metric falls and a chart+table pair where its chart falls.
   */
  order?: readonly string[];
}

/**
 * Plans a composite from its members (given in layout reading order) and their roles. Fixed role order unless
 * `options.order` says otherwise: images go to the media slot, then the metric strip (all metrics), then the first
 * chart paired with the first table, then text, then tables, then anything else (ties keep reading order).
 */
export function planStory(
  members: ReadonlyArray<{ id: string; role: StoryRole }>,
  options: StoryPlanOptions = {},
): StoryPlan {
  const media = members.filter((m) => m.role === "media").map((m) => m.id);
  const metrics = members.filter((m) => m.role === "metric").map((m) => m.id);
  const chart = members.find((m) => m.role === "chart");
  const table = members.find((m) => m.role === "table");
  const paired = chart && table ? new Set([chart.id, table.id]) : new Set<string>();
  const { order } = options;
  const rankOf = (id: string, role: StoryRole, index: number) => {
    if (!order) return STORY_ROLE_RANK[role];
    const at = order.indexOf(id);
    return at >= 0 ? at : order.length + index;
  };

  const ranked: Array<{ rank: number; index: number; section: StorySection }> = [];
  members.forEach((m, index) => {
    if (m.role === "media") return;
    if (m.role === "metric") {
      // The strip takes the slot of its first metric (under the fixed order: ahead of everything, rank -1).
      if (m.id !== metrics[0]) return;
      const rank = order ? Math.min(...metrics.map((id) => rankOf(id, "metric", index))) : -1;
      ranked.push({ rank, index, section: { kind: "metrics", ids: metrics } });
      return;
    }
    if (paired.has(m.id)) {
      if (m.id !== chart?.id) return;
      ranked.push({
        rank: rankOf(chart.id, "chart", index),
        index,
        section: { kind: "pair", chart: chart.id, table: (table as { id: string }).id },
      });
      return;
    }
    ranked.push({
      rank: rankOf(m.id, m.role, index),
      index,
      section: { kind: "member", id: m.id, role: m.role },
    });
  });
  ranked.sort((a, b) => a.rank - b.rank || a.index - b.index);

  return {
    media,
    sections: ranked.map((r) => r.section),
    arrangements: applicableStoryArrangements(media.length > 0),
  };
}
