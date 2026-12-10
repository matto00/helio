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
/** HEL-2028: what a stored group's `auto` arrangement draws. With an image and at least 8 lg-equivalent columns (a
 *  group about two thirds of the width or wider) the text sits beside the image; narrower, or with no image, it stacks. */
export function autoStoryArrangement(hasMedia: boolean, lgColumns: number): StoryArrangement {
  return hasMedia && lgColumns >= 8 ? "media-left" : "stack";
}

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
  | { kind: "member"; id: string; role: StoryRole }
  /** HEL-2028: a stored group's supporting members, one even row (config order), each sized by its own kind. */
  | { kind: "supporting"; ids: string[] };

export interface StoryPlan {
  /** Image members, in reading order. */
  media: string[];
  /** Everything else, top to bottom: the metric strip first, then members by role rank, then reading order. */
  sections: StorySection[];
  arrangements: StoryArrangement[];
}

/** Optional per-group plan input (stored groups, HEL-2028). */
export interface StoryPlanOptions {
  /** Members that sit in the supporting row, whatever their kind (an image included), between the body and the detail. */
  supporting?: ReadonlySet<string>;
  /** False for a stored group: its detail stays a full-width block of its own, never side by side with a chart. */
  pairs?: boolean;
}

/** Rank of the supporting row: after text (2), before the detail table (3). */
const SUPPORTING_RANK = 2.5;

/**
 * Plans a composite from its members (given in config / layout reading order) and their roles. Placement is always by
 * role, never by input order, which only breaks ties inside a role: images go to the media slot, then the metric strip
 * (all metrics), then the first chart paired with the first table (unless `pairs` is false), then text, the supporting
 * row, tables, then anything else.
 */
export function planStory(
  members: ReadonlyArray<{ id: string; role: StoryRole }>,
  options: StoryPlanOptions = {},
): StoryPlan {
  const supporting = options.supporting ?? new Set<string>();
  const placed = members.filter((m) => !supporting.has(m.id));
  const media = placed.filter((m) => m.role === "media").map((m) => m.id);
  const metrics = placed.filter((m) => m.role === "metric").map((m) => m.id);
  const chart = placed.find((m) => m.role === "chart");
  const table = placed.find((m) => m.role === "table");
  const paired =
    options.pairs !== false && chart && table ? new Set([chart.id, table.id]) : new Set<string>();

  const ranked: Array<{ rank: number; index: number; section: StorySection }> = [];
  placed.forEach((m, index) => {
    if (m.role === "media") return;
    if (m.role === "metric") {
      // The strip takes the slot of its first metric: ahead of everything (rank -1).
      if (m.id !== metrics[0]) return;
      ranked.push({ rank: -1, index, section: { kind: "metrics", ids: metrics } });
      return;
    }
    if (paired.has(m.id)) {
      if (m.id !== chart?.id) return;
      ranked.push({
        rank: STORY_ROLE_RANK.chart,
        index,
        section: { kind: "pair", chart: chart.id, table: (table as { id: string }).id },
      });
      return;
    }
    ranked.push({
      rank: STORY_ROLE_RANK[m.role],
      index,
      section: { kind: "member", id: m.id, role: m.role },
    });
  });
  const supportingIds = members.filter((m) => supporting.has(m.id)).map((m) => m.id);
  if (supportingIds.length > 0) {
    ranked.push({
      rank: SUPPORTING_RANK,
      index: members.length,
      section: { kind: "supporting", ids: supportingIds },
    });
  }
  ranked.sort((a, b) => a.rank - b.rank || a.index - b.index);

  return {
    media,
    sections: ranked.map((r) => r.section),
    arrangements: applicableStoryArrangements(media.length > 0),
  };
}
