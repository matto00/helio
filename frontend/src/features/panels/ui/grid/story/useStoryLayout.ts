// POC hook-in for `DesktopPanelGrid`. Edit mode (layout editing): each story is ONE movable, resizable RGL item at its
// members' stored whole-row bounding box (`compositeEditItems`), and `expandLayout` maps what RGL reports back onto the
// members' own integer positions before it reaches `useGridLayoutInteraction`, so a drag is one edit of real panels only.
// View mode: in view mode, replaces the active breakpoint's RGL items of each story group
// with ONE static composite item. A composite never scrolls: it reports the exact (fractional) grid height its content
// needs (`reportHeight`, `gridUnitsForHeight`), the derived layout sizes it to exactly that (shorter or taller than the
// members' bounding box; the box height until the first measurement), and `reflowColumns` pulls up or pushes down the
// panels under it in its columns, so the next one starts exactly one grid gap below its content.
// All of it is render-only: `DesktopPanelGrid` hands RGL a no-op `onLayoutChange` while `active`, so RGL's
// mount/breakpoint echo of this derived layout never reaches `useGridLayoutInteraction.handleLayoutChange` (which would
// stage it via `markLayoutChanged` for the auto-save).

import { useCallback, useMemo, useState } from "react";
import type { ResponsiveGridLayoutProps } from "react-grid-layout";
import { getBreakpointFromWidth } from "react-grid-layout/core";

import type { DashboardLayout } from "../../../../dashboards/types/dashboard";
import { getOutputMetaCached } from "../../../state/outputMetaCache";
import { getOutputId } from "../../../state/panelNarrowing";
import type { Panel } from "../../../types/panel";
import { rglBreakpoints } from "../panelGridConfig";
import { computeStoryGroups, reflowColumns, type StoryGroup } from "./storyGroups";
import { compositeEditItems, expandCompositeItems, type GridItem } from "./storyEditLayout";
import { isStoryPanelsEnabled } from "./storyPrefs";

type RglLayouts = NonNullable<ResponsiveGridLayoutProps["layouts"]>;
type RglLayout = NonNullable<RglLayouts[string]>;

export interface StoryLayout {
  /** True when at least one composite replaces its members this render. */
  active: boolean;
  /** Each composite with its member panels in composite order. */
  stories: Array<{ group: StoryGroup; members: Panel[] }>;
  /** Panel ids drawn inside a composite (not as their own grid item). */
  memberIds: ReadonlySet<string>;
  layouts: RglLayouts;
  /** A composite reports the exact grid height (fractional units) its content needs. */
  reportHeight: (key: string, units: number) => void;
  /** True when the composites are the edit-mode blocks (movable, whole rows) rather than the view's exact-height items. */
  editing: boolean;
  /** Edit mode: RGL's reported layout with each composite replaced by its members' new integer items (identity when no
   *  story is active). Only this result may reach the layout save path. */
  expandLayout: (reported: RglLayout) => RglLayout;
}

const NO_MEMBERS: ReadonlySet<string> = new Set();

function outputKindOf(panel: Panel): string | undefined {
  const outputId = getOutputId(panel);
  return outputId ? getOutputMetaCached(outputId)?.kind : undefined;
}

export function useStoryLayout(
  panels: Panel[],
  resolvedLayout: DashboardLayout,
  layouts: RglLayouts,
  width: number,
  isEditingLayout: boolean,
): StoryLayout {
  const enabled = isStoryPanelsEnabled();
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
    if (!enabled) return null;
    const groups = computeStoryGroups(panels, resolvedLayout[bp], outputKindOf);
    if (groups.length === 0) return null;
    const byId = new Map(panels.map((p) => [p.id, p]));
    return {
      groups,
      memberIds: new Set(groups.flatMap((g) => g.memberIds)) as ReadonlySet<string>,
      stories: groups.map((group) => ({
        group,
        members: group.memberIds.map((id) => byId.get(id) as Panel),
      })),
    };
  }, [enabled, panels, resolvedLayout, bp]);

  const derivedLayouts = useMemo(() => {
    if (groupsPlan === null) return layouts;
    const { groups, memberIds } = groupsPlan;
    if (isEditingLayout) {
      // Whole rows only: the members' stored box, never the view's exact (fractional) content height.
      return { ...layouts, [bp]: compositeEditItems(layouts[bp] ?? [], groups) };
    }
    const bpItems = (layouts[bp] ?? []).filter((item) => !memberIds.has(item.i));
    const composites = groups.map((g) => ({ i: g.key, ...g.box, static: true }));
    return { ...layouts, [bp]: reflowColumns([...bpItems, ...composites], neededHeights) };
  }, [groupsPlan, layouts, bp, neededHeights, isEditingLayout]);

  const expandLayout = useCallback(
    (reported: RglLayout): RglLayout => {
      if (groupsPlan === null) return reported;
      const memberItems = new Map<string, GridItem>(
        (layouts[bp] ?? []).map((item) => [item.i, item]),
      );
      return expandCompositeItems(reported, groupsPlan.groups, memberItems) as RglLayout;
    },
    [groupsPlan, layouts, bp],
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
