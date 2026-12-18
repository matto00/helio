import { expect, type Page, type TestInfo } from "@playwright/test";
import { LIVE_STACK_ITEMS, waitForPanelStack } from "../support/panelGridReady";
import { measurement, type Orientation } from "./hel450-support";

// HEL-450 handoff section 6 item 5 (sizing), measured from the rendered page. The numbers are returned and recorded;
// assertSizing turns the ones with a numeric contract into assertions.

const COMMON_TITLES = [
  "Output table",
  "Output metric",
  "Output chart",
  "Plain text",
  "Long markdown",
  "Image",
  "Divider",
  "Form",
] as const;

/** What renders. The phone stack draws a stored group's members as ordinary cards and no group card (PanelGrid.tsx,
 *  HEL-2028). It is the stack in BOTH orientations on a Pixel 7: the grid/stack choice is made on the grid container's
 *  width (`width < breakpoints.sm`), and at 915px the rail and context list leave 611px (measured, results.md). */
export function titlesFor(_o?: Orientation): string[] {
  return [...COMMON_TITLES, "Group member one", "Group member two"];
}

export async function openDashboard(
  page: Page,
  dashboardId: string,
  o: Orientation,
): Promise<void> {
  await page.goto(`/dashboards/${dashboardId}`);
  await waitForPanelStack(page, titlesFor(o).length, { timeout: 30_000 });
  // The table, chart and markdown bodies load lazily after their card: wait for the table's own scroller.
  await expect(page.locator(".ui-data-grid").first()).toBeVisible({ timeout: 30_000 });
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
  await page.waitForTimeout(1200);
}

export interface Sizing {
  orientation: Orientation;
  present: Record<string, boolean>;
  doc: {
    scrollWidth: number;
    clientWidth: number;
    bodyScrollWidth: number;
    bodyClientWidth: number;
  };
  appContent: { scrollWidth: number; clientWidth: number };
  tableScrollers: { cls: string; scrollWidth: number; clientWidth: number }[];
  markdownNested: { cls: string; scrollHeight: number; clientHeight: number }[];
  markdownItemHeight: number;
  viewportHeight: number;
  metric: { itemHeight: number; bodyHeight: number; contentHeight: number; ratio: number } | null;
  chart: { canvasWidth: number; canvasHeight: number; aspect: number } | null;
}

export async function measureSizing(page: Page, o: Orientation): Promise<Sizing> {
  const items = LIVE_STACK_ITEMS;
  const raw = await page.evaluate(
    ({ items, titles }) => {
      const all = Array.from(document.querySelectorAll<HTMLElement>(items));
      const exact = (el: HTMLElement, t: string) =>
        Array.from(el.querySelectorAll("h1,h2,h3,h4,[class*='title']")).some(
          (h) => h.textContent?.trim() === t,
        );
      const byTitle = (t: string) =>
        t === "Divider"
          ? (all.find((el) => /divider/.test(el.className)) ?? null)
          : (all.find((el) => exact(el, t)) ??
            all.find((el) => (el.textContent ?? "").startsWith(t)) ??
            null);
      const present: Record<string, boolean> = {};
      for (const t of titles) present[t] = byTitle(t) !== null;
      const describe = (el: Element) =>
        `${el.tagName.toLowerCase()}.${String((el as HTMLElement).className).replace(/\s+/g, ".")}`;
      const scrollX = (root: HTMLElement) =>
        [root, ...Array.from(root.querySelectorAll<HTMLElement>("*"))]
          .filter((el) => /(auto|scroll)/.test(getComputedStyle(el).overflowX))
          .map((el) => ({
            cls: describe(el),
            scrollWidth: el.scrollWidth,
            clientWidth: el.clientWidth,
          }));
      const nestedY = (root: HTMLElement) =>
        [root, ...Array.from(root.querySelectorAll<HTMLElement>("*"))]
          .filter(
            (el) =>
              /(auto|scroll)/.test(getComputedStyle(el).overflowY) &&
              el.scrollHeight > el.clientHeight + 1,
          )
          .map((el) => ({
            cls: describe(el),
            scrollHeight: el.scrollHeight,
            clientHeight: el.clientHeight,
          }));
      const table = byTitle("Output table");
      const md = byTitle("Long markdown");
      const metric = byTitle("Output metric");
      const chart = byTitle("Output chart");
      const app = document.querySelector<HTMLElement>(".app-content");
      let metricOut = null as null | {
        itemHeight: number;
        bodyHeight: number;
        contentHeight: number;
        ratio: number;
      };
      if (metric) {
        const body = metric.querySelector<HTMLElement>(".panel-content") ?? metric;
        const leaves = Array.from(body.querySelectorAll<HTMLElement>("*")).filter(
          (el) => el.children.length === 0 && el.getBoundingClientRect().height > 0,
        );
        const top = Math.min(...leaves.map((el) => el.getBoundingClientRect().top));
        const bottom = Math.max(...leaves.map((el) => el.getBoundingClientRect().bottom));
        const bodyHeight = body.getBoundingClientRect().height;
        const contentHeight = leaves.length ? bottom - top : 0;
        metricOut = {
          itemHeight: metric.getBoundingClientRect().height,
          bodyHeight,
          contentHeight,
          ratio: bodyHeight > 0 ? contentHeight / bodyHeight : 0,
        };
      }
      // The largest drawing surface in the card (a small icon svg is not the chart).
      const surfaces = Array.from(chart?.querySelectorAll<HTMLElement>("canvas, svg") ?? []);
      const area = (el: HTMLElement) => {
        const b = el.getBoundingClientRect();
        return b.width * b.height;
      };
      const canvas = surfaces.sort((a, b) => area(b) - area(a))[0] ?? null;
      const cr = canvas?.getBoundingClientRect();
      return {
        present,
        doc: {
          scrollWidth: document.documentElement.scrollWidth,
          clientWidth: document.documentElement.clientWidth,
          bodyScrollWidth: document.body.scrollWidth,
          bodyClientWidth: document.body.clientWidth,
        },
        appContent: { scrollWidth: app?.scrollWidth ?? -1, clientWidth: app?.clientWidth ?? -1 },
        tableScrollers: table ? scrollX(table) : [],
        markdownNested: md ? nestedY(md) : [],
        markdownItemHeight: md ? md.getBoundingClientRect().height : 0,
        viewportHeight: window.innerHeight,
        metric: metricOut,
        chart: cr
          ? {
              canvasWidth: cr.width,
              canvasHeight: cr.height,
              aspect: cr.height > 0 ? cr.width / cr.height : 0,
            }
          : null,
      };
    },
    { items, titles: titlesFor(o) },
  );
  return { orientation: o, ...raw };
}

/** Records the numbers, then asserts the ones with a numeric contract (a failure here is a defect, never softened). */
export async function assertSizing(
  page: Page,
  info: TestInfo,
  o: Orientation,
  label: string,
): Promise<Sizing> {
  const s = await measureSizing(page, o);
  measurement(info, `sizing-${label}`, s);
  for (const t of titlesFor(o)) expect(s.present[t], `panel "${t}" renders (${label})`).toBe(true);
  expect(s.doc.scrollWidth, `document never scrolls sideways (${label})`).toBeLessThanOrEqual(
    s.doc.clientWidth,
  );
  expect(
    s.appContent.scrollWidth,
    `.app-content never scrolls sideways (${label})`,
  ).toBeLessThanOrEqual(s.appContent.clientWidth);
  const sideways = s.tableScrollers.filter((e) => e.scrollWidth > e.clientWidth);
  expect(
    sideways.length,
    `the table scrolls sideways inside its own panel (${label})`,
  ).toBeGreaterThan(0);
  expect(s.markdownNested, `markdown flows without a nested scrollbar (${label})`).toEqual([]);
  return s;
}
