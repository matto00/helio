import type { Panel } from "../types/panel";
import type { RootState } from "../../../store/store";
import { panelsMatchDashboard } from "../state/panelsSlice";

/** The render gates of `PanelList` (which skeleton, empty state, drop zone or checklist applies), moved verbatim
 *  out of the component body: a pure function of the slice state it reads, called at the same point. */
export function derivePanelListGates({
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
}: {
  selectedDashboardId: string | null;
  status: RootState["panels"]["status"];
  restoringDashboardId: string | null | undefined;
  staleDashboardId: string | null;
  items: Panel[];
  dashboards: RootState["dashboards"]["items"];
  dashboardsStatus: RootState["dashboards"]["status"];
  ownsNoDashboard: boolean;
  stepByStep: boolean;
  onboardingVisible: boolean;
}) {
  // HEL-528 design.md D11/D12 + HEL-548 D2 — the grid's initial-load
  // skeleton. Now widened to admit the `idle` pre-dispatch frame TOO — but
  // only when `staleDashboardId` (HEL-548 D1) says a fetch has NOT yet been
  // dispatched for `selectedDashboardId`. Before D1's discriminator, `idle`
  // was ambiguous between two states that must render differently: no
  // dashboard selected (handled by the empty-state branch below, unaffected —
  // gated out by `selectedDashboardId !== null`) or right after a delete
  // empties the current dashboard's panels with no refetch scheduled (the
  // TERMINAL state — must render the "No panels yet" empty state, not a
  // skeleton). `staleDashboardId !== selectedDashboardId` is what tells the
  // pre-dispatch frame (fetch provably coming, per D2's proof) apart from
  // that terminal state (no fetch coming — `staleDashboardId ===
  // selectedDashboardId`), so this is NOT the widening HEL-528 task 2.4b
  // forbade: 2.4b's bare-`idle` gate could not make that distinction and so
  // parked a permanent skeleton over the terminal state; this one excludes
  // the terminal state by construction. `items[0].dashboardId !==
  // selectedDashboardId` is the D12 half: `fetchPanels.pending` does not
  // clear `items`, so a dashboard switch needs its own check beyond "no
  // items" or the PREVIOUS dashboard's panels would keep rendering under the
  // new dashboard's layout while the fetch is still in flight.
  // HEL-1575 task 4.5(6): while a lazy warm restore reads the browser store (at most 500 ms), `status` is
  // still "succeeded" with the PREVIOUS dashboard's items, which would otherwise render neither the grid
  // nor this skeleton.
  const showPanelGridSkeleton =
    selectedDashboardId !== null &&
    (status === "loading" ||
      restoringDashboardId === selectedDashboardId ||
      (status === "idle" && staleDashboardId !== selectedDashboardId)) &&
    !panelsMatchDashboard(items, selectedDashboardId);

  // HEL-528 evaluation-1.md CR3 — the dashboards fetch itself (`App.tsx`'s
  // unconditional `fetchDashboards()` mount effect) has not resolved yet, so
  // `dashboards.length === 0` below cannot be trusted to mean "this user has
  // zero dashboards" — it is equally true of every user, for the ~50-100ms a
  // cold boot's dashboards fetch is in flight. Rendering the "No dashboards
  // yet" + "New dashboard" CTA hero in that window is a false claim to a user
  // who may have dozens of dashboards, which the requester's rule 6 forbids
  // ("never flash empty content before the skeleton"); falling through to a
  // bare `null` would trip rule 6's other half ("never render nothing during
  // load"). Reuses the grid skeleton's own placeholder markup below: with no
  // dashboard selected there is no saved layout to read, so
  // `defaultDashboardLayout` (already the existing fallback) drives D10's
  // "empty saved layout" branch — the same generic 3-card placeholder a
  // brand-new dashboard's own grid would show. `dashboards.length === 0` is
  // required too, D4-style: once at least one dashboard is already known,
  // a later refetch (`status` flips to "loading" again with `items` still
  // populated) must keep rendering the already-resolved ladder below, not
  // flash back to this placeholder.
  const showBootstrapSkeleton =
    selectedDashboardId === null &&
    dashboards.length === 0 &&
    (dashboardsStatus === "idle" || dashboardsStatus === "loading");

  // HEL-554 D5/D6, tasks 4.2/2.13 — mirrors the two conditions below that
  // decide whether the zero-dashboard / zero-panel `EmptyState` would render
  // at all, absent the checklist. Reused twice: to suppress those two
  // `EmptyState`s while the checklist visibly occupies their region (D5 —
  // "keyed off the SAME visible value the surface renders on"), and to pick
  // the checklist's own Primary-vs-Secondary emphasis (D6) — Primary only in
  // the placement where no EmptyState (and so no other Primary) already
  // occupies this region; Secondary once the checklist sits above a
  // skeleton or a real, populated grid instead.
  const contentGateOpen = !(showPanelGridSkeleton || showBootstrapSkeleton);
  const wouldShowZeroDashboardEmptyState =
    contentGateOpen &&
    status !== "loading" &&
    status !== "failed" &&
    selectedDashboardId === null &&
    dashboards.length === 0;
  const wouldShowZeroPanelEmptyState =
    contentGateOpen &&
    selectedDashboardId !== null &&
    items.length === 0 &&
    (status === "succeeded" || staleDashboardId === selectedDashboardId);
  // HEL-1209 — a settled-empty workspace lands on the drop zone, which supersedes both the
  // checklist and the plain "No dashboards yet" empty state.
  // HEL-1782 (owner ruling 2): the same drop zone for a user who owns nothing, has shared dashboards listed and no dashboard
  // open, in place of "No dashboard open"; an owner keeps that state.
  const wouldShowSharedOnlyEmptyState =
    contentGateOpen &&
    status !== "loading" &&
    status !== "failed" &&
    selectedDashboardId === null &&
    dashboards.length > 0 &&
    ownsNoDashboard;
  // A shared-only user's drop zone yields only to a checklist that is actually visible: once "Set up step by step" has
  // been chosen and the checklist is then dismissed, the drop zone returns instead of leaving the pane blank. (A user with
  // no dashboard at all keeps `!stepByStep`: after a dismissal they fall back to "No dashboards yet".)
  const showFirstRunDropZone =
    dashboardsStatus === "succeeded" &&
    ((wouldShowZeroDashboardEmptyState && !stepByStep) ||
      (wouldShowSharedOnlyEmptyState && !(stepByStep && onboardingVisible)));
  const onboardingSupersedesEmptyState =
    onboardingVisible &&
    (wouldShowZeroDashboardEmptyState ||
      wouldShowZeroPanelEmptyState ||
      wouldShowSharedOnlyEmptyState);

  return {
    showPanelGridSkeleton,
    showBootstrapSkeleton,
    contentGateOpen,
    wouldShowZeroDashboardEmptyState,
    wouldShowZeroPanelEmptyState,
    wouldShowSharedOnlyEmptyState,
    showFirstRunDropZone,
    onboardingSupersedesEmptyState,
  };
}
