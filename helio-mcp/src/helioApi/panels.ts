/**
 * `HelioApi` methods for panel creation, update, image upload and placement. One link of the `HelioApi` class chain, split from
 * `helioApi.ts` (HEL-1945); methods only call `this.<m>` for methods of this link or an ancestor.
 */

import { pathSegment } from "../pathSegment.js";
import type { PanelResponse, UpdatePanelRequest } from "../types.js";
import type { ImageUploadOutcome } from "./types.js";
import { HelioApiDashboards } from "./dashboards.js";
import { placementAppearance } from "./placementAppearance.js";

/** Complete default `ChartAppearance`, mirroring the backend's
 *  `ChartAppearance.Default` (`backend/.../domain/model.scala`) and the
 *  frontend's `DEFAULT_CHART_APPEARANCE`. The backend decodes `ChartAppearance`
 *  with spray-json `jsonFormat5` where only `chartType` and `legend` are optional —
 *  `seriesColors`/`tooltip`/`axisLabels` are REQUIRED (no `legend` is sent unless the
 *  caller gave one: HEL-1566 D8, an absent legend is the automatic legend). A bare
 *  `{ chartType }` therefore fails `entity(as[CreatePanelRequest])`
 *  deserialization (generic 400) before the service runs, so `createPanel`
 *  overlays the caller's partial chart fields onto this complete base (HEL-315
 *  design D2). */
const DEFAULT_CHART_APPEARANCE: Record<string, unknown> = {
  seriesColors: [
    "#5470c6",
    "#91cc75",
    "#fac858",
    "#ee6666",
    "#73c0de",
    "#3ba272",
    "#fc8452",
    "#9a60b4",
  ],
  tooltip: { enabled: true },
  axisLabels: {
    x: { show: true, label: "X Axis" },
    y: { show: true, label: "Y Axis" },
  },
  chartType: "line",
};

/** Overlay a caller's partial `chart` appearance onto the complete default so
 *  the payload always carries `ChartAppearance`'s required fields. Non-chart
 *  appearance keys (background/color/transparency) pass through untouched. */
function withCompleteChartAppearance(appearance: Record<string, unknown>): Record<string, unknown> {
  const chart = appearance.chart;
  if (chart && typeof chart === "object" && !Array.isArray(chart)) {
    return {
      ...appearance,
      chart: { ...DEFAULT_CHART_APPEARANCE, ...(chart as Record<string, unknown>) },
    };
  }
  return appearance;
}

export class HelioApiPanels extends HelioApiDashboards {
  // HEL-907 task 3.6: createPanel/createPanels REMOVED outright -- their only callers
  // (create_panel/create_panels) are retired; replaced by placeOutputs/createContentPanel below.

  /** Upload an image (HEL-246). Posts a single `file` multipart part to
   *  `POST /api/uploads/image` — the same shape `create_csv_data_source` uses —
   *  and returns the stored `id`, its served `url` (`/api/uploads/image/<id>`),
   *  and the `helio://uploads/image/<id>` markdown reference. `content` is
   *  base64 by default (images are binary); pass `encoding: "utf8"` for text
   *  content. The backend's 413 (oversize) is surfaced verbatim by the tool. */
  async uploadImage(input: {
    content: string;
    filename: string;
    mime?: string;
    encoding?: "base64" | "utf8";
  }): Promise<ImageUploadOutcome> {
    const bytes = Buffer.from(input.content, input.encoding ?? "base64");
    const form = new FormData();
    form.set(
      "file",
      new Blob([bytes], { type: input.mime ?? "application/octet-stream" }),
      input.filename,
    );
    const result = await this.http.postMultipart<{ id: string; url: string }>(
      "/api/uploads/image",
      form,
    );
    return { ...result, markdownRef: `helio://uploads/image/${result.id}` };
  }

  // HEL-907 task 3.6: bindPanel REMOVED outright -- its only caller (bind_panel) is retired;
  // an output-kind panel's real config shape (OutputPanelConfig) only ever carries `outputId`,
  // never `dataTypeId`/`fieldMapping` (those moved to the Output itself) -- this method's own
  // PATCH body would have been silently meaningless against the current model.

  updatePanelAppearance(
    panelId: string,
    appearance: Record<string, unknown>,
  ): Promise<PanelResponse> {
    return this.http.patch<PanelResponse>(`/api/panels/${pathSegment(panelId, "panelId")}`, {
      appearance,
    });
  }

  /** `PATCH /api/panels/:id` (HEL-627) — the general edit-in-place sibling of
   *  `updatePanelAppearance`, covering `title`/`type`/`config`/`appearance`.
   *  `patch` is the already-built wire body (`write.ts`'s
   *  `buildUpdatePanelBody` does the omit-vs-absent encoding before calling
   *  this method), so this method itself is a pure pass-through, same as
   *  every other method on this class. */
  updatePanel(panelId: string, patch: UpdatePanelRequest): Promise<PanelResponse> {
    return this.http.patch<PanelResponse>(`/api/panels/${pathSegment(panelId, "panelId")}`, patch);
  }

  // ── Placements (HEL-907 task 3.6) ───────────────────────────────────────

  /** Create N `output`-kind panels (placements) on ONE dashboard in a single call
   *  (`POST /api/panels/batch`, HEL-370) — replaces `create_panel`/`create_panels`/`bind_panel`/
   *  `create_bound_panel` for the data-bound case: a placement carries ONLY `config.outputId`
   *  (no fieldMapping/aggregation on the panel itself anymore -- that lives on the Output). */
  placeOutputs(
    dashboardId: string,
    items: Array<{ outputId: string; title?: string; appearance?: Record<string, unknown> }>,
  ): Promise<{ panels: PanelResponse[] }> {
    const body = {
      dashboardId,
      panels: items.map((item) => ({
        title: item.title,
        type: "output",
        config: { outputId: item.outputId },
        // HEL-1312: per-item appearance rides the same batch request (the backend's
        // CreatePanelBatchItem already carries it); absent when not supplied.
        ...(item.appearance ? { appearance: placementAppearance(item.appearance) } : {}),
      })),
    };
    return this.http.post<{ panels: PanelResponse[] }>("/api/panels/batch", body);
  }

  /** Create ONE non-Output panel (`text`/`markdown`/`image`/`divider`, or a source-bound `form`).
   *  `config` is the subtype's create-time config (text/markdown `{content}`; image
   *  `{imageUrl, imageFit?, caption?}`; divider `{orientation?, weight?, color?}`; form
   *  `{dataSourceId, fields?, submit?}`, validated by the backend, never here). `appearance`
   *  (HEL-305 create channel), when given, has its `chart` sub-object (if any) completed against
   *  the full default `ChartAppearance` the same way the retired `createPanel` always did -- a
   *  bare `{chart: {chartType}}` fails the backend's non-optional `ChartAppearance`
   *  deserialization otherwise. */
  createContentPanel(input: {
    dashboardId: string;
    title?: string;
    type: "text" | "markdown" | "image" | "divider" | "form";
    config?: Record<string, unknown>;
    appearance?: Record<string, unknown>;
  }): Promise<PanelResponse> {
    const body: Record<string, unknown> = {
      dashboardId: input.dashboardId,
      title: input.title,
      type: input.type,
      config: input.config,
    };
    if (input.appearance) body.appearance = withCompleteChartAppearance(input.appearance);
    return this.http.post<PanelResponse>("/api/panels", body);
  }

  /** `DELETE /api/panels/:id`. Removes a single panel from its dashboard. */
  async deletePanel(panelId: string): Promise<{ deleted: true; id: string }> {
    await this.http.delete(`/api/panels/${pathSegment(panelId, "panelId")}`);
    return { deleted: true, id: panelId };
  }
}
