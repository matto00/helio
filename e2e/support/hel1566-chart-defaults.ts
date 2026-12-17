import { expect, type Locator, type Page } from "@playwright/test";
import { registerUser } from "./auth";
import { loginThenIsolate } from "./isolateLivePage";
import { CSRF, postJson, withChart } from "./hel1306-chart-reference-lines";

// Helpers for e2e/hel1566-chart-defaults.spec.ts: build a dashboard of Output charts through the API, and read the
// drawn labels, plot and legend of each chart off its live ECharts instance.

export interface ChartSpec {
  t: string;
  /** `[label, value]`, or `[label, value, series]` (a third `dir` column mapped as the series). */
  rows: Array<[string, number] | [string, number, string]>;
  config: Record<string, unknown>;
  h: number;
  time?: boolean;
  /** A stored panel chart appearance (no `legend`, so the legend stays automatic). */
  stored?: Record<string, unknown>;
}

export interface Rect {
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface Measure {
  w: number;
  h: number;
  legend: boolean | undefined;
  grid: Rect | undefined;
  texts: Array<Rect & { text: string }>;
  formatter: string;
}

/** zrender draws each line of a wrapped label as its own text element: join the lines that sit one under another. */
function mergeLines(texts: Measure["texts"]): Measure["texts"] {
  const out: Measure["texts"] = [];
  for (const t of [...texts].sort((a, b) => a.y - b.y)) {
    const above = out.find(
      (g) => Math.abs(g.x - t.x) < 1 && t.y - (g.y + g.h) >= 0 && t.y - (g.y + g.h) < 12,
    );
    if (above) {
      above.text += `\n${t.text}`;
      above.h = t.y + t.h - above.y;
    } else out.push({ ...t });
  }
  return out;
}

/** One reading, or null while the canvas found still belongs to echarts-for-react's temporary instance. */
async function measureOnce(card: Locator): Promise<Measure | null> {
  const info = await withChart(card, (chart, canvas) => {
    const option = chart.getOption() as unknown as {
      legend?: Array<{ show?: boolean }>;
      xAxis?: Array<{ axisLabel?: { formatter?: unknown } }>;
    };
    const component = chart.getModel().getComponent("grid") as unknown as
      | {
          coordinateSystem?: { getRect(): { x: number; y: number; width: number; height: number } };
        }
      | undefined;
    const g = component?.coordinateSystem?.getRect();
    type El = {
      style?: { text?: string };
      getBoundingRect(): { x: number; y: number; width: number; height: number };
      transform?: number[];
    };
    const texts = (chart.getZr().storage.getDisplayList(true) as unknown as El[])
      .filter((e) => e.style?.text)
      .map((e) => {
        const r = e.getBoundingRect();
        return {
          text: e.style!.text!,
          x: (e.transform?.[4] ?? 0) + r.x,
          y: (e.transform?.[5] ?? 0) + r.y,
          w: r.width,
          h: r.height,
        };
      });
    return {
      w: canvas.clientWidth,
      h: canvas.clientHeight,
      legend: option.legend?.[0]?.show,
      grid: g && { x: g.x, y: g.y, w: g.width, h: g.height },
      texts,
      formatter: typeof option.xAxis?.[0]?.axisLabel?.formatter,
    };
  });
  if (!info) return null;
  return { ...(info as Measure), texts: mergeLines((info as Measure).texts) };
}

const MEASURE_ATTEMPTS = 40;

/** A reading, retrying (up to 40 x 250ms) while the chart's own instance is not yet the one on the canvas. */
async function measure(card: Locator): Promise<Measure> {
  for (let i = 0; i < MEASURE_ATTEMPTS; i++) {
    const m = await measureOnce(card);
    if (m) return m;
    await card.page().waitForTimeout(250);
  }
  throw new Error(`no ECharts instance on the chart after ${MEASURE_ATTEMPTS} attempts`);
}

/** A chart's measurement once its labels have been drawn and stopped changing. */
export async function settled(card: Locator): Promise<Measure> {
  let last = "";
  let m = await measure(card);
  for (let i = 0; i < 20 && JSON.stringify(m) !== last; i++) {
    last = JSON.stringify(m);
    await card.page().waitForTimeout(250);
    m = await measure(card);
  }
  return m;
}

export const flat = (text: string) => text.replace(/\n/g, " ");

/** The names a drawn label can stand for: each line break is a space, or nothing after `_` or `/`, or after `-` (the
 *  name's own hyphen, or one added where a word was split, which then stands for nothing). */
function restoreBreaks(text: string): string[] {
  const [first, ...rest] = text.split("\n");
  return rest.reduce(
    (names, line) =>
      names.flatMap((s) =>
        s.endsWith("-")
          ? [s + line, s.slice(0, -1) + line]
          : "_/".includes(s.slice(-1))
            ? [s + line]
            : [`${s} ${line}`],
      ),
    [first],
  );
}

/** The drawn text elements that stand for each category: the whole name, or its start followed by an ellipsis. */
export function labelsFor(m: Measure, categories: string[], horizontal = false) {
  const g = m.grid!;
  // The category axis labels: under the plot (vertical bars) or left of it (horizontal), in category order.
  const drawn = m.texts
    .filter((t) => (horizontal ? t.x + t.w <= g.x + 1 : t.y >= g.y + g.h - 1))
    .sort((a, b) => (horizontal ? a.y - b.y : a.x - b.x));
  if (horizontal) drawn.reverse();
  return categories.map((c, i) => {
    const t = drawn[i];
    if (!t || drawn.length !== categories.length) return undefined;
    // A line break stands for a space, or for nothing after a `-`, `_` or `/` of the name. A word that is split is
    // marked with a hyphen the name does not have, so a break at a letter without one stands for nothing: such a label
    // matches no name (an unmarked break reads as a rendering bug).
    const candidates = restoreBreaks(t.text);
    const cut = (s: string) => s.endsWith("…") && c.startsWith(s.slice(0, -1).replace(/ $/, ""));
    return candidates.some((s) => s === c || cut(s)) ? t : undefined;
  });
}

export function expectInsideAndApart(m: Measure, boxes: Rect[]) {
  boxes.forEach((b, i) => {
    expect(b.x, `label ${i} left edge`).toBeGreaterThanOrEqual(-0.5);
    expect(b.y, `label ${i} top edge`).toBeGreaterThanOrEqual(-0.5);
    expect(b.x + b.w, `label ${i} right edge`).toBeLessThanOrEqual(m.w + 0.5);
    expect(b.y + b.h, `label ${i} bottom edge`).toBeLessThanOrEqual(m.h + 0.5);
    boxes.slice(i + 1).forEach((o, j) => {
      const apart =
        b.x + b.w <= o.x + 0.5 || o.x + o.w <= b.x + 0.5 || b.y + b.h <= o.y || o.y + o.h <= b.y;
      expect(apart, `labels ${i} and ${i + j + 1} overlap`).toBe(true);
    });
  });
}

/** Every label is drawn, in order, inside the canvas and clear of the others. */
export function expectAllLabels(m: Measure, categories: string[], horizontal = false) {
  const labels = labelsFor(m, categories, horizontal);
  expect(
    labels.every((l) => l !== undefined),
    `all ${categories.length} labels drawn; the canvas (${m.w}px) draws ${JSON.stringify(m.texts.map((t) => t.text))}`,
  ).toBe(true);
  expectInsideAndApart(m, labels as Rect[]);
  return labels as Array<Rect & { text: string }>;
}

/** Registers a user, creates a dashboard of one Output chart per spec (one source and pipeline each), lays them out in
 *  two columns and opens it. Returns each chart's card by its `t`. */
export async function openDashboard(
  page: Page,
  request: Parameters<typeof registerUser>[0],
  prefix: string,
  theme: "light" | "dark",
  viewport: { width: number; height: number },
  charts: ChartSpec[],
) {
  await page.setViewportSize(viewport);
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t as string), theme);
  const cred = await registerUser(request, { prefix, displayName: "HEL-1566", logEmail: false });
  await loginThenIsolate(page, cred);
  const dash = await postJson<{ id: string }>(
    request,
    "/api/dashboards",
    { name: "Defaults" },
    201,
  );
  const panels: Array<{ title: string; type: string; config: object }> = [];
  for (const c of charts) {
    const grouped = c.rows.some((r) => r.length === 3);
    const columns = [
      { name: "label", type: c.time ? "timestamp" : "string" },
      { name: "p95_ms", type: "integer" },
      ...(grouped ? [{ name: "dir", type: "string" }] : []),
    ];
    const s = await postJson<{ id: string }>(
      request,
      "/api/data-sources",
      { name: c.t, type: "static", columns, rows: c.rows },
      201,
    );
    const p = await postJson<{ id: string }>(
      request,
      "/api/pipelines",
      { name: c.t, roots: [{ sourceId: s.id }] },
      201,
    );
    const config = {
      aggregation: null,
      fieldMapping: { xAxis: "label", yAxis: "p95_ms", ...(grouped ? { series: "dir" } : {}) },
      ...c.config,
    };
    const o = await postJson<{ id: string }>(
      request,
      `/api/pipelines/${p.id}/outputs`,
      { kind: "chart", name: c.t, config },
      201,
    );
    await request.post(`/api/pipelines/${p.id}/run`, { data: {}, headers: CSRF });
    panels.push({ title: `P ${c.t}`, type: "output", config: { outputId: o.id } });
  }
  const batch = await postJson<{ panels: Array<{ id: string }> }>(
    request,
    "/api/panels/batch",
    { dashboardId: dash.id, panels },
    201,
  );
  for (const [i, c] of charts.entries()) {
    if (!c.stored) continue;
    const res = await request.patch(`/api/panels/${batch.panels[i].id}`, {
      data: {
        appearance: {
          background: "transparent",
          color: "inherit",
          transparency: 0,
          chart: c.stored,
        },
      },
      headers: CSRF,
    });
    expect(res.status()).toBe(200);
  }
  const at = (w: number) =>
    batch.panels.map((p, i) => ({
      panelId: p.id,
      x: (i % 2) * w,
      y: Math.floor(i / 2) * 9,
      w,
      h: charts[i].h,
    }));
  const lay = await request.patch(`/api/dashboards/${dash.id}`, {
    data: { layout: { lg: at(6), md: at(5), sm: at(3), xs: at(1) } },
    headers: CSRF,
  });
  expect(lay.status()).toBe(200);
  await page.goto(`/dashboards/${dash.id}`);
  const cards: Record<string, Locator> = {};
  for (const c of charts) {
    const card = page.locator("article", { hasText: `P ${c.t}` }).first();
    await card.scrollIntoViewIfNeeded();
    await card.locator("canvas").first().waitFor();
    cards[c.t] = card;
  }
  return cards;
}
