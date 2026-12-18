import { useEffect, useRef } from "react";
import { useStore } from "react-redux";
import { useNavigate } from "react-router-dom";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import type { RootState } from "../../../store/store";
import { setSelectedDashboardId } from "../state/dashboardsSlice";
import { deepLinkDashboardId } from "../tabs/loadTarget";

/** The dashboard id of the URL the browser has COMMITTED to. react-router renders a location change inside
 *  `startTransition` while Redux renders at once, so `useParams()` can lag the real URL by a render; the history entry
 *  itself is already written. A malformed path (`/dashboards/%E0`) names no dashboard instead of throwing. */
function committedDashboardId(): string | null {
  try {
    return deepLinkDashboardId(window.location.pathname);
  } catch {
    return null;
  }
}

/**
 * HEL-2185 design.md D1: keeps `/dashboards/:id` naming the shown dashboard when something other than the route moved the
 * selection (a list / sheet / breadcrumb pick, a tab close, a delete, a create). Mounted by `DashboardRoute`.
 *
 * It acts only when the selection CHANGES to something other than the committed URL id, and only when the URL was in step
 * with the previous selection (or is a settled "not found" and something was selected before). It does nothing when the
 * caller already navigated (chip row, palette, first run: the committed URL names the new selection), on Back/Forward
 * (the route moves first and its own effect selects that id), on a load-time selection write (the previous value is null),
 * and whenever the URL has left `/dashboards/:id`.
 *
 * Push for a changed view; replace when the routed dashboard disappeared or the selection became empty.
 */
export function useRouteFollowsSelection(): void {
  const selected = useAppSelector((state) => state.dashboards.selectedDashboardId);
  const items = useAppSelector((state) => state.dashboards.items);
  const status = useAppSelector((state) => state.dashboards.status);
  const navigate = useNavigate();
  const store = useStore<RootState>();
  const dispatch = useAppDispatch();
  const previous = useRef(selected);

  // Back/Forward onto a dashboard URL selects that dashboard at once. The route's own select-on-id effect does this when the
  // route id changes, but a Back pressed before the router rendered the location a pick pushed pops to an entry whose route id
  // never changed (same id, same key), so that effect never runs and the URL would name A while B stays shown.
  useEffect(() => {
    const onPopState = () => {
      const committed = committedDashboardId();
      if (committed === null) return;
      const { items, selectedDashboardId } = store.getState().dashboards;
      if (selectedDashboardId === committed) return;
      if (items.some((dashboard) => dashboard.id === committed)) {
        dispatch(setSelectedDashboardId(committed));
      }
    };
    window.addEventListener("popstate", onPopState);
    return () => window.removeEventListener("popstate", onPopState);
  }, [store, dispatch]);

  useEffect(() => {
    const before = previous.current;
    previous.current = selected;
    // Before the committed id is computed: a re-run with an unchanged selection must never parse the URL (C2).
    if (before === selected) return;

    const committed = committedDashboardId();
    if (committed === null) return; // the URL left /dashboards/:id; it is somebody else's now (C1)
    if (selected === committed) return;

    const known = items.some((dashboard) => dashboard.id === committed);
    const settledNotFound = !known && status === "succeeded" && before !== null;
    if (before !== committed && !settledNotFound) return;

    if (selected === null) {
      navigate("/dashboards", { replace: true });
      return;
    }
    navigate(`/dashboards/${encodeURIComponent(selected)}`, { replace: !known });
  }, [selected, items, status, navigate]);
}
