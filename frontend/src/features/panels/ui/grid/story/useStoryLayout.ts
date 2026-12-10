// Hook-in for `DesktopPanelGrid` (and the public grid). Two kinds of group are drawn as ONE composite grid item:
//  - a STORED `group` panel (HEL-2028): its members are not grid items; the group has its own layout item;
//  - an AUTOMATIC group: adjacent panels sharing a title (POC, `computeStoryGroups`), on unless opted out.
// View mode: each composite is one static item. It never scrolls: it reports the exact (fractional) grid height its
// content needs (`reportHeight`, `gridUnitsForHeight`), the derived layout sizes it to exactly that (a stored group's
// stored `h` is a minimum, D5), and `reflowColumns` pulls up or pushes down the panels under it in its columns.
// Edit mode: an automatic story is one movable block at its members' stored box (`compositeEditItems`, mapped back by
// `expandLayout`); a stored group is drawn at max(stored h, ceil(content rows)) with the items below it pushed down
// (`toEditLayout`), and what RGL reports is mapped back to STORED coordinates (`editToStored`) before it reaches the
// save path, so the stored layout only ever holds real items and a content-fit height is never persisted.
// All of it is render-only: `DesktopPanelGrid` hands RGL a no-op `onLayoutChange` in view mode, so RGL's echo of this
// derived layout never reaches `useGridLayoutInteraction.handleLayoutChange`.

import { useCallback, useMemo, useState } from "react";
import type { ResponsiveGridLayoutProps } from "react-grid-layout";
import { getBreakpointFromWidth } from "react-grid-layout/core";

import type { DashboardLayout } from "../../../../dashboards/types/dashboard";
import { getOutputMetaCached } from "../../../state/outputMetaCache";
import { getOutputId } from "../../../state/panelNarrowing";
import type { Panel } from "../../../types/panel";
import { dashboardGridCols } from "../../../../dashboards/state/dashboardLayout";
import { rglBreakpoints } from "../panelGridConfig";
import { computeStoryGroups, reflowColumns, type StoryGroup } from "./storyGroups";
import { compositeEditItems, expandCompositeItems, type GridItem } from "./storyEditLayout";
import { editToStored, toEditLayout } from "./groupEditMap";
import { isStoryPanelsEnabled } from "./storyPrefs";
import { automaticCandidates, storedStoryGroups } from "./storedGroups";

type RglLayouts = NonNullable<ResponsiveGridLayoutProps["layouts"]>;
type RglLayout = NonNullable<RglLayouts[string]>;

export interface StoryLayout {
  /** True when at least one composite replaces its members this render. */
  active: boolean;
  /** Each composite with its member panels in composite order. */
  stories: Array<{ group: StoryGroup; members: Panel[] }>;
  /** Panel ids drawn inside a composite or AS one (a stored group's own id): never their own grid item. */
  memberIds: ReadonlySet<string>;
  layouts: RglLayouts;
  /** A composite reports the exact grid height (fractional units) its content needs. */
  reportHeight: (key: string, units: number) => void;
  /** True when the composites are the edit-mode blocks (movable, whole rows) rather than the view's exact-height items. */
  editing: boolean;
  /** Edit mode: RGL's reported layout mapped back to stored coordinates and real panels (identity when no group is
   *  active). Only this result may reach the layout save path. */
  expandLayout: (reported: RglLayout) => RglLayout;
}

const NO_MEMBERS: ReadonlySet<string> = new Set();

function outputKindOf(panel: Panel): string | undefined {
  const outputId = getOutputId(panel);
  return outputId ? getOutputMetaCached(outputId)?.kind : undefined;
}

const sameBox = (a: GridItem, b: GridItem) =>
  a.x === b.x && a.y === b.y && a.w === b.w && a.h === b.h;

export function useStoryLayout(
  panels: Panel[],
  resolvedLayout: DashboardLayout,
  layouts: RglLayouts,
  width: number,
  isEditingLayout: boolean,
  /** Panels that must never join an automatic story though no group panel is in `panels` (the share viewer, which holds
   *  a group's members as ordinary panels). */
  heldFromAuto: ReadonlySet<string> = NO_MEMBERS,
): StoryLayout {
  const autoEnabled = isStoryPanelsEnabled();
  const [neededHeights, setNeededHeights] = useState<ReadonlyMap<string, number>>(new Map());
  // The units change only when the content's whole-pixel height changes (it depends on the card's width, never its
  // height), and an unchanged value never re-renders: that is
  // the guard against a ResizeObserver -> layout -> resize feedback loop.
  const reportHeight = useCallback((key: string, units: number) => {
    setNeededHeights((prev) => {
      if (prev.get(key) === units) return prev;
      const next = new Map(prev);
      next.set(key, units);
      return next;
    });
  }, []);
  const bp = getBreakpointFromWidth(rglBreakpoints, width) as keyof DashboardLayout;

  const groupsPlan = useMemo(() => {
    const stored = storedStoryGroups(panels, resolvedLayout[bp], dashboardGridCols[bp] ?? 12);
    const auto = autoEnabled
      ? computeStoryGroups(
          automaticCandidates(panels).filter((p) => !heldFromAuto.has(p.id)),
          resolvedLayout[bp],
          outputKindOf,
        )
      : [];
    const groups = [...stored, ...auto];
    if (groups.length === 0) return null;
    const byId = new Map(panels.map((p) => [p.id, p]));
    const storedPanelIds = stored.map((g) => g.key);
    return {
      groups,
      auto,
      groupKeys: new Set(groups.map((g) => g.key)) as ReadonlySet<string>,
      autoKeys: new Set(auto.map((g) => g.key)) as ReadonlySet<string>,
      memberIds: new Set([
        ...groups.flatMap((g) => g.memberIds),
        ...storedPanelIds,
      ]) as ReadonlySet<string>,
      stories: groups.map((group) => ({
        group,
        members: group.memberIds.map((id) => byId.get(id)).filter((p): p is Panel => !!p),
      })),
    };
  }, [autoEnabled, panels, resolvedLayout, bp, heldFromAuto]);

  const derivedLayouts = useMemo(() => {
    if (groupsPlan === null) return layouts;
    const { groups, auto, groupKeys, autoKeys, memberIds } = groupsPlan;
    if (isEditingLayout) {
      // Every group (stored or automatic) is drawn content-fit, pushing the items below it down (D5); an automatic
      // story is movable but not resizable, since its box is its members' own.
      const base = compositeEditItems(layouts[bp] ?? [], auto);
      const display = toEditLayout(base, Object.fromEntries(contentRows(neededHeights, groupKeys)));
      return {
        ...layouts,
        [bp]: display.map((item) =>
          autoKeys.has(item.i) ? { ...item, isResizable: false } : item,
        ),
      };
    }
    const bpItems = (layouts[bp] ?? []).filter((item) => !memberIds.has(item.i));
    const composites = groups.map((g) => ({ i: g.key, ...g.box, static: true }));
    return { ...layouts, [bp]: reflowColumns([...bpItems, ...composites], neededHeights) };
  }, [groupsPlan, layouts, bp, neededHeights, isEditingLayout]);

  const expandLayout = useCallback(
    (reported: RglLayout): RglLayout => {
      if (groupsPlan === null) return reported;
      const { auto, groupKeys } = groupsPlan;
      const storedBp = layouts[bp] ?? [];
      let base: GridItem[] = compositeEditItems(storedBp, auto);
      const rows = Object.fromEntries(contentRows(neededHeights, groupKeys));
      const display = toEditLayout(base, rows);
      const displayById = new Map(display.map((item) => [item.i, item]));
      for (const item of reported) {
        const shown = displayById.get(item.i);
        if (!shown || sameBox(item, shown)) continue;
        // One gesture item changed: convert it to stored coordinates, or snap back when that collides there.
        const next = editToStored(base, reported, item.i, rows);
        if (next !== null) base = next;
      }
      const memberItems = new Map<string, GridItem>(storedBp.map((item) => [item.i, item]));
      return expandCompositeItems(base, auto, memberItems) as RglLayout;
    },
    [groupsPlan, layouts, bp, neededHeights],
  );

  if (groupsPlan === null) {
    return {
      active: false,
      stories: [],
      memberIds: NO_MEMBERS,
      layouts,
      reportHeight,
      editing: false,
      expandLayout,
    };
  }
  return {
    active: true,
    stories: groupsPlan.stories,
    memberIds: groupsPlan.memberIds,
    layouts: derivedLayouts,
    reportHeight,
    editing: isEditingLayout,
    expandLayout,
  };
}

/** The measured content rows of the groups (stored and automatic), keyed by group key. */
function contentRows(
  heights: ReadonlyMap<string, number>,
  groupKeys: ReadonlySet<string>,
): Array<[string, number]> {
  return [...heights].filter(([key]) => groupKeys.has(key));
}
