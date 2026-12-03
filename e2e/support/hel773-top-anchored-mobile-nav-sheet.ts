import { expect, type Page } from "@playwright/test";

export const CSRF_HEADER = "X-Helio-Requested-With";

export const AUTH = { prefix: "hel773", displayName: "HEL-773", domain: "example.com" } as const;

/** Opens the sheet and, unless `settleMs` is 0, waits for the entrance
 *  animation (--transition-slow, ~0.28s) to finish before returning — every
 *  test that measures RESTING geometry needs this; the one test that
 *  deliberately samples mid-entrance (task 6.4/D3) passes `settleMs: 0` for
 *  its first sample. */
export async function openSheet(page: Page, triggerNameRe: RegExp, settleMs = 400) {
  const trigger = page.getByRole("button", { name: triggerNameRe });
  await trigger.click();
  await expect(page.getByRole("dialog")).toBeVisible();
  if (settleMs > 0) await page.waitForTimeout(settleMs);
  return trigger;
}
