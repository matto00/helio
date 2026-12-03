import { LayoutDashboard, LayoutGrid, TriangleAlert } from "lucide-react";

import type { useCreateDashboardAction } from "../../dashboards/hooks/useCreateDashboardAction";
import type { selectDashboardAccessRole } from "../../dashboards/state/dashboardAccess";
import { EmptyState } from "../../../shared/ui/EmptyState";
import type { RootState } from "../../../store/store";
import type { useCreatePanelAction } from "../hooks/useCreatePanelAction";

/** The zero-dashboard, no-dashboard-open and zero-panel empty states of `PanelList` (moved verbatim out of its
 *  render; every prop is a value the render read). */
export function PanelListEmptyStates({
  contentGateOpen,
  wouldShowZeroDashboardEmptyState,
  wouldShowSharedOnlyEmptyState,
  wouldShowZeroPanelEmptyState,
  onboardingVisible,
  showFirstRunDropZone,
  createDashboardAction,
  createPanelAction,
  status,
  selectedDashboardId,
  dashboards,
  accessRole,
}: {
  contentGateOpen: boolean;
  wouldShowZeroDashboardEmptyState: boolean;
  wouldShowSharedOnlyEmptyState: boolean;
  wouldShowZeroPanelEmptyState: boolean;
  onboardingVisible: boolean;
  showFirstRunDropZone: boolean;
  createDashboardAction: ReturnType<typeof useCreateDashboardAction>;
  createPanelAction: ReturnType<typeof useCreatePanelAction>;
  status: RootState["panels"]["status"];
  selectedDashboardId: string | null;
  dashboards: RootState["dashboards"]["items"];
  accessRole: ReturnType<typeof selectDashboardAccessRole>;
}) {
  return contentGateOpen ? (
    <>
      {wouldShowZeroDashboardEmptyState && !onboardingVisible && !showFirstRunDropZone
        ? // HEL-548 D6/D6a/task 3.3 (HEL-770 absorbed) — conditional
          // error intent, applied within this ONE branch: a failed
          // create renders the error-title/-icon/role="alert" treatment
          // (parity with HEL-539's five `intent="error"` siblings),
          // carrying the thunk's own (now-specific, D6) rejection
          // message. With no failure present the ordinary first-run
          // empty state stays exactly as neutral as before — unchanged,
          // no role="alert". The CTA is the same `New dashboard` /
          // `Creating…` action either way, so a failed attempt can be
          // retried from the same surface.
          //
          // HEL-554 D5 — suppressed (the `!onboardingVisible` guard above)
          // whenever the checklist supersedes this region; the checklist
          // carries the same "never blank"/CTA/announced-error guarantees
          // itself (`frontend-panel-empty-state`'s modified requirement).
          (() => {
            const createDashboardError = createDashboardAction.error;
            return createDashboardError !== null ? (
              <EmptyState
                intent="error"
                icon={<TriangleAlert />}
                title="Couldn't create dashboard"
                description={createDashboardError}
                cta={createDashboardAction.cta}
              />
            ) : (
              <EmptyState
                icon={<LayoutDashboard />}
                title="No dashboards yet"
                description="Create your first dashboard to start adding panels."
                cta={createDashboardAction.cta}
              />
            );
          })()
        : null}
      {/* D5 — NOT suppressed by `onboardingVisible`: dashboards exist
              once this branch can render, so it is never a first-run state
              and has no CTA of its own to double up with the checklist. */}
      {status !== "loading" &&
      status !== "failed" &&
      selectedDashboardId === null &&
      dashboards.length > 0 &&
      !wouldShowSharedOnlyEmptyState ? (
        <EmptyState
          icon={<LayoutDashboard />}
          title="No dashboard open"
          description="Choose a dashboard from the list, or press ⌘K."
        />
      ) : null}
      {/* HEL-548 D1/D2/task 2.3 — admits the terminal (post-delete)
              state alongside the resolved-succeeded one:
              `staleDashboardId === selectedDashboardId` means
              `markDashboardPanelsStale` invalidated THIS dashboard with no
              refetch scheduled (deletePanel's terminal case). Closes the §7
              gap HEL-528 design.md D11 traced and assigned to this ticket —
              deleting a dashboard's last panel used to render nothing at
              all, permanently. `selectedDashboardId !== null` is hoisted
              into the gate itself (previously only guarded the cta) so a
              CTA-less hero can never render in a state this branch already
              excludes.

              HEL-554 D5 — suppressed while the checklist supersedes this
              region too (including this exact post-delete state — the
              modified `frontend-panel-empty-state` spec's own scenario). */}
      {wouldShowZeroPanelEmptyState && !onboardingVisible ? (
        accessRole === "viewer" ? (
          // HEL-1773: a viewer cannot add a panel, so the empty state offers no action.
          <EmptyState
            icon={<LayoutGrid />}
            title="No panels yet"
            description="This dashboard has no panels yet."
          />
        ) : (
          <EmptyState
            icon={<LayoutGrid />}
            title="No panels yet"
            description="Add a panel to start building your dashboard."
            cta={createPanelAction.cta}
          />
        )
      ) : null}
    </>
  ) : null;
}
