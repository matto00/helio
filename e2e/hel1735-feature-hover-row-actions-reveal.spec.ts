import { expect, test, type Locator, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { CSRF, THEMES } from "./support/hel1582Phone";
import { realTap } from "./support/hel1668";
import { setUserTierForTest } from "./support/historySeed";
import { noAnimations, seed, open } from "./support/hel1735-feature-hover";

// HEL-1735: feature controls (outside shared/ and the pipeline page) keep no sticky hover fill after a touch tap, and
// desktop hover is unchanged.
//
// Touch: a touch context (`isMobile`/`hasTouch`, so `(hover: hover)` is false), a real tap (touch events, then the compat
// mouse move that leaves the finger's element in :hover), a wait on a real signal (animations finished), then the control's
// computed paint must equal its rest paint. Computed styles are read, never `:hover` matching. Two contexts: P (phone
// 390x844: phone shell, no rail / context list / tab bar) and T (touch tablet 1024x768: rail, context list, tab bar).
// Desktop: the same controls hovered by a mouse (`(hover: hover)` true) must paint the values recorded from the
// pre-change CSS (DESKTOP_HOVER below), read through the HEL-1790 settle helpers.

// The one hover REVEAL left ungated (DashboardList.css `.dashboard-list__item-row:hover .popover.actions-menu`, HEL-1003)
// has one render site: the dashboards list row in the context list, which only mounts outside the phone shell (the
// Assistant conversation rows pass no `onDelete`, so they render no actions menu; the test below records that). On a
// touch tablet a tap on the row must leave
// its actions trigger painted and tappable, and a tap on the trigger must open the menu. The rule is not edited by this
// change, so the verdict is identical before and after it.
test.describe("HEL-1735 touch T: the row actions reveal keeps its touch path", () => {
  test.use({
    isMobile: true,
    hasTouch: true,
    deviceScaleFactor: 2,
    viewport: { width: 1024, height: 768 },
  });

  const reach = async (page: Page, site: string, row: Locator, button: Locator) => {
    const trigger = row.locator(".actions-menu__trigger");
    const before = await trigger.boundingBox();
    await realTap(page, button);
    await noAnimations(page);
    const box = await trigger.boundingBox();
    const clip = await row
      .locator(".popover.actions-menu")
      .evaluate((el) => `${getComputedStyle(el).clip}|${getComputedStyle(el).width}`);
    await page.touchscreen.tap(box!.x + box!.width / 2, box!.y + box!.height / 2);
    const menuOpened = await page
      .getByRole("menuitem", { name: "Delete" })
      .waitFor({ state: "visible", timeout: 5_000 })
      .then(
        () => true,
        () => false,
      );
    const verdict = `${site}: trigger before tap ${JSON.stringify(before)}, after row tap ${JSON.stringify(box)}, popover clip|width ${clip}, menu opened by tapping the trigger: ${menuOpened}`;
    console.log(`HEL-1735 reveal ${verdict}`);
    expect(menuOpened, verdict).toBe(true);
  };

  for (const theme of THEMES) {
    test(`the dashboards row reveals a tappable actions trigger on a tap (${theme})`, async ({
      page,
      request,
    }) => {
      test.setTimeout(240_000);
      await registerAndLogin(page, request, {
        prefix: "hel1735",
        displayName: "HEL-1735",
        label: `rv-${theme}`,
      });
      const userId = await currentUserId(request);
      setUserTierForTest(userId, "beta");
      const s = await seed(page, `rv${theme}`);
      const conv = await page.request.post("/api/assistant-conversations", {
        data: { title: "hel1735-conv" },
        headers: CSRF,
      });
      expect(conv.status()).toBeLessThan(300);

      await open(page, `/dashboards/${s.dashboardId}`, theme);
      const dRow = page.locator(".context-list .dashboard-list__item-row").first();
      await reach(page, "dashboard row", dRow, dRow.locator(".dashboard-list__button"));
      await page.keyboard.press("Escape");

      // design.md D3 named a second render site (the Assistant conversation rows). On the tree they render no
      // `.popover.actions-menu` at all (no `onDelete`; Rename and Pin are plain row-action buttons), so the reveal rule
      // has exactly one render site. Recorded here so a future `onDelete` there shows up as a failing probe.
      await open(page, "/chat", theme);
      const cRow = page
        .locator(".context-list .dashboard-list__item-row", { hasText: "hel1735-conv" })
        .first();
      await expect(cRow).toBeVisible();
      await realTap(page, cRow.locator(".dashboard-list__button"));
      await noAnimations(page);
      const popovers = await cRow.locator(".popover.actions-menu").count();
      const actionBoxes = await cRow
        .locator(".dashboard-list__row-action-btn")
        .evaluateAll((els) => els.map((el) => el.getBoundingClientRect().width));
      console.log(
        `HEL-1735 reveal assistant conversation row: actions-menu popovers=${popovers}, row-action button widths=${JSON.stringify(actionBoxes)}`,
      );
      expect(popovers).toBe(0);
      expect(actionBoxes.length).toBeGreaterThan(0);
      for (const width of actionBoxes) expect(width).toBeGreaterThan(16);
    });
  }
});
