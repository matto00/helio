import React, { useMemo, useState } from "react";

import { gridPanels, groupMemberIds } from "../../state/gridPanels";

import type { DashboardLayout } from "../../../dashboards/types/dashboard";
import type { Panel } from "../../types/panel";
import { DesktopPanelGrid } from "./DesktopPanelGrid";
import { MobilePanelStack } from "./MobilePanelStack";
import {
  usePanelUpdatesFlush,
  type PanelUpdatesFlushHandle,
} from "../../hooks/usePanelUpdatesFlush";
import { useStoredLayoutRepair } from "../../hooks/useStoredLayoutRepair";
import { useAppSelector } from "../../../../hooks/reduxHooks";
import { useFirstMountForToken } from "../../../../shared/motion/useFirstMountForToken";
import { DashboardReadsContext } from "../../hooks/dashboardReads";
import { panelGridConfig } from "./panelGridConfig";
import "./PanelGrid.css";

export type PanelGridHandle = PanelUpdatesFlushHandle;

interface PanelGridProps {
  dashboardId: string;
  layout: DashboardLayout;
  /** HEL-1457: the store's `layoutVersion` paired with `layout`, handed to the desktop grid's save. */
  layoutVersion?: number;
  panels: Panel[];
  zoomLevel?: number;
  /** HEL-528 skeptic-final-1.md CR1 — the grid container's measured width,
   *  now owned by `PanelList` (the only consumer of both this and
   *  `PanelGridSkeleton`) instead of a `useContainerWidth()` call local to
   *  this component. Two independent measurements — one here, one in the
   *  skeleton — each started fresh at `panelGridConfig.initialWidth` (1280),
   *  so the instant the skeleton unmounted and this component mounted, RGL
   *  painted one frame at 1280 against a real ~1152px container before its
   *  own effect corrected it a frame later: a visible arrive-wide-then-settle
   *  shift on the very swap this ticket exists to make seamless. A single,
   *  already-settled width shared by both branches removes the remount
   *  entirely. See `PanelList.tsx`'s `useContainerWidth` call. */
  width: number;
}

/**
 * Branches on `panelGridConfig.breakpoints.sm` (768px) — the same width React
 * Grid Layout uses to resolve the `xs` breakpoint — using the container width
 * `PanelList` measures and passes down (see the `width` prop doc). Below the
 * breakpoint, `<DesktopPanelGrid>` (RGL plus layout persistence) is never
 * mounted; `<MobilePanelStack>` renders instead.
 *
 * HEL-304: the pending-panel-updates flush (`usePanelUpdatesFlush`) is owned
 * here, so it runs at EVERY width — panel title/appearance edits staged in the
 * detail modal below the boundary flush via the batch endpoint exactly like
 * desktop, and "Save now" is functional on the phone stack.
 *
 * Layout persistence stays a structural desktop-only guarantee: the only path
 * that can dispatch `updateDashboardLayout` / `setLayoutPending`
 * (`useLayoutSave`) lives entirely inside `DesktopPanelGrid`. It registers its
 * `persistLayout` into this hook's flush slot on mount and clears it on
 * unmount, so below the boundary the slot is empty and there is no code path
 * capable of persisting a layout write from the phone stack. See hazard §4.1
 * of docs/mobile-pwa-handoff.md (the binding spec).
 *
 * HEL-1233 — the single, deliberate exception: `useStoredLayoutRepair` (called below, at every width)
 * lets the dashboard's OWNER, on open, POST the layout they are already shown for each stored-bad
 * breakpoint, once. It never dispatches `updateDashboardLayout` / `setLayoutPending`, never touches
 * undo history, and does nothing for a non-owner or a stored-valid layout, so below the boundary the
 * only possible layout write is that one-time repair POST.
 */
export const PanelGrid = React.forwardRef<PanelGridHandle, PanelGridProps>(function PanelGrid(
  { dashboardId, layout, layoutVersion, panels, zoomLevel = 1.0, width },
  ref,
) {
  const { registerLayoutFlush } = usePanelUpdatesFlush({ dashboardId, forwardedRef: ref });
  // HEL-2028 D4/D9: repair sees only grid panels; the phone stack draws a group's members as ordinary panels.
  const gridList = useMemo(() => gridPanels(panels), [panels]);
  const groupedIds = useMemo(() => groupMemberIds(panels), [panels]);
  const phonePanels = useMemo(() => panels.filter((p) => p.type !== "group"), [panels]);
  useStoredLayoutRepair({ dashboardId, layout, panels: gridList });

  const isPhone = width < panelGridConfig.breakpoints.sm;

  // HEL-1584 D4: the cold-load entrance plays only for panels that arrived from a network fetch, and at most once per load
  // of this dashboard's panels (`useFirstMountForToken` survives the unmount a Home round trip causes). Latched for this
  // mount (PanelList keys the grid by dashboard id), and cleared when a width crossing of `sm` swaps the shell, so the newly
  // mounted shell does not stagger panels the user is already looking at. Both adjustments are render-time state, no commit.
  const itemsOrigin = useAppSelector((state) => state.panels.itemsOrigin ?? "network");
  const loadId = useAppSelector((state) => state.panels.loadId ?? 0);
  const firstMount = useFirstMountForToken("panel-grid-entrance", `${dashboardId}:${loadId}`);
  const [playEntrance, setPlayEntrance] = useState(itemsOrigin === "network" && firstMount);
  const [shellIsPhone, setShellIsPhone] = useState(isPhone);
  if (shellIsPhone !== isPhone) {
    setShellIsPhone(isPhone);
    setPlayEntrance(false);
  }

  return (
    <DashboardReadsContext.Provider value={true}>
      <div className="panel-grid-shell">
        {isPhone ? (
          <MobilePanelStack
            panels={phonePanels}
            groupedIds={groupedIds}
            layout={layout}
            containerWidth={width}
            playEntrance={playEntrance}
          />
        ) : (
          <DesktopPanelGrid
            dashboardId={dashboardId}
            layout={layout}
            layoutVersion={layoutVersion}
            panels={panels}
            zoomLevel={zoomLevel}
            width={width}
            registerLayoutFlush={registerLayoutFlush}
            playEntrance={playEntrance}
          />
        )}
      </div>
    </DashboardReadsContext.Provider>
  );
});
