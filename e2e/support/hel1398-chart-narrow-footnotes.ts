import { expect } from "@playwright/test";
import { CSRF_HEADER } from "./auth";
import { deleteExact } from "./remountBurstSeed";

export const MIN_CANVAS_PX = 96;

export async function seed(
  request: Parameters<typeof deleteExact>[0],
  w: number,
  h: number,
  withControl = false,
) {
  const post = async <T>(url: string, data: unknown) => {
    const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
    expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
    return (await res.json()) as T;
  };
  const dash = await post<{ id: string }>("/api/dashboards", { name: "HEL-1398 narrow" });
  // 500 rows > the 200-row page, so the chart is truncated; East is every 2nd row (250 matching).
  const rows = Array.from({ length: 500 }, (_, i) => [["East", "West"][i % 2], i + 1]);
  const source = await post<{ id: string }>("/api/data-sources", {
    name: "HEL-1398 source",
    type: "static",
    columns: [
      { name: "region", type: "string", required: true },
      { name: "revenue", type: "integer", required: true },
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>("/api/pipelines", {
    name: "HEL-1398 pipeline",
    roots: [{ sourceId: source.id }],
  });
  const chart = await post<{ id: string }>(`/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: "HEL-1398 chart",
    config: {
      chartType: "bar",
      fieldMapping: { xAxis: "region", yAxis: "revenue" },
      annotation: "Source: internal sales ledger, refreshed nightly",
    },
  });
  await post(`/api/pipelines/${pipeline.id}/run`, {});
  const panel = await post<{ id: string }>("/api/panels", {
    dashboardId: dash.id,
    title: "HEL-1398 narrow",
    type: "output",
    config: {
      outputId: chart.id,
      ...(withControl
        ? { controls: [{ id: "c1", kind: "dropdown", column: "region", label: "Region" }] }
        : {}),
    },
  });
  // auto-layout normalises sizes, so write the exact lg item (and the other breakpoints) directly.
  const item = { panelId: panel.id, x: 0, y: 0, w, h };
  const layout = { lg: [item], md: [item], sm: [item], xs: [{ ...item, w: Math.min(w, 2) }] };
  const upd = await request.patch(`/api/dashboards/${dash.id}/update`, {
    data: { fields: ["layout"], dashboard: { layout } },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(upd.status(), await upd.text()).toBe(200);
  return { dashboard: dash.id, pipeline: pipeline.id, source: source.id, panel: panel.id };
}
