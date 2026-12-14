import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";
import { CSRF_HEADER, registerAndLogin } from "./auth";

// HEL-2029: shared seed and measurement helpers for the dashboard-background e2e specs.

const CSRF = { [CSRF_HEADER]: "1" };

export type Rgb = [number, number, number];

export interface Appearance {
  background: string;
  gridBackground: string;
  canvas?: unknown;
}

export const NONE: Appearance = { background: "transparent", gridBackground: "transparent" };
export const THEME_BASE: Record<"light" | "dark", Rgb> = {
  light: [0xf4, 0xf2, 0xed],
  dark: [0x0f, 0x0e, 0x0d],
};
export const BODY_TEXT: Record<"light" | "dark", Rgb> = {
  light: [0x21, 0x1d, 0x19],
  dark: [0xf2, 0xef, 0xe9],
};

async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export interface Board {
  dashboardId: string;
  sourceId: string;
}

/** A dashboard with a markdown note, a table Output and a chart Output (one `success` reference line), all seeded over
 *  the API. `rows` is the table length (500 for the performance trace). */
export async function seedBoard(
  request: APIRequestContext,
  appearance: Appearance,
  label: string,
  rows = 12,
  wide = false,
): Promise<Board> {
  // `wide` adds six long text columns so the table scrolls horizontally under a pinned first column.
  const extra = wide ? ["note-a", "note-b", "note-c", "note-d", "note-e", "note-f"] : [];
  const days = Array.from({ length: rows }, (_, i) => [
    `day-${String(i).padStart(3, "0")}`,
    10 + ((i * 7) % 50),
    ...extra.map((n) => `${n} the quick brown fox ${i}`),
  ]);
  const source = await post<{ id: string }>(request, "/api/data-sources", {
    name: `hel2029 ${label}`,
    type: "static",
    columns: [
      { name: "day", type: "string" },
      { name: "value", type: "integer" },
      ...extra.map((name) => ({ name, type: "string" })),
    ],
    rows: days,
  });
  const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
    name: `hel2029 pipeline ${label}`,
    roots: [{ sourceId: source.id }],
  });
  const table = await post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: "hel2029 table",
    config: {},
  });
  const chart = await post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: "hel2029 chart",
    config: {
      chartType: "bar",
      aggregation: null,
      fieldMapping: { xAxis: "day", yAxis: "value" },
      referenceLines: [{ value: 30, label: "Target 30", tone: "success" }],
    },
  });
  const run = await request.post(`/api/pipelines/${pipeline.id}/run`, { data: {}, headers: CSRF });
  expect(run.status(), await run.text()).toBe(200);
  const dashboard = await post<{ id: string }>(request, "/api/dashboards", {
    name: `hel2029 ${label}`,
  });
  const patched = await request.patch(`/api/dashboards/${dashboard.id}`, {
    data: { appearance },
    headers: CSRF,
  });
  expect(patched.status(), await patched.text()).toBe(200);
  await post(request, "/api/panels", {
    dashboardId: dashboard.id,
    title: "hel2029 note",
    type: "markdown",
    config: { content: "Readable body text on the dashboard background." },
  });
  await post(request, "/api/panels", {
    dashboardId: dashboard.id,
    title: "hel2029 table",
    type: "output",
    config: { outputId: table.id },
  });
  await post(request, "/api/panels", {
    dashboardId: dashboard.id,
    title: "hel2029 chart",
    type: "output",
    config: { outputId: chart.id },
  });
  return { dashboardId: dashboard.id, sourceId: source.id };
}

export async function loginFor(page: Page, request: APIRequestContext, label: string) {
  await registerAndLogin(page, request, {
    prefix: "hel2029",
    label,
    displayName: "HEL2029",
    isolate: false,
  });
}

export async function openBoard(
  page: Page,
  theme: "light" | "dark",
  width: number,
  dashboardId: string,
) {
  await page.setViewportSize({ width, height: width < 600 ? 844 : 900 });
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(`/dashboards/${dashboardId}`);
  await expect(page.locator(".panel-grid-card").first()).toBeVisible({ timeout: 30_000 });
  await expect(page.locator(".panel-grid-card canvas").first()).toBeVisible({ timeout: 30_000 });
  await page.waitForTimeout(800);
}

/** Mean RGB of an in-page screenshot region (decoded in the page). */
export async function meanColor(
  page: Page,
  clip: { x: number; y: number; width: number; height: number },
): Promise<Rgb> {
  const png = (await page.screenshot({ clip })).toString("base64");
  return page.evaluate(async (b64) => {
    const img = new Image();
    img.src = `data:image/png;base64,${b64}`;
    await img.decode();
    const canvas = document.createElement("canvas");
    canvas.width = img.width;
    canvas.height = img.height;
    const ctx = canvas.getContext("2d")!;
    ctx.drawImage(img, 0, 0);
    const d = ctx.getImageData(0, 0, img.width, img.height).data;
    let r = 0;
    let g = 0;
    let b = 0;
    const n = d.length / 4;
    for (let i = 0; i < d.length; i += 4) {
      r += d[i];
      g += d[i + 1];
      b += d[i + 2];
    }
    return [r / n, g / n, b / n] as [number, number, number];
  }, png);
}

/** The pixel just inside a card's bottom-right corner (padding, no ink), as a mean over a small patch. */
export async function cardPatch(page: Page, card: Locator): Promise<Rgb> {
  await card.scrollIntoViewIfNeeded();
  const box = await card.boundingBox();
  const view = page.viewportSize();
  if (box === null || view === null) throw new Error("no card box");
  const x = Math.min(box.x + box.width - 14, view.width - 12);
  const y = Math.min(box.y + box.height - 14, view.height - 12);
  return meanColor(page, { x, y, width: 6, height: 6 });
}

export function lum([r, g, b]: Rgb): number {
  const f = (v: number) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
}

export function contrast(a: Rgb, b: Rgb): number {
  const [hi, lo] = [lum(a), lum(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

export function mix(a: Rgb, b: Rgb, t: number): Rgb {
  return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t];
}

export function hexToRgb(hex: string): Rgb {
  const n = parseInt(hex.slice(1), 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}

/** `rgb(...)`/`rgba(...)`/`color(srgb ...)` computed colours to an RGB triple. */
export function parseCssColor(value: string): Rgb {
  if (/^#[0-9a-f]{6}$/i.test(value.trim())) return hexToRgb(value.trim());
  const srgb = /color\(srgb ([\d.]+) ([\d.]+) ([\d.]+)/.exec(value);
  if (srgb) return [Number(srgb[1]) * 255, Number(srgb[2]) * 255, Number(srgb[3]) * 255];
  const m = /rgba?\(([\d.]+)[, ]+([\d.]+)[, ]+([\d.]+)/.exec(value);
  if (!m) throw new Error(`unparseable colour: ${value}`);
  return [Number(m[1]), Number(m[2]), Number(m[3])];
}

/** A tinted row's wash is at most 14% of an accent / error colour over the base: far smaller than any image- or
 *  gradient-driven change. Shared by the HEL-2083 and HEL-2103 specs. */
export const TINT_ALLOWANCE = 45;

export const MAX_DELTA = (a: Rgb, b: Rgb) => Math.max(...a.map((v, i) => Math.abs(v - b[i])));
