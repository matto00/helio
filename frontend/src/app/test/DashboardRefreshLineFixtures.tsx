import type { DashboardMeta } from "../../features/panels/state/dashboardMeta";
import { renderWithStore } from "../../test/renderWithStore";
import { DashboardRefreshLine } from "../dashboardMeta/DashboardRefreshLine";

export const baseMeta: DashboardMeta = {
  panelCount: 3,
  refreshState: "unknown",
  refreshedAt: null,
  refreshIntent: null,
  sources: [],
  moreSources: 0,
};
export const nineHoursAgo = () => new Date(Date.now() - 9 * 3600_000).toISOString();

export function renderLine(selected: string | null = "d1") {
  return renderWithStore(
    <DashboardRefreshLine />,
    { dashboards: { items: [{ id: "d1", name: "Ops" }], selectedDashboardId: selected } },
    "/dashboards",
  );
}
