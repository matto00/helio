import { expect, test } from "@playwright/test";
import { AUTH, CSRF, card, makeDashboard, makePanel } from "./support/hel2028Groups";
import { registerAndLogin } from "./support/auth";
import { LIVE_GRID } from "./support/panelGridReady";

// HEL-2064 -- the panel-groups specs measure `.react-grid-layout`. During the dashboard Crossfade the outgoing skeleton
// grid is mounted too (until its opacity transitionend) and precedes the live grid in the DOM, so a bare `.first()`
// matched the skeleton in CI. This test HOLDS the skeleton's fade so the race is deterministic: the bare locator must
// resolve inside `.crossfade__skeleton`, and LIVE_GRID must resolve to the live grid (the one holding the story card),
// with a real box.
//
// Ordering is what makes the hold deterministic (an init-script style at document-start is unreliable: the document
// element may not exist yet, and with no painted skeleton the fade never starts and the layer unmounts at once):
//   1. the panel list response is gated, so the dashboard stays in its loading state and the skeleton paints;
//   2. only after the skeleton grid is visible is the hold style added (a 60s transition on the leaving layer);
//   3. only then is the response released, so the fade starts under the hold style and cannot finish.
test("LIVE_GRID is the live grid, not the crossfade skeleton grid, while the skeleton is held", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 1600, height: 1000 });
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2064 live grid");
  await makePanel(request, dashboardId, "Pair", "image");
  await makePanel(request, dashboardId, "Pair", "markdown");
  try {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route(`**/api/dashboards/${dashboardId}/panels*`, async (route) => {
      await gate;
      await route.continue();
    });
    await page.goto(`/dashboards/${dashboardId}`);
    // Precondition: the skeleton is mounted and painted while loading, so the race window can open.
    await expect(page.locator(".crossfade__skeleton .react-grid-layout")).toHaveCount(1);
    await page.addStyleTag({
      content: ".crossfade__skeleton--leaving { transition-duration: 60s !important; }",
    });
    release();
    await expect(card(page)).toHaveCount(1, { timeout: 20_000 });
    // The live grid is up while the held skeleton is still mounted.
    await expect(page.locator(".crossfade__skeleton .react-grid-layout")).toHaveCount(1);
    const bare = page.locator(".react-grid-layout").first();
    expect(
      await bare.evaluate((el) => el.closest(".crossfade__skeleton") !== null),
      "the bare locator resolves to the skeleton grid (the bug)",
    ).toBe(true);
    const live = page.locator(LIVE_GRID).first();
    expect(
      await live.evaluate((el) => el.closest(".crossfade__skeleton") === null),
      "LIVE_GRID is not inside the skeleton",
    ).toBe(true);
    await expect(live.locator("article.story-card")).toHaveCount(1);
    const box = await live.boundingBox();
    expect(box, "LIVE_GRID has a box").not.toBeNull();
    expect(box!.width).toBeGreaterThan(0);
  } finally {
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});
