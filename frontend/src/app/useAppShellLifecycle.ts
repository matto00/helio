import { useEffect } from "react";
import type { Location } from "react-router-dom";

import { useAlertInboxMonitor } from "../features/alerts/hooks/useAlertInboxMonitor";
import { fetchDashboards } from "../features/dashboards/state/dashboardsSlice";
import { fetchPanels } from "../features/panels/state/panelsSlice";
import { panelsSettledFor } from "../features/panels/state/panelsSettled";
import { showDashboardPanels } from "../features/dashboards/tabs/warm/showDashboardPanels";
import { useAppSelector } from "../hooks/reduxHooks";
import { usePickerSelection } from "../shared/chrome/usePickerSelection";
import { useSaveStateRegistry } from "../context/SaveStateContext";
import type { AppDispatch, RootState } from "../store/store";

interface AppShellLifecycleParams {
  dispatch: AppDispatch;
  panels: RootState["panels"];
  selectedDashboardId: string | null;
  onDashboardView: boolean;
  location: Location;
  selectedDashboardName: string;
  pendingPanelUpdates: RootState["panels"]["pendingPanelUpdates"];
}

/** The contiguous run of `AppShell`'s hooks that fetch panels/dashboards and keep `document.title` and the
 *  beforeunload guard in step (HEL-787-style K2 extraction: called at exactly the point the range ran). */
export function useAppShellLifecycle({
  dispatch,
  panels,
  selectedDashboardId,
  onDashboardView,
  location,
  selectedDashboardName,
  pendingPanelUpdates,
}: AppShellLifecycleParams) {
  // HEL-516 design.md D3b/task 1.2a — off `/`, `panels.items` may be empty or hold ANOTHER
  // dashboard's panels (a dashboard switch leaves the previous dashboard's items in the store
  // while its own `fetchPanels` above is in flight). `panelsMatchDashboard` is the same
  // predicate `PanelList` uses to decide whether to show its own skeleton, extracted so this
  // mount and that component can't drift apart (design.md D3b explicitly forbids a second
  // source of truth). When they don't match, re-dispatch the fetch and withhold the picker
  // until it resolves — deliberately STRICTER than `/`, which has no such loading gate.
  //
  // `panelsMatchDashboard` alone is not sufficient here, though: a dashboard with GENUINELY
  // zero panels resolves `items` to `[]` forever, which `panelsMatchDashboard` can never call a
  // match (it requires a non-empty `items[0]` to read a `dashboardId` off). `PanelList`'s own
  // `showPanelGridSkeleton` tolerates that ambiguity because it ALSO checks `status`/
  // `staleDashboardId` alongside the items check — once a fetch resolves, the skeleton hides
  // regardless of whether `items` came back empty or matching. This mount needs the same
  // extra check to tell "not yet fetched for this dashboard" apart from "fetched, and it's
  // genuinely empty": `loadedDashboardId` records which dashboard the LAST dispatched
  // `fetchPanels` targeted (set at `.pending`, unchanged by `.fulfilled`), so pairing it with
  // `status === "succeeded"` is precise even when `items` is `[]`.
  const currentDashboardPanelsReady = panelsSettledFor(panels, selectedDashboardId);
  useEffect(() => {
    if (
      panels.panelCreationModalOpen &&
      selectedDashboardId !== null &&
      !onDashboardView &&
      !currentDashboardPanelsReady &&
      panels.status !== "loading"
    ) {
      void dispatch(fetchPanels(selectedDashboardId));
    }
  }, [
    dispatch,
    currentDashboardPanelsReady,
    panels.panelCreationModalOpen,
    panels.items,
    panels.status,
    selectedDashboardId,
    onDashboardView,
  ]);

  // Drives the desktop breadcrumb text baked into the sr-only <h1> below and
  // the document.title effect — the one place both of those still need the
  // current item's name, via the shared registry/hook (HEL-724).
  const pickerSelection = usePickerSelection(location.pathname);

  const saveStateContextValue = useSaveStateRegistry();

  // HEL-517: the unread alert count and the one-time message, for as long as the shell is open.
  useAlertInboxMonitor();

  // F-019: most routes render no page-level heading and `document.title`
  // never changed on navigation. The visible per-route heading itself lives
  // in each page (out of this package's ownership); `document.title` is
  // driven from here off the same label the breadcrumb already uses, so the
  // browser tab/history entry always matches what's on screen.
  useEffect(() => {
    const section = pickerSelection.heading;
    const itemName = onDashboardView ? selectedDashboardName : pickerSelection.activeItemName;
    document.title =
      itemName && itemName !== "No dashboard selected"
        ? `${itemName} · ${section} · Helio`
        : `${section} · Helio`;
  }, [
    location.pathname,
    onDashboardView,
    selectedDashboardName,
    pickerSelection.heading,
    pickerSelection.activeItemName,
  ]);

  // beforeunload guard: warn when there are pending changes
  useEffect(() => {
    function handleBeforeUnload(event: BeforeUnloadEvent) {
      if (Object.keys(pendingPanelUpdates).length > 0) {
        event.preventDefault();
      }
    }
    window.addEventListener("beforeunload", handleBeforeUnload);
    return () => window.removeEventListener("beforeunload", handleBeforeUnload);
  }, [pendingPanelUpdates]);

  useEffect(() => {
    void dispatch(fetchDashboards());
  }, [dispatch]);

  // HEL-1575 D1/D4: panels load only once the tab set is hydrated (so no `fetchPanels` is issued for the
  // reducer's auto-selected dashboard before the saved active tab is chosen), and a valid warm copy is
  // restored with no request (`showDashboardPanels` falls back to `fetchPanels`).
  const tabsHydrated = useAppSelector((state) => state.dashboardTabs.hydrated);
  useEffect(() => {
    if (selectedDashboardId === null || !tabsHydrated) {
      return;
    }

    void dispatch(showDashboardPanels(selectedDashboardId));
  }, [dispatch, selectedDashboardId, tabsHydrated]);

  return { currentDashboardPanelsReady, pickerSelection, saveStateContextValue };
}
