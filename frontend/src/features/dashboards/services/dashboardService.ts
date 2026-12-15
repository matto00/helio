import type {
  Dashboard,
  DashboardAppearance,
  DashboardLayout,
  DashboardSnapshot,
  DuplicateDashboardResponse,
} from "../types/dashboard";
import type { PagedResult } from "../../../types/models";
import { httpClient } from "../../../services/httpClient";
import { dashboardApiPath } from "./dashboardApiPath";

interface CreateDashboardRequest {
  name: string;
}

interface UpdateDashboardAppearanceRequest {
  appearance: DashboardAppearance;
}

/** HEL-1773: the app lists the dashboards it can open, so by default it opts in to the named-grant ones
 *  (`include=shared`); a caller that wants only the dashboards the user owns passes `includeShared: false`. */
export async function fetchDashboards(
  options: { includeShared?: boolean } = {},
): Promise<Dashboard[]> {
  const { includeShared = true } = options;
  const response = await httpClient.get<PagedResult<Dashboard>>("/api/dashboards", {
    params: includeShared ? { include: "shared" } : undefined,
  });
  return response.data.items;
}

export async function createDashboard(name: string): Promise<Dashboard> {
  const response = await httpClient.post<Dashboard>("/api/dashboards", {
    name,
  } satisfies CreateDashboardRequest);
  return response.data;
}

export async function renameDashboard(dashboardId: string, name: string): Promise<Dashboard> {
  const response = await httpClient.patch<Dashboard>(dashboardApiPath(dashboardId), { name });
  return response.data;
}

export async function updateDashboardAppearance(
  dashboardId: string,
  appearance: DashboardAppearance,
): Promise<Dashboard> {
  const response = await httpClient.patch<Dashboard>(dashboardApiPath(dashboardId), {
    appearance,
  } satisfies UpdateDashboardAppearanceRequest);
  return response.data;
}

export async function deleteDashboard(dashboardId: string): Promise<void> {
  await httpClient.delete(dashboardApiPath(dashboardId));
}

/** PATCHes only the breakpoints present in `layout`; the server preserves the rest (HEL-1071). With
 *  `expectedLayoutVersion` the server refuses (409) unless the stored layout is still that version (HEL-1457). */
export async function updateDashboardLayout(
  dashboardId: string,
  layout: Partial<DashboardLayout>,
  expectedLayoutVersion?: number,
): Promise<Dashboard> {
  const response = await httpClient.patch<Dashboard>(dashboardApiPath(dashboardId, "update"), {
    fields: ["layout"],
    dashboard: expectedLayoutVersion === undefined ? { layout } : { layout, expectedLayoutVersion },
  });
  return response.data;
}

/** Owner-only repair of stored-bad breakpoints (HEL-1233); the server ignores any breakpoint that is
 *  not stored-bad and writes only the layout. */
export async function repairDashboardLayout(
  dashboardId: string,
  layout: Partial<DashboardLayout>,
): Promise<Dashboard> {
  const response = await httpClient.post<Dashboard>(
    dashboardApiPath(dashboardId, "layout", "repair"),
    layout,
  );
  return response.data;
}

export async function duplicateDashboard(dashboardId: string): Promise<DuplicateDashboardResponse> {
  const response = await httpClient.post<DuplicateDashboardResponse>(
    dashboardApiPath(dashboardId, "duplicate"),
  );
  return response.data;
}

export async function exportDashboard(dashboardId: string, dashboardName: string): Promise<void> {
  const response = await httpClient.get<DashboardSnapshot>(dashboardApiPath(dashboardId, "export"));
  const blob = new Blob([JSON.stringify(response.data, null, 2)], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = `${dashboardName}.json`;
  anchor.click();
  URL.revokeObjectURL(url);
}

export async function importDashboard(
  snapshot: DashboardSnapshot,
): Promise<DuplicateDashboardResponse> {
  const response = await httpClient.post<DuplicateDashboardResponse>(
    `/api/dashboards/import`,
    snapshot,
  );
  return response.data;
}
