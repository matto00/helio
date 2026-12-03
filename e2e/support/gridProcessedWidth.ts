import { expect, type Page } from "@playwright/test";

import { settleTransitions } from "./settleTransitions";

/**
 * HEL-1413 / HEL-1418 — wait until the desktop grid has PROCESSED a given container width.
 *
 * After a live `setViewportSize` the `.panel-grid` CSS box follows the viewport at once, but React
 * Grid Layout only receives the new width after a ResizeObserver -> rAF -> setWidth chain that needs
 * rendering opportunities, so under load items still sit at the previous breakpoint's geometry while
 * the box is already correct. `DesktopPanelGrid` therefore reports the width RGL last processed
 * (`onWidthChange`) as the observability-only `--panel-grid-processed-width` custom property, and
 * this helper gates on THAT, never on the CSS box width.
 *
 * Expected width: the caller passes the grid CONTAINER width it expects, never read from the DOM.
 * `containerWidthForViewport` derives it from a viewport width (container = viewport - 352 above the phone
 * breakpoint: the 56px rail, the 248px default context list and 48px of page padding; viewport - 40 at the phone
 * shell; see the header of the hel1023-breakpoint-layout-derivation specs (repeated in each part), which instead lists its containers
 * explicitly). A user who resized or collapsed the list changes the first number.
 *
 * Below 768 (`panelGridConfig.breakpoints.sm`) the phone stack replaces RGL, and it swaps in only
 * once the same chain delivers the width, so the wait is for the desktop grid to be gone instead.
 */
const PHONE_STACK_BELOW = 768;

/** The grid container width the app produces for a viewport width (rail + default-width context list open above
 *  the 768px phone shell). */
export function containerWidthForViewport(viewportWidth: number): number {
  return viewportWidth > 768 ? viewportWidth - 352 : viewportWidth - 40;
}

export interface WaitForGridWidthOptions {
  /** Skip the trailing wait for the item transitions the width commit starts. Default: wait. */
  skipSettle?: boolean;
  timeoutMs?: number;
}

export async function waitForGridWidth(
  page: Page,
  containerWidth: number,
  { skipSettle = false, timeoutMs = 15_000 }: WaitForGridWidthOptions = {},
): Promise<void> {
  if (containerWidth < PHONE_STACK_BELOW) {
    await expect(page.locator(".panel-grid")).toHaveCount(0, { timeout: timeoutMs });
    return;
  }
  let lastObserved = "<never read>";
  try {
    await expect
      .poll(
        async () => {
          lastObserved = await page
            .locator(".panel-grid")
            .evaluate(
              (el) => el.style.getPropertyValue("--panel-grid-processed-width"),
              undefined,
              {
                timeout: 2_000,
              },
            )
            .catch(() => "<no .panel-grid>");
          return lastObserved;
        },
        { timeout: timeoutMs },
      )
      .toBe(`${containerWidth}px`);
  } catch (error) {
    throw new Error(
      `grid never processed ${containerWidth}px (last --panel-grid-processed-width: ${lastObserved})`,
      { cause: error },
    );
  }
  if (!skipSettle) await settleTransitions(page, 5_000);
}
