/**
 * `HelioApi` methods for dashboard reads, creation, layout and deletion. One link of the `HelioApi` class chain, split from
 * `helioApi.ts` (HEL-1945); methods only call `this.<m>` for methods of this link or an ancestor.
 */

import {
  HelioApiError,
  HelioLayoutConflictError,
  LONG_REQUEST_TIMEOUT_SECONDS,
} from "../httpClient.js";
import { pathSegment } from "../pathSegment.js";
import type {
  AskDashboardResponse,
  DashboardResponse,
  DashboardSnapshot,
  Paged,
  PanelResponse,
  ProposalPanel,
} from "../types.js";
import type { DashboardWithPanels } from "./types.js";
import { HelioApiBase } from "./base.js";

export class HelioApiDashboards extends HelioApiBase {
  /** HEL-1785: always `include=shared`, so the list is the caller's own dashboards plus those shared with them
   *  (a named grant), each with `accessRole`. The server param is opt-in; without it only owned dashboards return. */
  listDashboards(limit = 200, offset = 0): Promise<Paged<DashboardResponse>> {
    return this.http.get<Paged<DashboardResponse>>("/api/dashboards", {
      limit,
      offset,
      include: "shared",
    });
  }

  /** Every panel of a dashboard from `GET /api/dashboards/:id/panels` (the route a viewer grantee can read), following
   *  `total` page by page so a large dashboard is not truncated. */
  private async listAllPanels(dashboardId: string): Promise<PanelResponse[]> {
    const limit = 500;
    const panels: PanelResponse[] = [];
    for (;;) {
      const page = await this.http.get<Paged<PanelResponse>>(
        `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}/panels`,
        {
          limit,
          offset: panels.length,
        },
      );
      panels.push(...page.items);
      if (page.items.length === 0 || panels.length >= page.total) return panels;
    }
  }

  /** Compose: list-find (id/name/appearance/layout/owner/accessRole) + panels. An owner or editor reads the panels from
   *  the export snapshot; a viewer's export is refused (403), so a viewer reads `/panels` and the items are mapped to
   *  the export's panel shape (`snapshotId` = `id`; `dataAsOf` and `orphanedControlIds` are not carried). */
  async getDashboard(dashboardId: string): Promise<DashboardWithPanels> {
    pathSegment(dashboardId, "dashboardId"); // reject a bad id before the list call
    const page = await this.listDashboards();
    const record = page.items.find((d) => d.id === dashboardId);
    if (!record) {
      throw new HelioApiError(
        404,
        `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}`,
        `No dashboard with id ${dashboardId} is visible to this token.`,
      );
    }
    if (record.accessRole === "viewer") {
      const panels = await this.listAllPanels(dashboardId);
      return {
        ...record,
        panels: panels.map((p) => ({
          snapshotId: p.id,
          id: p.id,
          title: p.title,
          type: p.type,
          appearance: p.appearance,
          config: p.config,
        })),
      };
    }
    const snapshot = await this.http.get<DashboardSnapshot>(
      `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}/export`,
    );
    return { ...record, panels: snapshot.panels };
  }

  /** `GET /api/dashboards/:id/export` alone (no list call) — the panels' configs, used to read an
   *  output panel's current `config.controls`. */
  getDashboardSnapshot(dashboardId: string): Promise<DashboardSnapshot> {
    return this.http.get<DashboardSnapshot>(
      `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}/export`,
    );
  }

  /** `PATCH /api/dashboards/:id` with only the supplied keys (design.md D7; HEL-883 adds
   *  `appearance`). The backend REPLACES the whole appearance, so callers pass both keys.
   *  `layout` has its own dedicated tools (`update_dashboard_layout`, `auto_layout_dashboard`). */
  updateDashboard(
    dashboardId: string,
    input: { name?: string; appearance?: { background: string; gridBackground: string } },
  ): Promise<DashboardResponse> {
    const body: Record<string, unknown> = {};
    if (input.name !== undefined) body.name = input.name;
    if (input.appearance !== undefined) body.appearance = input.appearance;
    return this.http.patch<DashboardResponse>(
      `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}`,
      body,
    );
  }

  /** Create a dashboard, or — when `ifExists: "return"` (HEL-363) — return an
   *  existing same-owner, case-insensitive/trimmed name match instead of
   *  creating a duplicate (200), so a rebuild script can target a stable
   *  dashboard without first listing + scanning for a name match. Omitting
   *  `ifExists` behaves exactly as before (always creates, 201). `tag`
   *  (HEL-907 evaluator-1 CR3, V95) is optional, free-form, set only at
   *  create time — mirrors DataSource/Pipeline's own `tag`, lets a
   *  workflow's dashboards be torn down together with `teardown_resources`
   *  instead of leaking (the exact bug this fixes — see
   *  `e2e/sleeper-rebuild.ts`'s own header comment for the incident). */
  createDashboard(input: {
    name: string;
    ifExists?: "return";
    tag?: string;
  }): Promise<DashboardResponse> {
    return this.http.post<DashboardResponse>("/api/dashboards", input);
  }

  /** Atomically replace ALL of an existing dashboard's panels with the
   *  supplied set (HEL-363, `PUT /api/dashboards/:id/contents`). Validates
   *  every panel (structure + V41 pipeline-only binding, RLS-owner-scoped)
   *  BEFORE any write — on any invalid panel, NOTHING is deleted or created
   *  and the backend's 400 names the offending panel. On success, the
   *  dashboard's old panels are gone and the new set exists; the live
   *  dashboard is never observably empty mid-rebuild. Returns the rebuilt
   *  dashboard + panels, same shape as apply_proposal. */
  replaceDashboardContents(
    dashboardId: string,
    panels: ProposalPanel[],
  ): Promise<{ dashboard: DashboardResponse; panels: PanelResponse[] }> {
    return this.http.put<{ dashboard: DashboardResponse; panels: PanelResponse[] }>(
      `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}/contents`,
      { panels },
    );
  }

  // ── Delete ────────────────────────────────────────────────────────────────
  //
  // Most delete endpoints answer `204 No Content` (the backend's
  // `ServiceResponse.runNoContent`), so there is no body to return; each
  // wrapper resolves to a small `{ deleted: true, id }` acknowledgement so the
  // MCP tool result is not an empty string. EXCEPTION (HEL-906 task 3.2):
  // `DELETE /api/pipeline-steps/:id` now answers `200 OK` with a
  // `{ removedTailStepCount }` splice-on-delete report instead — this wrapper
  // still discards that body (never reads status or response data beyond
  // "the request succeeded"), so the change is not observed here, but the
  // stale "every delete endpoint answers 204" claim would have been wrong to
  // leave in place. Deletion is permanent — the backend is owner-scoped (a
  // non-owner and an unknown id both get 404 (HEL-1002), surfaced verbatim by the tool's
  // guarded handler). Cascades are FK-enforced in PostgreSQL.

  /** `DELETE /api/dashboards/:id`. Owner-only. Cascades to the dashboard's
   *  panels (and per-user zoom prefs). Does not touch data sources/types. */
  async deleteDashboard(dashboardId: string): Promise<{ deleted: true; id: string }> {
    await this.http.delete(`/api/dashboards/${pathSegment(dashboardId, "dashboardId")}`);
    return { deleted: true, id: dashboardId };
  }

  /** Set one or more breakpoints of a dashboard's responsive grid layout. PATCHes
   *  /api/dashboards/:id with ONLY the breakpoints named (HEL-1071): the backend keeps every other
   *  breakpoint as stored, and rejects with 400 (naming the breakpoint and panel ids, saving nothing)
   *  a named breakpoint that overlaps or leaves its column grid (lg 12, md 10, sm 6, xs 2). */
  updateDashboardLayout(
    dashboardId: string,
    layout: Partial<
      Record<
        "lg" | "md" | "sm" | "xs",
        { panelId: string; x: number; y: number; w: number; h: number }[]
      >
    >,
    expectedLayoutVersion: number,
  ): Promise<DashboardResponse> {
    return this.withLayoutConflict(expectedLayoutVersion, () =>
      this.http.patch<DashboardResponse>(
        `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}`,
        {
          layout,
          expectedLayoutVersion,
        },
      ),
    );
  }

  /** Pack `{panelId, w, h}` sizes into non-overlapping `{x,y,w,h}` positions
   *  and persist them (HEL-367, `POST /api/dashboards/:id/auto-layout`) —
   *  replaces the need for a caller to compute panel positions itself (the
   *  server flows sizes left-to-right, wraps overflowing rows, widens ragged
   *  shelf edges, and clamps out-of-bounds sizes per panel kind). Input order
   *  is visual order; `cols` defaults to 12. Panels omitted from `items` keep
   *  their current saved position; a `panelId` not on the dashboard causes
   *  the backend to reject the whole request with 400 (surfaced verbatim by
   *  the tool's guarded handler, not swallowed here). HEL-1071: without
   *  `breakpoint` every breakpoint is packed at its own column count; with it
   *  only that breakpoint is packed (`w` in its units) and the rest are untouched. */
  autoLayoutDashboard(
    dashboardId: string,
    items: { panelId: string; w: number; h: number }[],
    cols?: number,
    breakpoint?: "lg" | "md" | "sm" | "xs",
    expectedLayoutVersion?: number,
  ): Promise<DashboardResponse> {
    return this.withLayoutConflict(expectedLayoutVersion ?? null, () =>
      this.http.post<DashboardResponse>(
        `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}/auto-layout`,
        {
          items,
          cols,
          breakpoint,
          ...(expectedLayoutVersion !== undefined ? { expectedLayoutVersion } : {}),
        },
      ),
    );
  }

  /** Run one layout write; a 409 carrying the server's current dashboard becomes a
   *  `HelioLayoutConflictError`. Never re-sends (HEL-1524): the caller decides how to recompute. */
  private async withLayoutConflict<T>(
    expectedLayoutVersion: number | null,
    send: () => Promise<T>,
  ): Promise<T> {
    try {
      return await send();
    } catch (err) {
      if (err instanceof HelioApiError && err.status === 409) {
        const current = (err.body as { dashboard?: unknown } | undefined)?.dashboard;
        if (current !== null && typeof current === "object") {
          throw new HelioLayoutConflictError(
            err.url,
            err.message,
            current as DashboardResponse,
            expectedLayoutVersion,
          );
        }
      }
      throw err;
    }
  }

  /** `POST /api/dashboards/:id/ask` (`ask_dashboard`, HEL-1747): body is exactly `{question}`. */
  askDashboard(dashboardId: string, question: string): Promise<AskDashboardResponse> {
    return this.http.post<AskDashboardResponse>(
      `/api/dashboards/${pathSegment(dashboardId, "dashboardId")}/ask`,
      { question },
      undefined,
      { minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS },
    );
  }
}
