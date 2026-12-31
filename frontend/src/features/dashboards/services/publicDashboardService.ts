// HEL-590 CR1 -- HTTP wrapper for the public, optional-auth `GET /api/dashboards/:id/panels`
// endpoint when read with a share-link token (sent in the `X-Share-Token` header). Deliberately separate from
// `panelService.fetchPanels` (authenticated dashboards never carry a token) so this call site's
// single-outcome-on-failure contract (see `PublicDashboardViewerPage.tsx`) isn't accidentally
// shared with, or weakened by, the authenticated path's normal error handling.

import { httpClient } from "../../../services/httpClient";
import type { Panel } from "../../panels/types/panel";
import type { DashboardBackground, DashboardLayout } from "../types/dashboard";
import { parseDashboardBackground } from "./publicDashboardBackground";
import type { DatasetFieldType } from "../../sources/types/dataSource";
import type { PagedResult } from "../../../types/models";
import { dashboardApiPath } from "./dashboardApiPath";
import { shareTokenHeaders } from "./shareTokenHeaders";
import { preloadChartPanel } from "../../panels/ui/renderers/chartPanelModule";
import {
  isFilterActive,
  type FilteredMetric,
  type OutputRowsFilter,
  type OutputRowsSort,
} from "../../pipelines/services/outputService";
import type {
  OutputFilterCapabilitiesResponse,
  OutputSchemaField,
  PublicOutputMeta,
} from "../../pipelines/types/output";

/** HEL-1587: the panel list also carries the dashboard's stored layout (each breakpoint filtered to the listed panels). */
export interface PublicDashboardPanels {
  panels: Panel[];
  layout: DashboardLayout;
  /** HEL-2029: the dashboard's background; the default when an older server sends none. */
  background?: DashboardBackground;
}

export async function fetchPublicDashboardPanels(
  dashboardId: string,
  token: string,
): Promise<PublicDashboardPanels> {
  const response = await httpClient.get<
    PagedResult<Panel> & { layout?: DashboardLayout; dashboardBackground?: unknown }
  >(dashboardApiPath(dashboardId, "panels"), shareTokenHeaders(token));
  // A missing `layout` (an older server) degrades to empty breakpoints: every panel is then auto-placed.
  return {
    panels: response.data.items,
    layout: response.data.layout ?? { lg: [], md: [], sm: [], xs: [] },
    background: parseDashboardBackground(response.data.dashboardBackground),
  };
}

/** HEL-1587: `GET /api/dashboards/:dashboardId/panels/:panelId/form-schema` -- exactly `name`/`type`/`required` of ONLY the
 *  fields a form panel binds, readable behind the share link. Feeds the read-only form preview. */
export interface PublicFormFieldDeclaration {
  name: string;
  type: DatasetFieldType;
  required: boolean;
}

export async function fetchPublicFormSchema(
  dashboardId: string,
  panelId: string,
  token: string,
): Promise<{ fields: PublicFormFieldDeclaration[] }> {
  const response = await httpClient.get<{ fields: PublicFormFieldDeclaration[] }>(
    dashboardApiPath(dashboardId, "panels", panelId, "form-schema"),
    shareTokenHeaders(token),
  );
  return response.data;
}

export interface PublicPanelRowsResult {
  items: Record<string, unknown>[];
  total: number;
  offset: number;
  limit: number;
  /** HEL-1326: see `FilteredMetric`. */
  metric?: FilteredMetric | null;
  /** HEL-1705: the page's column order (see `FetchOutputRowsResult.columns`). */
  columns?: string[];
  /** HEL-2258: see `FetchOutputRowsResult.version`. */
  version?: string;
}

/** HEL-1190 design.md D1/D6 — `GET /api/dashboards/:dashboardId/panels/:panelId/rows`, extended
 *  with the SAME `sort`/`filter` query-param shape the authenticated `GET /api/outputs/:id/rows`
 *  accepts (task 1.2); a `filter` naming a column outside this panel's own configured controls is
 *  rejected server-side (D5/D6), never silently narrowed here. */
export async function fetchPublicPanelRows(
  dashboardId: string,
  panelId: string,
  token: string | undefined,
  offset = 0,
  limit = 200,
  sort?: OutputRowsSort,
  filter?: OutputRowsFilter,
): Promise<PublicPanelRowsResult> {
  // HEL-1773: `token` is absent for a signed-in dashboard grantee, whom the route admits by their grant alone.
  const params: Record<string, string | number> = { offset, limit };
  if (sort) params.sort = `${sort.column}:${sort.direction}`;
  if (isFilterActive(filter)) params.filter = JSON.stringify(filter);
  const response = await httpClient.get<PublicPanelRowsResult>(
    dashboardApiPath(dashboardId, "panels", panelId, "rows"),
    { params, ...shareTokenHeaders(token) },
  );
  return response.data;
}

/** HEL-1190 design.md D8 — `GET /api/dashboards/:dashboardId/panels/:panelId/output-meta`.
 *  Deliberately reconstructs `PublicOutputMeta` field-by-field (never spreads the wire response)
 *  so `ownerId` is always the literal `null` this narrower type declares (design.md D9's nuance).
 *  HEL-1197: the wire response no longer carries `ownerId` at all; the reconstruction stays so a
 *  renderer prop can never receive a real owner id even if a future wire shape re-added one. */
export async function fetchPublicOutputMeta(
  dashboardId: string,
  panelId: string,
  token?: string,
): Promise<PublicOutputMeta> {
  const response = await httpClient.get<{
    kind: string;
    config: Record<string, unknown>;
    schema: OutputSchemaField[];
  }>(dashboardApiPath(dashboardId, "panels", panelId, "output-meta"), {
    ...shareTokenHeaders(token),
  });
  const { kind, config, schema } = response.data;
  // HEL-1760: start loading the chart code now; it overlaps the rows fetch instead of waiting for the chart to mount.
  if (kind === "chart") preloadChartPanel();
  return { kind, config, schema, ownerId: null };
}

/** HEL-1190 design.md D5 — the panel-scoped public equivalent of `getFilterCapabilities`, already
 *  narrowed server-side to only this panel's own configured control columns. */
export async function fetchPublicFilterCapabilities(
  dashboardId: string,
  panelId: string,
  token?: string,
): Promise<OutputFilterCapabilitiesResponse> {
  const response = await httpClient.get<OutputFilterCapabilitiesResponse>(
    dashboardApiPath(dashboardId, "panels", panelId, "filter-capabilities"),
    shareTokenHeaders(token),
  );
  return response.data;
}

/** HEL-1190 design.md D5 — the panel-scoped public equivalent of `getDistinctValues`; `column`
 *  MUST be one of this panel's own configured control columns or the server rejects it (400). */
export async function fetchPublicDistinctValues(
  dashboardId: string,
  panelId: string,
  token: string | undefined,
  column: string,
): Promise<{ column: string; values: Array<{ value: string; count: number }> }> {
  const response = await httpClient.get<{
    column: string;
    values: Array<{ value: string; count: number }>;
  }>(dashboardApiPath(dashboardId, "panels", panelId, "distinct-values"), {
    // HEL-1780: a signed-in grantee sends no token (the route admits them by their grant).
    params: { column },
    ...shareTokenHeaders(token),
  });
  return response.data;
}
