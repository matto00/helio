import { expect, type Page } from "@playwright/test";
import { clickRowMenuItem, selectRow, spineRows } from "../pipelineSpine";
import { settleTransitions } from "../settleTransitions";
import { type Theme, type Viewport } from "./base";

export const DRAFT_TEXT = "Draft · unsaved changes";
export const sheet = (page: Page) => page.getByRole("dialog", { name: "Step editor" });
export const titles = (page: Page) =>
  spineRows(page).locator(".spine-row__title").allTextContents();

export async function setTheme(page: Page, theme: Theme): Promise<void> {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
}

/** Opens the pipeline and waits until step 1 shows its saved row count (the page has settled), in the given theme. */
export async function openPipeline(page: Page, pipelineId: string, theme: Theme): Promise<void> {
  await setTheme(page, theme);
  await page.goto(`/pipelines/${pipelineId}`);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await expect(page.getByRole("button", { name: /^Step 1: Filter rows, 14 rows/ })).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
}

export async function closeSheet(page: Page): Promise<void> {
  const s = sheet(page);
  if (await s.isVisible()) {
    await s.getByRole("button", { name: "Close" }).first().click();
    await expect(s).toBeHidden();
  }
}

/** Opens a draft by editing step 1's filter threshold, the way HEL-1631's own specs do. */
export async function openDraft(page: Page, viewport: Viewport): Promise<void> {
  if (viewport === "phone") {
    await page.getByRole("button", { name: /^Step 1:/ }).click();
    await expect(sheet(page)).toBeVisible();
    await settleTransitions(page);
    await sheet(page)
      .locator(".pipeline-detail-page__filter-condition-row input")
      .last()
      .fill("300");
    await closeSheet(page);
  } else {
    await selectRow(page, 0);
    await page.locator(".pipeline-detail-page__filter-condition-row input").last().fill("300");
  }
  await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
}

export async function pickStep(page: Page, kind: string): Promise<void> {
  const option = page.locator(`#step-palette-option-${kind}`);
  await expect(option).toBeVisible();
  await option.click();
  await expect(option).toBeHidden();
}

/** Opens step `index`'s quiet menu (the desktop row menu, or the phone sheet's "Step actions") and clicks an item. */
export async function stepMenu(
  page: Page,
  viewport: Viewport,
  index: number,
  item: string | RegExp,
): Promise<void> {
  if (viewport === "desktop") {
    await clickRowMenuItem(page, index, item);
    return;
  }
  await spineRows(page).nth(index).locator(".spine-row__select").click();
  await expect(sheet(page)).toBeVisible();
  await settleTransitions(page);
  await sheet(page)
    .getByRole("button", { name: /^Step actions for / })
    .click();
  await page.getByRole("menuitem", { name: item }).click();
}
