import { expect, type Page } from "@playwright/test";
import { clickRowMenuItem, selectRow, spineRows } from "../pipelineSpine";
import { settleTransitions } from "../settleTransitions";
import { DRAFT_TEXT, SAVED_OUTPUT, type Theme, type Viewport } from "./base";

export const stepSheet = (page: Page) => page.getByRole("dialog", { name: "Step editor" });
export const outputCards = (page: Page) => page.locator(".spine-output-card .spine-card__name");
export const outputNames = (page: Page) => outputCards(page).allTextContents();

export async function openPipeline(page: Page, pipelineId: string, theme: Theme): Promise<void> {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(`/pipelines/${pipelineId}`);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await expect(page.getByRole("button", { name: /^Step 1: Filter rows, 14 rows/ })).toBeVisible();
  await expect(outputCards(page).first()).toHaveText(SAVED_OUTPUT);
  await page.evaluate(() => document.fonts.ready);
}

export async function closeStepSheet(page: Page): Promise<void> {
  const s = stepSheet(page);
  if (await s.isVisible()) {
    await s.getByRole("button", { name: "Close" }).first().click();
    await expect(s).toBeHidden();
  }
}

/** Opens a draft by editing step 1's filter threshold (the way HEL-1631's own specs do). */
export async function openDraft(page: Page, viewport: Viewport): Promise<void> {
  if (viewport === "phone") {
    await page.getByRole("button", { name: /^Step 1:/ }).click();
    await expect(stepSheet(page)).toBeVisible();
    await settleTransitions(page);
    await stepSheet(page)
      .locator(".pipeline-detail-page__filter-condition-row input")
      .last()
      .fill("300");
    await closeStepSheet(page);
  } else {
    await selectRow(page, 0);
    await page.locator(".pipeline-detail-page__filter-condition-row input").last().fill("300");
  }
  await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
}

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
  await expect(stepSheet(page)).toBeVisible();
  await settleTransitions(page);
  await stepSheet(page)
    .getByRole("button", { name: /^Step actions for / })
    .click();
  await page.getByRole("menuitem", { name: item }).click();
}

export const outputSheet = (page: Page) =>
  page.getByRole("dialog", { name: /^(New output|Edit )/ });

/** The sheet is ready when its column-type check is done (no "Checking column types…" hint) and Save is enabled. */
export async function sheetReady(page: Page): Promise<void> {
  const s = outputSheet(page);
  await expect(s.getByLabel("Name")).toBeVisible();
  await expect(s.getByText("Checking column types")).toHaveCount(0);
}

export async function pickOption(
  page: Page,
  label: string,
  option: string | RegExp,
): Promise<void> {
  await outputSheet(page).getByRole("combobox", { name: label }).click();
  await page.getByRole("option", { name: option }).first().click();
}

export async function createTable(page: Page, name: string): Promise<void> {
  const s = outputSheet(page);
  await sheetReady(page);
  await s.getByLabel("Name").fill(name);
  await pickOption(page, "Output kind", "Table");
  await sheetReady(page);
  await s.getByRole("button", { name: "Save", exact: true }).click();
  await expect(s).toBeHidden();
}
