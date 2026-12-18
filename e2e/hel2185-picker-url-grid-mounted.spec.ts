import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { AUTH, path, seedDashboards } from "./support/hel2185-picker-url";

// HEL-2185 -- visiting bare /dashboards while a dashboard is selected is redirected to /dashboards/<id>. The panel grid must
// survive that redirect: the page must never replace a card the user (or a spec iterating cards) already holds. An init
// script counts every distinct `.panel-grid-card` element the document ever contains; one dashboard of one panel is
// shown throughout, so more than one element means the grid was torn down and rebuilt.

test("the grid is not remounted by the bare-to-id redirect", async ({ page, request }) => {
  test.setTimeout(90_000);
  await page.setViewportSize({ width: 1440, height: 900 });
  await registerAndLogin(page, request, { ...AUTH, label: "mounted" });
  const ids = await seedDashboards(request, ["Pick A"]);
  await page.addInitScript(() => {
    const seen = new WeakSet<Element>();
    const state = window as unknown as { __cardElements: number };
    state.__cardElements = 0;
    new MutationObserver(() => {
      for (const card of document.querySelectorAll(".panel-grid-card")) {
        if (!seen.has(card)) {
          seen.add(card);
          state.__cardElements += 1;
        }
      }
    }).observe(document, { childList: true, subtree: true });
  });
  await page.goto("/dashboards");
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
  await expect(page.getByText("Pick A body", { exact: true })).toBeVisible();
  await page.waitForTimeout(1500); // a late remount (panel refetch after the swap) would have happened by now
  const elements = await page.evaluate(
    () => (window as unknown as { __cardElements: number }).__cardElements,
  );
  expect(elements).toBe(1);
});
