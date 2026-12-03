import { expect, type Page } from "@playwright/test";

// HEL-1774: a hidden (`.sr-only`, `position: absolute`) element inside a modal's scrolling body must not stretch the
// dialog's own scroll extent. Absolute children with no positioned ancestor inside `.ui-modal__body` resolve to the
// fixed dialog, so they escape the body's clip. Everything here is measured geometry: the content bottom is taken from
// the in-flow inner column and the body's last in-flow child, never a max over every descendant (that would include
// the absolutely positioned escapees). The spec has two kinds of case per modal:
//  - NATURAL: the modal as shipped. Green in the red run means GUARD (that modal has no escapee today), not a
//    discriminator.
//  - INJECTED: the body is made to overflow (an in-flow spacer of 2x the body's clientHeight) and one `.sr-only`
//    span is appended as the body's LAST child, body scrolled to the top. This is the discriminator for the shared
//    rule: it is red on unfixed CSS for every modal whose body can scroll,
//    except the two GUARD-only palettes (step-palette, command-palette), whose flex-column body absorbs the spacer.

const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1774", displayName: "HEL-1774", domain: "example.test" } as const;
export const OUTPUT_NAME = "hel1774 chart";
export const PANEL_TITLE = "hel1774 chart panel";
export const EPS = 2;

export type Theme = "light" | "dark";

async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export interface Seed {
  pipelineId: string;
  dashboardId: string;
  stepId: string;
}

export async function seed(page: Page): Promise<Seed> {
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel1774-src",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "duration_s", type: "integer" },
    ],
    rows: Array.from({ length: 8 }, (_, i) => [
      `2026-09-${String(i + 10).padStart(2, "0")}`,
      260 + i * 7,
    ]),
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel1774-pipe",
    roots: [{ sourceId: source.id }],
  });
  const sort = await post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/steps`, {
    type: "sort",
    config: { sortBy: [{ field: "date", direction: "asc" }] },
  });
  const output = await post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: OUTPUT_NAME,
    nodeStepId: sort.id,
    config: { chartType: "line", fieldMapping: { xAxis: "date", yAxis: "duration_s" } },
  });
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  const dashboard = await post<{ id: string }>(page, "/api/dashboards", { name: "hel1774-board" });
  await post(page, "/api/panels", {
    dashboardId: dashboard.id,
    title: "hel1774 total",
    type: "text",
  });
  await post(page, "/api/panels", {
    dashboardId: dashboard.id,
    title: PANEL_TITLE,
    type: "output",
    config: { outputId: output.id },
  });
  return { pipelineId: pipeline.id, dashboardId: dashboard.id, stepId: sort.id };
}

export async function gotoThemed(page: Page, path: string, theme: Theme): Promise<void> {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(path);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await page.evaluate(() => document.fonts.ready);
}
