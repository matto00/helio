import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import {
  NONE,
  contrast,
  loginFor,
  openBoard,
  parseCssColor,
  seedBoard,
} from "./support/hel2029-backgrounds";

// HEL-2029 (final gate round 2): the kind picker's selected segment inside the appearance popover. The popover is an
// `--app-surface-strong` interior, so DESIGN.md section 3's HEL-866 state-rung rule gives the selected state
// `--app-surface-soft` alone. The shared SegmentedRadioGroup paints its sliding indicator `--app-surface-raised`, which on
// that backdrop is 1.00:1 (light) and about 1.03:1, darker than the popover (dark): the selected kind could not be seen.
// Measured from the rendered computed colours of the indicator and of the first opaque ancestor behind it.

test.setTimeout(120_000);

// Measured: the broken pairing (raised on strong) is 1.00:1 light and 1.04:1 dark; the prescribed one (soft on strong) is
// 1.18:1 light and 1.17:1 dark. 1.1 separates them with margin on both sides.
const MIN_INDICATOR_RATIO = 1.1;

for (const theme of ["light", "dark"] as const) {
  test(`kind picker: the selected segment is visible on the popover: ${theme} 1280px`, async ({
    page,
    request,
  }) => {
    await loginFor(page, request, `indicator-${theme}`);
    const board = await seedBoard(request, NONE, `indicator-${theme}`);
    await openBoard(page, theme, 1280, board.dashboardId);
    await page.getByRole("button", { name: "Customize dashboard appearance" }).click();
    const picker = page.getByRole("radiogroup", { name: "Dashboard background kind" });
    await expect(picker).toBeVisible();
    await page.waitForTimeout(400); // the indicator slides into place
    const colors = await picker.evaluate((group) => {
      const indicator = group.querySelector(".ui-segmented__indicator") as HTMLElement;
      const paint = (el: Element) => getComputedStyle(el).backgroundColor;
      const transparent = (value: string) =>
        value === "rgba(0, 0, 0, 0)" || value === "transparent";
      let behind: Element | null = group;
      while (behind !== null && transparent(paint(behind))) behind = behind.parentElement;
      return {
        indicator: paint(indicator),
        backdrop: behind === null ? "none" : paint(behind),
        backdropClass: behind === null ? "none" : behind.className,
      };
    });
    const ratio = contrast(parseCssColor(colors.indicator), parseCssColor(colors.backdrop));
    console.log(`HEL2029-INDICATOR ${JSON.stringify({ theme, ...colors, ratio })}`);
    await page.screenshot({ path: evidencePath("HEL-2029", `editor-kind-indicator-${theme}.png`) });
    expect(ratio, "the selected segment against the popover it sits on").toBeGreaterThanOrEqual(
      MIN_INDICATOR_RATIO,
    );
  });
}
