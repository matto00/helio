// POC (story panels) on the phone stack: the stack's panel order with each story merged into one entry.

import { useMemo } from "react";

import type { DashboardLayout } from "../../../dashboards/types/dashboard";
import { getOutputMetaCached } from "../../state/outputMetaCache";
import { getOutputId, isOutputRemoved } from "../../state/panelNarrowing";
import type { Panel } from "../../types/panel";
import { computeStoryGroups, storyStackEntries, type StoryStackEntry } from "./story/storyGroups";
import { isStoryPanelsEnabled } from "./story/storyPrefs";

/** Panels of no stored group: `MobilePanelStack` defaults to this when it is given none. */
export const NO_GROUPED: ReadonlySet<string> = new Set();

/** The Output kind already in the shared meta cache (story member ordering only; never fetches). */
function cachedOutputKind(panel: Panel): string | undefined {
  const outputId = getOutputId(panel);
  return outputId ? getOutputMetaCached(outputId)?.kind : undefined;
}

/** The stack's panel order with each story (adjacent same-title panels in the xs layout the stack orders by) merged into
 *  one entry. Flag off: one entry per panel, exactly the stack as before. A removed Output panel never joins a story (it
 *  keeps its own hook-free item), and neither does a member of a stored group (HEL-2028: `groupedIds`). */
export function useStackEntries(
  orderedPanels: Panel[],
  xsLayout: DashboardLayout["xs"],
  groupedIds: ReadonlySet<string>,
): StoryStackEntry[] {
  const enabled = isStoryPanelsEnabled();
  return useMemo(() => {
    const groups = enabled
      ? computeStoryGroups(
          orderedPanels.filter((panel) => !groupedIds.has(panel.id) && !isOutputRemoved(panel)),
          xsLayout,
          cachedOutputKind,
        )
      : [];
    return storyStackEntries(orderedPanels, groups);
  }, [enabled, orderedPanels, xsLayout, groupedIds]);
}
