import { expect, type Locator, type Page } from "@playwright/test";

// HEL-2079: keyboard-only helpers for the Move to picker specs. Controls are found by role and accessible name, never by
// the data-move-* markers, so a pre-fix run fails on where focus is.

/** What holds focus right now, for a failure message: tag plus accessible-ish name. */
export async function focusedLabel(page: Page): Promise<string> {
  return page.evaluate(() => {
    const el = document.activeElement;
    if (!el || el === document.body) return "body";
    return `${el.tagName.toLowerCase()}:${el.getAttribute("aria-label") ?? el.textContent?.trim().slice(0, 40)}`;
  });
}

export async function expectNotBody(page: Page) {
  expect(await focusedLabel(page)).not.toBe("body");
}

/** Opens the picker with the keyboard only. `opener` is a plain button (a table "Move to") or an actions menu
 *  trigger, in which case the "Move to…" item is chosen with the arrow keys and Enter. */
export async function openPickerByKeyboard(page: Page, opener: Locator, viaMenu: boolean) {
  await opener.focus();
  await expect(opener).toBeFocused();
  await page.keyboard.press("Enter");
  if (!viaMenu) return;
  await expect(page.getByRole("menu")).toBeVisible();
  for (let i = 0; i < 8; i++) {
    const text = await page.evaluate(() => document.activeElement?.textContent?.trim() ?? "");
    if (text === "Move to…") break;
    await page.keyboard.press("ArrowDown");
  }
  await expect(page.getByRole("menuitem", { name: "Move to…" })).toBeFocused();
  await page.keyboard.press("Enter");
}

/** Tab forward until the focused button's name equals `name` (at most 12 presses). */
export async function tabTo(page: Page, name: string) {
  for (let i = 0; i < 12; i++) {
    const current = await page.evaluate(() => document.activeElement?.textContent?.trim() ?? "");
    if (current === name) return;
    await page.keyboard.press("Tab");
  }
  throw new Error(`Tab never reached "${name}"; focus is on ${await focusedLabel(page)}`);
}
