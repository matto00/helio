import { expect, type Locator, type Page } from "@playwright/test";

// HEL-2043 (skeptic-final-3, CR2): the command palette ALWAYS adds its own row `Ask the assistant: "<query>"`, which contains the
// query text, so an assertion on "an option named like the query" matches even for a name nobody made. These helpers match an
// Output's OWN row only: an option whose text holds the name and that is not the assistant row.
export const outputRows = (page: Page, name: string | RegExp): Locator =>
  page.getByRole("option").filter({ hasNotText: "Ask the assistant" }).filter({ hasText: name });

export async function searchPalette(page: Page, text: string): Promise<void> {
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
  await expect
    .poll(
      async () => {
        await page.keyboard.press("Control+k");
        return page.locator(".command-palette[open]").count();
      },
      { timeout: 10_000 },
    )
    .toBeGreaterThan(0);
  await page.fill('input[aria-label="Search commands"]', text);
  // The assistant row proves the query reached the list; the results behind it are debounced, so let them settle before an
  // absence is claimed (an absence asserted before the list rendered would pass for any list).
  await expect(page.getByRole("option").filter({ hasText: "Ask the assistant" })).toBeVisible();
  await page.waitForTimeout(800);
}

export async function closePalette(page: Page): Promise<void> {
  await page.keyboard.press("Escape");
  await expect(page.locator(".command-palette[open]")).toHaveCount(0);
}
