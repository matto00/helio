import type { CSSProperties } from "react";
import { useCallback, useEffect, useRef, useState } from "react";
import { useContainerWidth } from "react-grid-layout";
import { useLocation } from "react-router-dom";

import "./PanelList.css";
import { defaultDashboardLayout } from "../../dashboards/state/dashboardLayout";
import { useCreateDashboardAction } from "../../dashboards/hooks/useCreateDashboardAction";
import { useDashboardViewStamp } from "../../dashboards/hooks/useDashboardViewStamp";
import { useOnboardingHost } from "../../onboarding/hooks/useOnboardingHost";
import { reopenOnboarding } from "../../onboarding/state/onboardingSlice";
import { FirstRunDropZone } from "../../onboarding/ui/FirstRunDropZone";
import { OnboardingChecklist } from "../../onboarding/ui/OnboardingChecklist";
import { DashboardAccessProvider } from "../../dashboards/state/dashboardAccessContext";
import {
  selectDashboardAccessRole,
  selectOwnedDashboards,
} from "../../dashboards/state/dashboardAccess";
import { DashboardChipRow } from "../../dashboards/ui/DashboardChipRow";
import { DashboardRefreshLine } from "../../../app/dashboardMeta/DashboardRefreshLine";
import { CrossFilterIndicator } from "./CrossFilterIndicator";
import { PanelGrid } from "./grid/PanelGrid";
import { PanelGridSkeleton } from "./grid/PanelGridSkeleton";
import { panelGridConfig } from "./grid/panelGridConfig";
import { OutputPicker } from "./OutputPicker";
import { PanelListEmptyStates } from "./PanelListEmptyStates";
import { PanelListZoomWidget } from "./PanelListZoomWidget";
import { derivePanelListGates } from "./panelListGates";
import { usePanelListZoom } from "./usePanelListZoom";
import { useCreatePanelAction } from "../hooks/useCreatePanelAction";
import { usePipelineFedFlagSync } from "../hooks/usePipelineFedFlagSync";
import { fetchPanels, setPanelCreationModalOpen } from "../state/panelsSlice";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { StatusMessage } from "../../../shared/chrome/StatusMessage";
import { PhoneDashboardRefreshProvider } from "./grid/pullRefreshRegistry";
import { Crossfade } from "../../../shared/ui/Crossfade";
import { resolveDashboardGridBackground } from "../../../theme/appearance";
import { useTheme } from "../../../theme/ThemeProvider";
import { useDashboardAppearancePreview } from "../../dashboards/hooks/dashboardAppearancePreviewContext";

export function PanelList() {
  const dispatch = useAppDispatch();
  const { theme } = useTheme();
  // F-096: `App.tsx`'s `DashboardAppearanceEditor` popover broadcasts its unsaved draft via
  // context (PanelList is rendered through `<Outlet />`, one function scope below AppShell, so a
  // plain prop can't reach it — see dashboardAppearancePreviewContext.ts). `null` outside that
  // provider (e.g. this component's own tests) preserves pre-F-096 behavior.
  const previewAppearance = useDashboardAppearancePreview();
  const {
    items: dashboards,
    selectedDashboardId,
    status: dashboardsStatus,
  } = useAppSelector((state) => state.dashboards);
  const { items, status, error, staleDashboardId, panelCreationModalOpen, restoringDashboardId } =
    useAppSelector((state) => state.panels);
  const currentUser = useAppSelector((state) => state.auth.currentUser);
  // HEL-1773: the caller's role on the open dashboard, provided to every panel component below (the cards, the detail
  // modal, the fullscreen overlay, the phone stack).
  const accessRole = useAppSelector((state) =>
    selectDashboardAccessRole(state, selectedDashboardId),
  );
  // HEL-1782: a user who owns no dashboard (every listed one is shared with them) is offered the first-run drop zone.
  const ownsNoDashboard = useAppSelector((state) => selectOwnedDashboards(state).length === 0);
  // HEL-1646: keeps the dashboard list's pipeline-fed flag current for the phone skeleton's reserved slot.
  usePipelineFedFlagSync();
  // HEL-548 D5/D6 — the create-action seam. `createDashboardAction` owns the
  // isPending/error state PanelList used to hold itself (`handleCreateDashboard`
  // moved into the hook, task 3.2); `createPanelAction` is a pure flag flip
  // over the D5a-lifted `panelCreationModalOpen` Redux field.
  const createDashboardAction = useCreateDashboardAction();
  const createPanelAction = useCreatePanelAction();
  // HEL-554 D3 — called UNCONDITIONALLY, mirroring the two hooks above: owns
  // every onboarding side effect (hydration/persistence, sticky activation,
  // the sources/pipelines fetch trigger) and reports whether the checklist
  // should be visible on this render.
  const { visible: onboardingVisible } = useOnboardingHost();
  // HEL-1209 — "Set up step by step" opts out of the first-run drop zone for the rest of this
  // mount; the checklist then shows exactly as before.
  // HEL-1578: Home's "Set up step by step" opens `/dashboards` with `state.stepByStep` so the checklist shows.
  const location = useLocation();
  const [stepByStep, setStepByStep] = useState(
    () => (location.state as { stepByStep?: boolean } | null)?.stepByStep === true,
  );
  // HEL-1578 D5: stamps the dashboard this view actually displays, for the Home page's changed dot.
  useDashboardViewStamp();
  // HEL-539 — local in-flight flag for the panels-list Retry action (status
  // itself flips straight to "loading" on retry, which swaps StatusMessage
  // out of its "failed" branch entirely; this only matters for the brief
  // window before that re-render commits).
  const [isRetryingPanels, setIsRetryingPanels] = useState(false);
  const containerRef = useRef<HTMLDivElement>(null);
  // HEL-528 skeptic-final-1.md CR1 — the ONE container-width measurement for
  // whichever of `PanelGridSkeleton`/`PanelGrid` is currently mounted inside
  // `.panel-list__zoom-container`. Previously each measured independently via
  // its own `useContainerWidth()`, so the instant the skeleton unmounted and
  // `PanelGrid` mounted fresh, it started over at `panelGridConfig.initialWidth`
  // (1280) against a real ~1152px container and RGL animated the cards from
  // the wrong width back to the right one — a visible shift on precisely the
  // swap this ticket exists to make seamless. Hoisting the measurement here
  // (the only consumer of both) means neither branch ever re-enters the 1280px
  // initial state: this component never unmounts across that transition, so
  // the width — once ResizeObserver reports the real value — stays settled.
  const { containerRef: gridWidthContainerRef, width: gridContainerWidth } = useContainerWidth({
    initialWidth: panelGridConfig.initialWidth,
  });
  // Merges the gesture-handler ref above with `useContainerWidth`'s own ref —
  // both need to observe the SAME `.panel-list__zoom-container` DOM node.
  const setZoomContainerRef = useCallback(
    (node: HTMLDivElement | null) => {
      containerRef.current = node;
      gridWidthContainerRef.current = node;
    },
    [gridWidthContainerRef],
  );
  const selectedDashboard =
    dashboards.find((dashboard) => dashboard.id === selectedDashboardId) ?? null;

  const {
    showPanelGridSkeleton,
    showBootstrapSkeleton,
    contentGateOpen,
    wouldShowZeroDashboardEmptyState,
    wouldShowZeroPanelEmptyState,
    wouldShowSharedOnlyEmptyState,
    showFirstRunDropZone,
    onboardingSupersedesEmptyState,
  } = derivePanelListGates({
    selectedDashboardId,
    status,
    restoringDashboardId,
    staleDashboardId,
    items,
    dashboards,
    dashboardsStatus,
    ownsNoDashboard,
    stepByStep,
    onboardingVisible,
  });

  const { isPhoneShell, zoomLevel, zoomContainerStyle, handleZoomChange, handleZoomReset } =
    usePanelListZoom({ selectedDashboardId, currentUser, dispatch });

  // HEL-548 D5a — reset the panel-creation modal's flag on unmount. Unlike
  // `useState`, a Redux flag outlives this component: open the modal →
  // Cmd/Ctrl+K → navigate away → PanelList unmounts with the flag still
  // `true` → returning to `/` would open the modal unbidden (browser Back
  // hits the same path). Stable dependency (`[dispatch]` only) — a changing
  // dependency would fire this cleanup on every change and close a
  // legitimately-open modal, not just on unmount. StrictMode's dev
  // double-invoke fires this cleanup once at mount too — harmless, since the
  // flag starts `false` — so don't "fix" that by deleting the reset.
  useEffect(() => {
    return () => {
      dispatch(setPanelCreationModalOpen(false));
    };
  }, [dispatch]);

  // Ctrl+scroll and trackpad-pinch zoom gesture handler.
  // React registers onWheel as passive since React 17, so a native listener
  // with { passive: false } is required to call preventDefault() and suppress
  // OS/browser default zoom behaviour.
  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;

    function handleWheel(event: WheelEvent) {
      if (!event.ctrlKey && !event.metaKey) return;
      event.preventDefault();

      // Normalize for deltaMode: DOM_DELTA_PIXEL=0, DOM_DELTA_LINE=1, DOM_DELTA_PAGE=2
      const normalizedDelta =
        event.deltaMode === 1
          ? event.deltaY * 24
          : event.deltaMode === 2
            ? event.deltaY * 600
            : event.deltaY;

      // Snap to nearest 0.1 zoom step (100 px ≡ 1 step of 0.1).
      // Positive deltaY = scroll down = zoom out, so negate.
      const snappedDelta = -(Math.round(normalizedDelta / 100) / 10);

      if (snappedDelta !== 0) {
        handleZoomChange(snappedDelta);
      }
    }

    container.addEventListener("wheel", handleWheel, { passive: false });
    return () => container.removeEventListener("wheel", handleWheel);
  }, [handleZoomChange]);

  const effectiveDashboardAppearance = previewAppearance ?? selectedDashboard?.appearance;

  // HEL-1681: the provider is DOM-less and wraps the section at every width, so the zoom container never remounts
  // across 768px; it shares one refresh registry between the refreshed line's button and the phone stack's panels.
  return (
    <DashboardAccessProvider role={accessRole}>
      <PhoneDashboardRefreshProvider>
        <section
          className="panel-list"
          aria-label="panels"
          style={
            effectiveDashboardAppearance?.gridBackground &&
            effectiveDashboardAppearance.gridBackground !== "transparent"
              ? ({
                  "--dashboard-grid-background-override": resolveDashboardGridBackground(
                    theme,
                    effectiveDashboardAppearance,
                  ),
                } as CSSProperties)
              : undefined
          }
        >
          {isPhoneShell ? (
            <>
              {selectedDashboardId ? <DashboardRefreshLine /> : null}
              <DashboardChipRow />
            </>
          ) : null}
          {selectedDashboardId && !isPhoneShell ? (
            <PanelListZoomWidget
              zoomLevel={zoomLevel}
              onZoomChange={handleZoomChange}
              onZoomReset={handleZoomReset}
            />
          ) : null}
          {panelCreationModalOpen && selectedDashboardId ? (
            <OutputPicker
              dashboardId={selectedDashboardId}
              currentDashboardPanels={items}
              onClose={() => dispatch(setPanelCreationModalOpen(false))}
            />
          ) : null}
          <StatusMessage
            status={status === "failed" ? "failed" : "idle"}
            message={error ?? undefined}
            onRetry={
              selectedDashboardId !== null
                ? () => {
                    setIsRetryingPanels(true);
                    void dispatch(fetchPanels(selectedDashboardId)).finally(() =>
                      setIsRetryingPanels(false),
                    );
                  }
                : undefined
            }
            retrying={isRetryingPanels}
          />
          {/* HEL-554 D1/D4.1 — mounted OUTSIDE line ~413's skeleton gate below (and
          outside the zero-content gate further down), so it does not blink
          out during the `fetchPanels` round trip after step 3 auto-selects a
          newly-created dashboard. Renders BEFORE the zoom-container so it
          sits visually above the grid once the region stops being empty
          (D6's "above the grid" placement, e.g. the all-four-complete state,
          where real panels render beneath the still-visible completed
          chain). */}
          {showFirstRunDropZone ? (
            <FirstRunDropZone
              onStepByStep={() => {
                setStepByStep(true);
                dispatch(reopenOnboarding());
              }}
            />
          ) : null}
          {onboardingVisible && !showFirstRunDropZone ? (
            <OnboardingChecklist
              createDashboardAction={createDashboardAction}
              emphasisVariant={onboardingSupersedesEmptyState ? "primary" : "secondary"}
            />
          ) : null}
          {/* HEL-588 tasks.md 4.3 — mounted unconditionally; self-gates on
          `crossFilter !== null` (renders nothing otherwise). Placed above the
          grid, alongside the onboarding checklist, so the active filter is
          visible before scrolling into the narrowed panels themselves. */}
          <CrossFilterIndicator />
          {/* HEL-528 design.md D10/D11/D12 — the same `.panel-list__zoom-container`
          wrapper the resolved grid renders into, so a saved zoom level other
          than 1 does not displace the swap when real panels arrive.

          skeptic-final-1.md CR1, second occurrence — this wrapper is now a
          SINGLE, ALWAYS-MOUNTED element (only its CHILD varies), not two
          separate copies that each mounted/unmounted as the branch swapped.
          `useContainerWidth` (see `gridContainerWidth` above) attaches its
          `ResizeObserver` once, when `PanelList` itself first mounts, to
          whatever DOM node its ref pointed at then — it does not re-attach if
          that node's identity later changes. The FIRST version of this fix
          kept two separate `<div ref={setZoomContainerRef} ...>` copies (one
          per branch) plus a real gap between the CR3 bootstrap skeleton
          ending and the panels-loading skeleton starting where NEITHER
          existed — so the wrapper unmounted and remounted as a NEW DOM node,
          orphaning the observer against a now-detached element, which reports
          0 width. Caught live (frame-traced against the now-retired type
          registry page, not
          assumed): `gridContainerWidth` sampled `1280 → 1152 → 0` across
          exactly that sequence, with `0` surviving into the panels-loading
          skeleton and staying there. Keeping ONE wrapper mounted for
          `PanelList`'s entire lifetime — with its content, not its own
          presence, driven by which branch is active — gives the hook a
          stable target for its whole one-time effect. */}
          <div
            ref={setZoomContainerRef}
            className="panel-list__zoom-container"
            style={zoomContainerStyle}
          >
            {/* HEL-1584 D5: the skeleton grid fades out in place as the real grid appears. The cards bring their own
            entrance (`contentFade={false}`, no layer fade on top), and `block` keeps the grid root and the phone stack
            at the zoom container's full width (neither has a width of its own). Both react-grid-layout instances keep
            their dashboard-id keys and share `gridContainerWidth`; the keyed `PanelGrid` still unmounts while loading,
            exactly as the ternary this replaced did. */}
            <Crossfade
              loading={showPanelGridSkeleton || showBootstrapSkeleton}
              skeleton={
                <PanelGridSkeleton
                  dashboardId={selectedDashboardId}
                  layout={selectedDashboard?.layout ?? defaultDashboardLayout}
                  width={gridContainerWidth}
                />
              }
              contentFade={false}
              block
            >
              {items.length > 0 &&
              selectedDashboardId !== null &&
              items[0].dashboardId === selectedDashboardId ? (
                <PanelGrid
                  key={selectedDashboardId}
                  dashboardId={selectedDashboardId}
                  layout={selectedDashboard?.layout ?? defaultDashboardLayout}
                  layoutVersion={selectedDashboard?.layoutVersion}
                  panels={items}
                  zoomLevel={zoomLevel}
                  width={gridContainerWidth}
                />
              ) : null}
            </Crossfade>
          </div>
          <PanelListEmptyStates
            contentGateOpen={contentGateOpen}
            wouldShowZeroDashboardEmptyState={wouldShowZeroDashboardEmptyState}
            wouldShowSharedOnlyEmptyState={wouldShowSharedOnlyEmptyState}
            wouldShowZeroPanelEmptyState={wouldShowZeroPanelEmptyState}
            onboardingVisible={onboardingVisible}
            showFirstRunDropZone={showFirstRunDropZone}
            createDashboardAction={createDashboardAction}
            createPanelAction={createPanelAction}
            status={status}
            selectedDashboardId={selectedDashboardId}
            dashboards={dashboards}
            accessRole={accessRole}
          />
        </section>
      </PhoneDashboardRefreshProvider>
    </DashboardAccessProvider>
  );
}
