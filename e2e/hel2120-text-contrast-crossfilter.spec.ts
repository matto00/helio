import { expect, test, type Page } from "@playwright/test";
import { attachApiRequestCounter } from "./support/apiRequestCounter";
import { clickPieChart } from "./support/hel588-cross-filter-panels";
import { NONE, loginFor, openBoard, seedBoard } from "./support/hel2029-backgrounds";
import {
  cellGroups,
  checkRegion,
  colorOf,
  crossFilterRegion,
  expectCanvas,
  expectNoPlate,
  isDefault,
  patchAppearance,
  resolveColor,
  shot,
  type Theme,
} from "./support/hel2120-text-contrast";

// HEL-2120 (desktop, 1280 px): the cross-filter indicator (an accent wash over an opaque `--app-bg` plate, with text,
// value and a Clear button) must keep 4.5:1 on every custom dashboard background. It lives in its own file because its
// real interaction (a pie board, a pie-slice click, Inspect, "Filter by day = ...") costs about 30 s per test. Only group A
// (the baseline and the strongest cells) is asserted; the grid-colour cells are covered for the other surfaces and by the
// shared selector list.

test.setTimeout(240_000);

const THEMES: Theme[] = ["light", "dark"];
const CSRF = { "X-Helio-Requested-With": "1" };

/** The real interaction that activates the cross-filter. The filter lives in the panels slice, so it is re-activated
 *  after every reload. The click lands on an animated chart, so a missed click is retried (bounded) rather than failing. */
async function activateCrossFilter(page: Page, theme: Theme, dashboardId: string) {
  await openBoard(page, theme, 1280, dashboardId);
  const card = page.locator(".panel-grid-card", {
    has: page.getByRole("heading", { name: "hel2029 chart" }),
  });
  await card.scrollIntoViewIfNeeded();
  await expect(card.locator(".chart-panel__canvas canvas").first()).toBeVisible();
  await page.waitForTimeout(1500);
  const dialog = page.getByRole("dialog", { name: "Inspect hel2029 chart" });
  await expect(async () => {
    await clickPieChart(card, page);
    await expect(dialog).toBeVisible({ timeout: 2_000 });
  }).toPass({ timeout: 20_000 });
  await dialog.getByRole("button", { name: /^Filter by day = / }).click();
  await expect(dialog).toBeHidden();
}

async function makeChartAPie(page: Page, dashboardId: string) {
  const panels = (await (
    await page.request.get(`/api/dashboards/${dashboardId}/panels`)
  ).json()) as {
    items: { id: string; title: string }[];
  };
  const chart = panels.items.find((p) => p.title === "hel2029 chart")!;
  const patched = await page.request.patch(`/api/panels/${chart.id}`, {
    data: {
      appearance: {
        background: "transparent",
        color: "inherit",
        transparency: 0,
        chart: {
          seriesColors: [],
          legend: { show: true, position: "top" },
          tooltip: { enabled: true },
          axisLabels: { x: { show: true }, y: { show: true } },
          chartType: "pie",
        },
      },
    },
    headers: CSRF,
  });
  expect(patched.status(), await patched.text()).toBe(200);
}

for (const theme of THEMES) {
  for (const [index, cells] of cellGroups(theme, false).entries()) {
    test(`cross-filter indicator contrast: ${theme}, group ${index}`, async ({ page, request }) => {
      const counter = attachApiRequestCounter(page);
      await loginFor(page, request, `xf-${theme}-${index}`);
      const board = await seedBoard(page.request, NONE, `xf-${theme}-${index}`);
      await makeChartAPie(page, board.dashboardId);
      for (const cell of cells) {
        await patchAppearance(page, board.dashboardId, cell.appearance);
        await activateCrossFilter(page, theme, board.dashboardId);
        await expectCanvas(page, cell);
        const indicator = page.locator(".cross-filter-indicator");
        await expect(indicator, cell.name).toBeVisible();
        await page.waitForTimeout(400);
        const texts = {
          text: await colorOf(indicator.locator(".cross-filter-indicator__text")),
          value: await colorOf(indicator.locator(".cross-filter-indicator__value")),
          clear: await colorOf(indicator.getByRole("button", { name: "Clear cross-filter" })),
        };
        await checkRegion(page, {
          surface: "cross-filter",
          cell,
          theme,
          clip: await crossFilterRegion(page, indicator),
          texts,
          minPixels: 1000,
        });
        if (isDefault(cell)) {
          await expectNoPlate(
            indicator,
            "cross-filter default",
            await resolveColor(indicator, "--app-accent-dim"),
          );
        }
        await shot(page, `cross-filter-${cell.name}-${theme}`);
      }
      await counter.settle();
      console.log(`HEL2120 requests cross-filter ${theme} g${index}: ${counter.describe()}`);
      expect(counter.report().count429, "no 429").toBe(0);
    });
  }
}
