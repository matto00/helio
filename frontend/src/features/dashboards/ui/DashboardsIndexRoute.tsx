import { useEffect } from "react";
import { useLocation, useNavigate } from "react-router-dom";

import { useAppSelector } from "../../../hooks/reduxHooks";
import { PanelList } from "../../panels/ui/PanelList";

/**
 * The `/dashboards` element (HEL-2185 design.md D2). The panel list is still what renders; in addition, visiting the bare URL
 * while a dashboard is selected replaces it with `/dashboards/<id>` (forwarding `location.state`), so the address bar names
 * what is shown. It stays put when nothing is selected, and when the app has already left the bare URL (a first run pushes
 * `/dashboards/<new>` in the same handler that selects it, and the router has not rendered that location yet).
 */
export function DashboardsIndexRoute() {
  const selected = useAppSelector((state) => state.dashboards.selectedDashboardId);
  const known = useAppSelector((state) =>
    state.dashboards.items.some(
      (dashboard) => dashboard.id === state.dashboards.selectedDashboardId,
    ),
  );
  const location = useLocation();
  const navigate = useNavigate();

  useEffect(() => {
    if (selected === null || !known) return;
    if (!/^\/dashboards\/?$/.test(window.location.pathname)) return;
    navigate(`/dashboards/${encodeURIComponent(selected)}`, {
      replace: true,
      state: location.state,
    });
  }, [selected, known, location.state, navigate]);

  return <PanelList />;
}
