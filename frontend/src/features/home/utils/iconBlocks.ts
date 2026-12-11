import type { DashboardLayoutItem } from "../../dashboards/types/dashboard";
import { automaticCandidates } from "../../panels/ui/grid/story/storedGroups";
import { computeStoryGroups } from "../../panels/ui/grid/story/storyGroups";
import type { Panel } from "../../panels/types/panel";
import type { OutputKind } from "../../pipelines/types/output";
import { knownOutputKind } from "./outputKindGlyphs";

// The blocks of the `icons` card preview: the dashboard's layout with story
// groups merged as the dashboard merges them (`computeStoryGroups`, imported, never edited), cut to about one screen,
// with an icon only on the blocks big enough to carry one.

/** Grid rows shown: about the first screenful (a row is 52px plus a 12px gutter, so 14 rows is about 900px). */
export const PREVIEW_MAX_ROWS = 14;
/** A block carries an icon only at this share of the preview's width, and at this many rows tall. */
export const ICON_MIN_WIDTH_SHARE = 0.25;
export const ICON_MIN_ROWS = 2;
/** More icons than this on one preview, and only the largest `ICON_KEEP` keep theirs. */
export const ICON_CAP = 6;
export const ICON_KEEP = 4;

export interface IconBlock {
  key: string;
  x: number;
  y: number;
  w: number;
  h: number;
  /** The panel type whose icon the block would carry (a story takes its lead member's). */
  type: string;
  /** HEL-2048: the kind of the Output an `output` block shows (a story takes its lead member's), from the panel list;
   *  absent for other panel types and when the server did not say (removed, unresolved, or a kind this build lacks). */
  outputKind?: OutputKind;
  showIcon: boolean;
}

export interface IconBlocks {
  blocks: IconBlock[];
  columns: number;
  /** Rows the preview spans (at most `PREVIEW_MAX_ROWS`). */
  rows: number;
  /** True when the dashboard continues below the preview: the caller fades the bottom edge. */
  cut: boolean;
}

const MIN_COLUMNS = 12;

function kindOf(panel: Panel | undefined): OutputKind | undefined {
  return panel?.type === "output" ? knownOutputKind(panel.outputKind) : undefined;
}

/** `storyEnabled` mirrors the dashboard's own story switch. The story box is the group's bounding box: the dashboard
 *  sizes a story from measured content, which a preview does not have. */
export function buildIconBlocks(
  items: readonly DashboardLayoutItem[],
  panels: readonly Panel[],
  storyEnabled: boolean,
): IconBlocks {
  const byId = new Map(panels.map((panel) => [panel.id, panel]));
  const groups = storyEnabled ? computeStoryGroups(automaticCandidates(panels), items) : [];
  const merged = new Set(groups.flatMap((group) => group.memberIds));
  const raw: Omit<IconBlock, "showIcon">[] = [];
  for (const group of groups) {
    const lead = byId.get(group.memberIds[0]);
    raw.push({
      key: group.key,
      ...group.box,
      type: lead?.type ?? "markdown",
      outputKind: kindOf(lead),
    });
  }
  for (const item of items) {
    if (merged.has(item.panelId)) continue;
    raw.push({
      key: item.panelId,
      x: item.x,
      y: item.y,
      w: item.w,
      h: item.h,
      type: byId.get(item.panelId)?.type ?? "markdown",
      outputKind: kindOf(byId.get(item.panelId)),
    });
  }
  const columns = Math.max(MIN_COLUMNS, ...raw.map((b) => b.x + b.w));
  const total = Math.max(1, ...raw.map((b) => b.y + b.h));
  const rows = Math.min(total, PREVIEW_MAX_ROWS);
  const visible = raw
    .filter((b) => b.y < rows)
    .map((b) => ({ ...b, h: Math.min(b.h, rows - b.y) }));
  const eligible = visible
    .filter((b) => b.w / columns >= ICON_MIN_WIDTH_SHARE && b.h >= ICON_MIN_ROWS)
    .sort((a, b) => b.w * b.h - a.w * a.h);
  const shown = new Set(
    (eligible.length > ICON_CAP ? eligible.slice(0, ICON_KEEP) : eligible).map((b) => b.key),
  );
  return {
    blocks: visible.map((b) => ({ ...b, showIcon: shown.has(b.key) })),
    columns,
    rows,
    cut: total > PREVIEW_MAX_ROWS,
  };
}
