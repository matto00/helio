import { expect, type Locator } from "@playwright/test";
import { CSRF_HEADER } from "./auth";
import { deleteExact } from "./remountBurstSeed";

export const TOL = 0.5;
export const ANNOTATION =
  "Source: internal sales ledger, refreshed nightly and reconciled against the finance warehouse and the audited quarterly close, including adjustments";

export type Kind = "bar" | "hist" | "bare" | "table";
export interface Variant {
  tag: string;
  kind: Kind;
  ctl: "none" | "one" | "text" | "two" | "range";
  w: number;
  h: number;
  x: number;
  y: number;
}

const WIDTHS = [
  { w: 2, x: 0 },
  { w: 4, x: 2 },
  { w: 6, x: 6 },
];

export function variants(): Variant[] {
  const out: Variant[] = [];
  const rows: Array<[Kind, "none" | "one"]> = [
    ["bar", "none"],
    ["bar", "one"],
    ["hist", "none"],
    ["hist", "one"],
  ];
  rows.forEach(([kind, ctl], row) => {
    for (const { w, x } of WIDTHS) {
      out.push({ tag: `${kind}-${ctl}-w${w}`, kind, ctl, w, h: 4, x, y: row * 4 });
    }
  });
  // One TEXT control (HEL-1444 cycle 2): its label must not be truncated.
  for (const { w, x } of WIDTHS) {
    out.push({ tag: `bar-text-w${w}`, kind: "bar", ctl: "text", w, h: 4, x, y: 25 });
  }
  // Bars that must not get taller: two controls and a lone range, at w=2 and w=4 (side by side).
  out.push({ tag: "bar-two-w2", kind: "bar", ctl: "two", w: 2, h: 4, x: 0, y: 16 });
  out.push({ tag: "bar-two-w4", kind: "bar", ctl: "two", w: 4, h: 4, x: 2, y: 16 });
  out.push({ tag: "bar-range-w2", kind: "bar", ctl: "range", w: 2, h: 4, x: 6, y: 16 });
  out.push({ tag: "bar-range-w4", kind: "bar", ctl: "range", w: 4, h: 4, x: 8, y: 16 });
  // A taller card keeps its current layout.
  out.push({ tag: "bar-one-h5-w6", kind: "bar", ctl: "one", w: 6, h: 5, x: 0, y: 20 });
  return out;
}

export const titleOf = (v: Variant) => `Revenue ${v.tag}`;

function controlsFor(ctl: Variant["ctl"]) {
  const region = { id: "c1", kind: "dropdown", column: "region", label: "Region" };
  if (ctl === "one") return [region];
  if (ctl === "text") return [{ id: "c4", kind: "text", column: "region", label: "Region" }];
  if (ctl === "two")
    return [region, { id: "c2", kind: "dropdown", column: "region", label: "Area" }];
  if (ctl === "range")
    return [{ id: "c3", kind: "numeric-range", column: "revenue", label: "Revenue" }];
  return [];
}

export async function seed(request: Parameters<typeof deleteExact>[0], list: Variant[]) {
  const post = async <T>(url: string, data: unknown) => {
    const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
    expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
    return (await res.json()) as T;
  };
  const dash = await post<{ id: string }>("/api/dashboards", { name: "HEL-1444 canvas" });
  // 500 rows > the 200-row page (truncation note); every 7th duration is text (histogram skipped note).
  const rows = Array.from({ length: 500 }, (_, i) => [
    ["East", "West"][i % 2],
    i + 1,
    i % 7 === 3 ? "n/a" : String(10 + ((i * 7) % 45)),
  ]);
  const source = await post<{ id: string }>("/api/data-sources", {
    name: "HEL-1444 source",
    type: "static",
    columns: [
      { name: "region", type: "string", required: true },
      { name: "revenue", type: "integer", required: true },
      { name: "duration", type: "string", required: true },
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>("/api/pipelines", {
    name: "HEL-1444 pipeline",
    roots: [{ sourceId: source.id }],
  });
  const output = (name: string, config: unknown) =>
    post<{ id: string }>(`/api/pipelines/${pipeline.id}/outputs`, { kind: "chart", name, config });
  const bar = await output("HEL-1444 bar", {
    chartType: "bar",
    fieldMapping: { xAxis: "region", yAxis: "revenue" },
    annotation: ANNOTATION,
  });
  const hist = await output("HEL-1444 hist", {
    chartType: "histogram",
    aggregation: null,
    fieldMapping: { xAxis: "duration" },
    chartOptions: { histogram: { binCount: 5 } },
    annotation: ANNOTATION,
  });
  await post(`/api/pipelines/${pipeline.id}/run`, {});
  // Footnote-less outputs (3 rows: no truncation; no annotation) for the D2 keying tests.
  let extra: { pipeline: string; source: string; chart: string; table: string } | null = null;
  if (list.some((v) => v.kind === "bare" || v.kind === "table")) {
    const small = await post<{ id: string }>("/api/data-sources", {
      name: "HEL-1444 small source",
      type: "static",
      columns: [
        { name: "region", type: "string", required: true },
        { name: "revenue", type: "integer", required: true },
      ],
      rows: [
        ["East", 10],
        ["West", 150],
        ["North", 90],
      ],
    });
    const p2 = await post<{ id: string }>("/api/pipelines", {
      name: "HEL-1444 small pipeline",
      roots: [{ sourceId: small.id }],
    });
    const out2 = (kind: string, name: string, config: unknown) =>
      post<{ id: string }>(`/api/pipelines/${p2.id}/outputs`, { kind, name, config });
    const chart = await out2("chart", "HEL-1444 bare", {
      chartType: "bar",
      fieldMapping: { xAxis: "region", yAxis: "revenue" },
    });
    const table = await out2("table", "HEL-1444 table", {});
    await post(`/api/pipelines/${p2.id}/run`, {});
    extra = { pipeline: p2.id, source: small.id, chart: chart.id, table: table.id };
  }
  const items: Array<{ panelId: string; x: number; y: number; w: number; h: number }> = [];
  for (const v of list) {
    const panel = await post<{ id: string }>("/api/panels", {
      dashboardId: dash.id,
      title: titleOf(v),
      type: "output",
      config: {
        outputId: {
          bar: bar.id,
          hist: hist.id,
          bare: extra?.chart,
          table: extra?.table,
        }[v.kind],
        ...(v.ctl === "none" ? {} : { controls: controlsFor(v.ctl) }),
      },
    });
    items.push({ panelId: panel.id, x: v.x, y: v.y, w: v.w, h: v.h });
  }
  // 1504px resolves to md (HEL-1574: the rail and context list take 352px, so the grid container is 1152 as 1440 gave before) (10 columns), 1900px to lg (12): md stacks the panels one per row at their
  // own width (w <= 10), so the card widths match the lg w=2/4/6 cards; sm/xs stack in one column.
  const stacked = (maxW: number) =>
    items.map((i, n) => ({ ...i, x: 0, y: n * 5, w: Math.min(i.w, maxW) }));
  const layout = { lg: items, md: stacked(10), sm: stacked(2), xs: stacked(2) };
  const upd = await request.patch(`/api/dashboards/${dash.id}/update`, {
    data: { fields: ["layout"], dashboard: { layout } },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(upd.status(), await upd.text()).toBe(200);
  return { dashboard: dash.id, pipeline: pipeline.id, source: source.id, extra };
}

export interface Rect {
  top: number;
  bottom: number;
  left: number;
  right: number;
  height: number;
}

export interface Measure {
  card: Rect | null;
  contentBoxBottom: number;
  top: Rect | null;
  bar: Rect | null;
  content: Rect | null;
  canvas: Rect | null;
  annotation: (Rect & { lines: number }) | null;
  footnotes: Array<Rect & { lines: number; text: string }>;
  footer: Rect | null;
  footerOverrunPx: number;
  label: Rect | null;
  labelClipped: boolean;
  input: Rect | null;
  titleAttr: string | null;
  titleText: string;
}

/** Geometry of one card's regions, in viewport px (null when absent). */
export async function measure(card: Locator): Promise<Measure> {
  return card.evaluate((item) => {
    const rect = (el: Element | null) => {
      if (!el) return null;
      const r = el.getBoundingClientRect();
      return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, height: r.height };
    };
    const lines = (el: Element) => {
      const cs = getComputedStyle(el);
      const pad = parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom);
      return Math.round((el.getBoundingClientRect().height - pad) / parseFloat(cs.lineHeight));
    };
    const article = item.querySelector("article.panel-grid-card")!;
    const acs = getComputedStyle(article);
    const contentBoxBottom =
      article.getBoundingClientRect().bottom -
      parseFloat(acs.paddingBottom) -
      parseFloat(acs.borderBottomWidth);
    const footer = item.querySelector(".panel-grid-card__footer");
    const ann = item.querySelector(".chart-panel__annotation");
    const bar = item.querySelector(".output-viewer-control-bar");
    const label = bar?.querySelector(".output-viewer-control-bar__label") ?? null;
    const input = bar?.querySelector("select, [role=combobox], button, input") ?? null;
    const h3 = item.querySelector("h3.panel-grid-card__title");
    return {
      card: rect(article),
      contentBoxBottom,
      top: rect(item.querySelector(".panel-grid-card__top")),
      bar: rect(bar),
      content: rect(item.querySelector(".panel-content")),
      canvas: rect(item.querySelector(".chart-panel__canvas")),
      annotation: ann ? { ...rect(ann)!, lines: lines(ann) } : null,
      footnotes: Array.from(item.querySelectorAll(".chart-panel__truncation-note")).map((n) => ({
        ...rect(n)!,
        lines: lines(n),
        text: (n as HTMLElement).innerText,
      })),
      footer: rect(footer),
      footerOverrunPx: footer ? footer.getBoundingClientRect().bottom - contentBoxBottom : 0,
      label: rect(label),
      labelClipped: label ? label.scrollWidth > label.clientWidth + 0.5 : false,
      input: rect(input),
      titleAttr: h3?.getAttribute("title") ?? null,
      titleText: h3?.textContent ?? "",
    };
  });
}
