/**
 * HEL-1312 / HEL-883 — wire shape of `placeOutputs` (per-item appearance), `createContentPanel`
 * (form) and `updateDashboard` (name and/or appearance). `fetch` is injected so these assert the
 * request body without a network call.
 */

import { harness } from "./testing/helioApiHarness.js";

const BASE_CHART = {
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
  axisLabels: { x: { show: true, label: "" }, y: { show: true, label: "" } },
};

interface SentPanel {
  appearance?: { chart?: Record<string, unknown> } & Record<string, unknown>;
}

function sentPanels(call: { init: { body?: unknown } } | undefined): SentPanel[] {
  return bodyOf(call).panels as SentPanel[];
}

function bodyOf(call: { init: { body?: unknown } } | undefined): Record<string, unknown> {
  return JSON.parse(call?.init.body as string);
}

describe("HelioApi.placeOutputs appearance (HEL-1312)", () => {
  it("sends no appearance key on items that carry none", async () => {
    const { api, calls } = harness();
    await api.placeOutputs("dash-1", [{ outputId: "o1", title: "A" }]);
    const panels = sentPanels(calls[0]);
    expect(Object.keys(panels[0] ?? {})).not.toContain("appearance");
  });

  it("sends a non-chart appearance exactly as given", async () => {
    const { api, calls } = harness();
    await api.placeOutputs("dash-1", [{ outputId: "o1", appearance: { background: "#fff" } }]);
    const panels = sentPanels(calls[0]);
    expect(panels[0]?.appearance).toEqual({ background: "#fff" });
  });

  it("completes a partial chart on the backend default base and never sets chartType", async () => {
    const { api, calls } = harness();
    const legend = { show: false, position: "bottom" };
    await api.placeOutputs("dash-1", [
      { outputId: "o1", appearance: { background: "#fff", chart: { legend } } },
    ]);
    const panels = sentPanels(calls[0]);
    expect(panels[0]?.appearance).toEqual({
      background: "#fff",
      chart: { ...BASE_CHART, legend },
    });
    expect(panels[0]?.appearance?.chart).not.toHaveProperty("chartType");
  });

  it("keeps a caller-supplied chartType", async () => {
    const { api, calls } = harness();
    await api.placeOutputs("dash-1", [
      { outputId: "o1", appearance: { chart: { chartType: "bar" } } },
    ]);
    const panels = sentPanels(calls[0]);
    expect(panels[0]?.appearance?.chart).toEqual({ ...BASE_CHART, chartType: "bar" });
  });

  it("drops a null chart entirely, keeping the other appearance keys", async () => {
    const { api, calls } = harness();
    await api.placeOutputs("dash-1", [
      { outputId: "o1", appearance: { background: "#fff", chart: null } },
    ]);
    expect(sentPanels(calls[0])[0]?.appearance).toEqual({ background: "#fff" });
  });

  it("drops null-valued chart keys so create equals place-then-patch", async () => {
    const { api, calls } = harness();
    await api.placeOutputs("dash-1", [
      { outputId: "o1", appearance: { chart: { legend: null, chartType: null, tooltip: null } } },
    ]);
    const panels = sentPanels(calls[0]);
    expect(panels[0]?.appearance?.chart).toEqual(BASE_CHART);
  });
});

describe("a partial chart appearance sends no legend the caller did not give (HEL-1566 D8)", () => {
  it("place_outputs sends no legend key for a chart without one", async () => {
    const { api, calls } = harness();
    await api.placeOutputs("dash-1", [
      { outputId: "o1", appearance: { chart: { chartType: "bar" } } },
    ]);
    expect(sentPanels(calls[0])[0]?.appearance?.chart).not.toHaveProperty("legend");
  });

  it("place_outputs sends no legend key when the caller's legend is null", async () => {
    const { api, calls } = harness();
    await api.placeOutputs("dash-1", [{ outputId: "o1", appearance: { chart: { legend: null } } }]);
    expect(sentPanels(calls[0])[0]?.appearance?.chart).not.toHaveProperty("legend");
  });

  it("create_content_panel completes a partial chart without a legend", async () => {
    const { api, calls } = harness();
    await api.createContentPanel({
      dashboardId: "d1",
      type: "text",
      title: "T",
      config: { content: "x" },
      appearance: { chart: { chartType: "bar" } },
    });
    const chart = (bodyOf(calls[0]).appearance as { chart: Record<string, unknown> }).chart;
    expect(chart).not.toHaveProperty("legend");
    expect(chart).toHaveProperty("seriesColors");
    expect(chart).toHaveProperty("tooltip");
    expect(chart).toHaveProperty("axisLabels");
  });

  it("update_panel_appearance has no completion: the chart is sent exactly as given", async () => {
    const { api, calls } = harness();
    await api.updatePanelAppearance("p1", { chart: { chartType: "bar" } });
    expect(bodyOf(calls[0])).toEqual({ appearance: { chart: { chartType: "bar" } } });
  });
});

describe("HelioApi.createContentPanel form (HEL-1312)", () => {
  it("posts a form panel with config.dataSourceId to POST /api/panels", async () => {
    const { api, calls } = harness();
    const config = { dataSourceId: "ds-1", fields: [{ sourceField: "a", control: "text" }] };
    await api.createContentPanel({ dashboardId: "d1", type: "form", title: "F", config });
    expect(calls[0]?.url).toBe("https://helio.test/api/panels");
    expect(bodyOf(calls[0])).toEqual({ dashboardId: "d1", title: "F", type: "form", config });
  });
});

describe("HelioApi.updateDashboard input object (HEL-883)", () => {
  const appearance = { background: "#111", gridBackground: "#222" };

  it("sends only name when only name is supplied", async () => {
    const { api, calls } = harness();
    await api.updateDashboard("dash-1", { name: "N" });
    expect(bodyOf(calls[0])).toEqual({ name: "N" });
  });

  it("sends only appearance when only appearance is supplied", async () => {
    const { api, calls } = harness();
    await api.updateDashboard("dash-1", { appearance });
    expect(calls[0]?.init.method).toBe("PATCH");
    expect(bodyOf(calls[0])).toEqual({ appearance });
  });

  it("sends both when both are supplied", async () => {
    const { api, calls } = harness();
    await api.updateDashboard("dash-1", { name: "N", appearance });
    expect(bodyOf(calls[0])).toEqual({ name: "N", appearance });
  });
});
