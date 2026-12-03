import { expect, type Locator, type Page } from "@playwright/test";

export const CSRF_HEADER = "X-Helio-Requested-With";

export const AUTH = {
  prefix: "hel588",
  displayName: "HEL-588",
  domain: "example.com",
  isolate: true,
} as const;

/** Same click-reliability rationale as hel572-chart-click-drilldown.spec.ts's
 *  own `clickPieChart` helper — a point 20% of the smaller box dimension
 *  above the canvas center, comfortably inside ECharts' default pie radius. */
export async function clickPieChart(container: Locator, page: Page) {
  const canvas = container.locator(".chart-panel__canvas canvas").first();
  await expect(canvas).toBeVisible();
  // The click below is a raw page-coordinate click, so the chart's click point must be inside the viewport.
  // The dashboard tab bar (HEL-1575) adds 48px of chrome above the panels, which pushes the second of two
  // stacked 288px panels past the 720px default viewport; `mouse.click` off-screen hits nothing.
  await canvas.scrollIntoViewIfNeeded();
  // ECharts' default pie entrance animation (~1000ms, slices grow from the
  // center outward) means the canvas element can be visible in the DOM well
  // before the pie has actually grown into the region a fixed pixel offset
  // targets — probe-confirmed root cause of this spec's own first red run on
  // the "CR3" test (clicked immediately after `page.goto`, with no other
  // awaited assertion giving the animation time to settle; the CR1/CR2 test
  // passed first try only because several prior `expect(...).toBeVisible()`
  // checks incidentally consumed enough wall-clock time). hel572-chart-
  // click-drilldown.spec.ts's own passing helper has this same latent
  // assumption; making it explicit here rather than relying on incidental
  // timing.
  await page.waitForTimeout(1200);
  const box = await canvas.boundingBox();
  if (!box) throw new Error("chart canvas has no bounding box");
  const offset = Math.min(box.width, box.height) * 0.2;
  await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2 - offset);
}
