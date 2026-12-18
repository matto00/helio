import { Route } from "react-router-dom";

import { DashboardRoute } from "../features/dashboards/ui/DashboardRoute";

/**
 * The two authenticated dashboard-view routes, declared once. `AppRoutes` mounts them and the jest route harness
 * (`test/dashboardRouteHarness.tsx`) mounts the very same elements, so a test of the route table cannot drift from the app's.
 *
 * HEL-2185: both routes render the SAME element type (`DashboardRoute`) on purpose. react-router keeps the instance, and the
 * panel grid under it, when the bare `/dashboards` is replaced by `/dashboards/<id>`; two different element types would
 * unmount and remount the grid at that moment (CI saw cards detach under load).
 *
 * HEL-1578: the dashboard view (the selected dashboard) lives at `/dashboards`. HEL-1209: `/dashboards/:id` is the first-run
 * landing URL; the public viewer is the longer `/dashboards/:id/panels`, registered outside the protected routes.
 */
export const dashboardViewRoutes = (
  <>
    <Route path="/dashboards" element={<DashboardRoute />} />
    <Route path="/dashboards/:id" element={<DashboardRoute />} />
  </>
);
