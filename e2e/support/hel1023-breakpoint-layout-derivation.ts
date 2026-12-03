import { waitForGridWidth } from "./gridProcessedWidth";
import { expect, type APIRequestContext, type Page } from "@playwright/test";
import { waitForPanelGrid } from "./panelGridReady";

export const CSRF_HEADER = { "X-Helio-Requested-With": "1" };
export const COLS = { lg: 12, md: 10, sm: 6, xs: 2 } as const;

export type Bp = keyof typeof COLS;
export interface Item {
  panelId: string;
  x: number;
  y: number;
  w: number;
  h: number;
}
export type Layout = Record<Bp, Item[]>;
export interface Rect {
  title: string;
  x: number;
  y: number;
  w: number;
  h: number;
}

export const windows: { width: number; bp: Bp | "stack"; container: number }[] = [
  { width: 1900, bp: "lg", container: 1548 },
  { width: 1500, bp: "md", container: 1148 },
  { width: 1200, bp: "sm", container: 848 },
  { width: 1120, bp: "sm", container: 768 },
  { width: 400, bp: "stack", container: 376 },
];

export const titles = [
  "P1 Image",
  "P2 Markdown",
  "P3 Chart",
  "P4 Markdown",
  "P5 Image",
  "P6 Markdown",
  "P7 Text",
  "P8 Divider",
];
const it = (panelId: string, x: number, y: number, w: number, h: number): Item => ({
  panelId,
  x,
  y,
  w,
  h,
});

export const AUTH = { prefix: "hel1023", displayName: "HEL-1023 e2e", logEmail: false } as const;

async function postJson<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF_HEADER });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export interface Seeded {
  dashboardId: string;
  ids: Record<"p1" | "p2" | "p3" | "p4" | "p5" | "p6" | "p7" | "p8", string>;
}

export async function seedDashboard(request: APIRequestContext): Promise<Seeded> {
  const dash = await postJson<{ id: string }>(request, "/api/dashboards", {
    name: "HEL-1023 e2e",
  });
  const source = await postJson<{ id: string }>(request, "/api/data-sources", {
    name: "HEL-1023 Source",
    type: "static",
    columns: [
      { name: "region", type: "string", required: true },
      { name: "revenue", type: "integer", required: true },
    ],
    rows: [
      ["East", 100],
      ["West", 150],
    ],
  });
  const pipeline = await postJson<{ id: string }>(request, "/api/pipelines", {
    name: "HEL-1023 Pipeline",
    roots: [{ sourceId: source.id }],
  });
  const output = await postJson<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: "HEL-1023 Chart Output",
    config: { chartType: "bar", fieldMapping: { xAxis: "region", yAxis: "revenue" } },
  });
  await postJson(request, `/api/pipelines/${pipeline.id}/run`, {});
  const panel = (title: string, type: string, config: unknown) =>
    postJson<{ id: string }>(request, "/api/panels", {
      dashboardId: dash.id,
      title,
      type,
      config,
    });
  const defs: [string, string, unknown][] = [
    ["P1 Image", "image", { imageUrl: "/favicon.svg", imageFit: "cover" }],
    ["P2 Markdown", "markdown", { content: "# Top story\nBody text body text" }],
    ["P3 Chart", "output", { outputId: output.id }],
    ["P4 Markdown", "markdown", { content: "## Second\nBody" }],
    ["P5 Image", "image", { imageUrl: "/favicon.svg", imageFit: "cover" }],
    ["P6 Markdown", "markdown", { content: "## Third\nMore body" }],
    ["P7 Text", "text", { content: "Ticker text" }],
    ["P8 Divider", "divider", { orientation: "horizontal" }],
  ];
  const created: string[] = [];
  for (const [title, type, config] of defs) created.push((await panel(title, type, config)).id);
  const [p1, p2, p3, p4, p5, p6, p7, p8] = created;
  return { dashboardId: dash.id, ids: { p1, p2, p3, p4, p5, p6, p7, p8 } };
}

export function states(ids: Seeded["ids"]): Record<string, Layout> {
  const { p1, p2, p3, p4, p5, p6, p7, p8 } = ids;
  // Reading order at lg (y, x): P1, P2 / P3, P4 / P5, P6 / P7, P8.
  const lg = [
    it(p1, 0, 0, 4, 6),
    it(p2, 4, 0, 8, 6),
    it(p3, 0, 6, 6, 5),
    it(p4, 6, 6, 6, 5),
    it(p5, 0, 11, 5, 5),
    it(p6, 5, 11, 7, 5),
    it(p7, 0, 16, 6, 3),
    it(p8, 6, 16, 6, 3),
  ];
  const lgCoords = () => lg.map((i) => ({ ...i }));
  return {
    // lg only: md/sm/xs have no layout at all.
    A_lg_only: { lg, md: [], sm: [], xs: [] },
    // md partial: only three panels authored at md, two at sm.
    B_partial: {
      lg,
      md: [it(p1, 0, 0, 4, 6), it(p2, 4, 0, 6, 6), it(p3, 0, 6, 5, 5)],
      sm: [it(p1, 0, 0, 3, 6), it(p2, 3, 0, 3, 6)],
      xs: [],
    },
    // 12-column coordinates stored under md/sm/xs (bounds-violating).
    C_lg_coords_everywhere: { lg, md: lgCoords(), sm: lgCoords(), xs: lgCoords() },
    // md saved layout overlaps.
    D_md_overlap: {
      lg,
      md: [
        it(p1, 0, 0, 5, 6),
        it(p2, 2, 0, 5, 6),
        it(p3, 0, 6, 5, 5),
        it(p4, 3, 6, 7, 5),
        it(p5, 0, 11, 5, 5),
        it(p6, 0, 12, 6, 5),
        it(p7, 5, 16, 5, 3),
        it(p8, 6, 17, 4, 3),
      ],
      sm: [],
      xs: [],
    },
    // Valid authored layout at EVERY breakpoint, with intentional empty rows and column gaps.
    V_valid_with_gaps: {
      lg: [
        it(p1, 0, 0, 4, 4),
        it(p2, 6, 0, 6, 4),
        it(p3, 1, 8, 5, 4),
        it(p4, 8, 8, 4, 4),
        it(p5, 0, 14, 4, 3),
        it(p6, 6, 14, 6, 3),
        it(p7, 0, 20, 5, 2),
        it(p8, 7, 20, 5, 2),
      ],
      md: [
        it(p1, 0, 0, 3, 4),
        it(p2, 5, 0, 5, 4),
        it(p3, 1, 8, 4, 4),
        it(p4, 7, 8, 3, 4),
        it(p5, 0, 14, 3, 3),
        it(p6, 5, 14, 5, 3),
        it(p7, 0, 20, 4, 2),
        it(p8, 6, 20, 4, 2),
      ],
      sm: [
        it(p1, 0, 0, 2, 4),
        it(p2, 3, 0, 3, 4),
        it(p3, 1, 8, 3, 4),
        it(p4, 4, 8, 2, 4),
        it(p5, 0, 14, 2, 3),
        it(p6, 3, 14, 3, 3),
        it(p7, 0, 20, 2, 2),
        it(p8, 4, 20, 2, 2),
      ],
      xs: [
        it(p1, 0, 0, 2, 4),
        it(p2, 0, 6, 2, 4),
        it(p3, 0, 12, 2, 4),
        it(p4, 0, 18, 2, 4),
        it(p5, 0, 24, 2, 4),
        it(p6, 0, 30, 2, 4),
        it(p7, 0, 36, 2, 2),
        it(p8, 0, 40, 2, 2),
      ],
    },
  };
}

async function readRects(page: Page): Promise<{ rects: Rect[]; container: Rect | null }> {
  return page.evaluate(() => {
    const rect = (el: Element, title: string) => {
      const b = el.getBoundingClientRect();
      return { title, x: b.left, y: b.top + window.scrollY, w: b.width, h: b.height };
    };
    const grid = document.querySelector(".panel-grid");
    const stack = document.querySelector(".mobile-panel-stack");
    const host = grid ?? stack;
    const sel = grid ? ".react-grid-item" : ".mobile-panel-stack__item";
    const rects = [...document.querySelectorAll(sel)].map((el) =>
      rect(
        el,
        el.querySelector(".panel-grid-card__title")?.textContent?.trim() ??
          (el.className.includes("--divider") ? "P8 Divider" : el.className),
      ),
    );
    return { rects, container: host ? rect(host, "container") : null };
  });
}

/** RGL animates items; read until two consecutive reads agree. */
export async function settledRects(page: Page, expectedCount: number, containerWidth: number) {
  await expect(page.locator(".react-grid-item, .mobile-panel-stack__item")).toHaveCount(
    expectedCount,
    { timeout: 20_000 },
  );
  // After a resize the container re-measures asynchronously; wait for the expected width.
  await expect
    .poll(async () => Math.round((await readRects(page)).container?.w ?? -1), { timeout: 15_000 })
    .toBe(containerWidth);
  // HEL-1413: the CSS box above follows the viewport at once, but RGL only receives the new width
  // later (ResizeObserver -> rAF -> setWidth), so the box poll is an assertion that the resize
  // produced the expected container, NOT the readiness gate. The gate is RGL's own processed width
  // (and the stack swap below 768), then the item transitions that commit starts.
  await waitForGridWidth(page, containerWidth);
  let prev = await readRects(page);
  for (let i = 0; i < 40; i++) {
    await page.waitForTimeout(150);
    const next = await readRects(page);
    const same = next.rects.every(
      (r, idx) =>
        Math.abs(r.x - prev.rects[idx].x) < 0.5 &&
        Math.abs(r.y - prev.rects[idx].y) < 0.5 &&
        Math.abs(r.w - prev.rects[idx].w) < 0.5 &&
        Math.abs(r.h - prev.rects[idx].h) < 0.5,
    );
    if (same) return next;
    prev = next;
  }
  throw new Error("grid never settled");
}
const loaded = new WeakMap<Page, string>();
export async function openAt(
  page: Page,
  dashboardId: string,
  width: number,
  theme: "light" | "dark",
) {
  await page.setViewportSize({ width, height: 1000 });
  const key = `${dashboardId}:${theme}`;
  if (loaded.get(page) === key) return;
  loaded.set(page, key);
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(`/dashboards/${dashboardId}`);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  // The load is always at the first (1900 px, desktop) window; wait out the skeleton's stub grid (HEL-1633).
  await waitForPanelGrid(page, 8, { timeout: 20_000 });
}
