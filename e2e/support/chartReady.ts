import { expect, type Locator, type Page } from "@playwright/test";

/**
 * Waits for a chart in its real steps, so a slow first load cannot use up the time allowed for drawing: the grid's
 * cards exist before the panel has its rows, and the chart's code is first requested after that. A step that never
 * finishes fails under its own name.
 *
 * `.suspense-fallback--panel` comes from `frontend/src/shared/ui/SuspenseFallback.tsx` (`PanelSuspenseFallback`);
 * `ChartRenderer.tsx` shows it until the chart's code has loaded. If that class is renamed, step 2 passes at once.
 */
export async function waitForChartCanvas(scope: Page | Locator): Promise<void> {
  const holder = scope.locator(".chart-panel__canvas");
  await expect(holder.first(), "chart step 1: the panel's data has arrived").toBeAttached({
    timeout: 15_000,
  });
  await expect(
    holder.first().locator(".suspense-fallback--panel"),
    "chart step 2: the chart's code has loaded",
  ).toHaveCount(0, { timeout: 15_000 });
  await expect(holder.locator("canvas").first(), "chart step 3: the canvas is drawn").toBeVisible();
}
