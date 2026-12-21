import { Compass } from "lucide-react";
import { useLayoutEffect } from "react";
import { useLocation, useNavigate, useParams } from "react-router-dom";

import { FirstRunRefineBar } from "../../onboarding/ui/FirstRunRefineBar";
import type { FirstRunBuildResult } from "../../onboarding/services/firstRunService";
import { PanelList } from "../../panels/ui/PanelList";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { EmptyState } from "../../../shared/ui/EmptyState";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { useBareRouteRedirect } from "../hooks/useBareRouteRedirect";
import { useRouteFollowsSelection } from "../hooks/useRouteFollowsSelection";
import { setSelectedDashboardId } from "../state/dashboardsSlice";

function firstRunResultFor(state: unknown, dashboardId: string): FirstRunBuildResult | null {
  const result = (state as { firstRun?: FirstRunBuildResult } | null)?.firstRun;
  return result && result.dashboardId === dashboardId ? result : null;
}

/** The authenticated `/dashboards/:id` route (HEL-1209): a stable URL to land on after the first
 *  run. It selects the routed dashboard only when the id changes or the dashboard first becomes
 *  known — never on every selection change, which would undo a selection made elsewhere (a
 *  picker, a tab). HEL-2185: the other direction is `useRouteFollowsSelection`, which moves the
 *  URL to a selection made elsewhere. The public viewer is the different, longer
 *  `/dashboards/:id/panels`.
 *
 *  It also serves the bare `/dashboards` (no id). Both routes use this one element type so react-router keeps the instance
 *  (and the panel grid under it) when the bare URL is replaced by `/dashboards/<id>` (`useBareRouteRedirect`); two different
 *  element types would unmount and remount the grid at that moment. */
export function DashboardRoute() {
  useRouteFollowsSelection();
  useBareRouteRedirect();
  const { id = "" } = useParams();
  const bare = id === "";
  const dispatch = useAppDispatch();
  const navigate = useNavigate();
  const location = useLocation();
  const { items, status, error } = useAppSelector((state) => state.dashboards);
  const known = items.some((dashboard) => dashboard.id === id);

  // HEL-2206: this MUST be a layout effect, not `useEffect`. A passive effect runs in a later task than the commit (or at the
  // start of the next render), so a pick made in between is dispatched first and this effect then writes the OLD route id
  // after it: a passive effect can run after a later pick and undo it (the list and tab picks are lost, the chip and palette
  // picks bounce C > A > C). A layout effect runs inside the commit, so no event handler can run between the route's commit
  // and this write, and the write always precedes any later pick. Do not change it back.
  useLayoutEffect(() => {
    if (known) dispatch(setSelectedDashboardId(id));
  }, [dispatch, id, known]);

  if (!bare && !known && (status === "idle" || status === "loading")) {
    return <PageStatus status="loading" loadingLabel="Loading dashboard" />;
  }
  if (!bare && !known && status === "failed") {
    return <PageStatus status="failed" message={error ?? "Failed to load dashboards."} />;
  }
  if (!bare && !known) {
    return (
      <EmptyState
        icon={<Compass />}
        title="Dashboard not found"
        description="That dashboard doesn't exist or you don't have access to it."
        cta={{ label: "Back to dashboards", onClick: () => navigate("/dashboards") }}
      />
    );
  }

  const firstRun = bare ? null : firstRunResultFor(location.state, id);
  return (
    <>
      {firstRun ? <FirstRunRefineBar result={firstRun} /> : null}
      <PanelList />
    </>
  );
}
