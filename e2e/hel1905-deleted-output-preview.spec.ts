import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { selectRow } from "./support/pipelineSpine";
import {
  AUTH,
  DRAFT_TEXT,
  outputSheet,
  post,
  sheetReady,
} from "./support/hel1733-draft-outputs-shapes";

// HEL-1905: the live Output column never shows an Output the draft deleted, at the next render and after a refused Save and
// run. Every read is ONE-SHOT (evaluate / allTextContents, no auto-retrying expect): the defect is a lag of about 1.7 s
// that a retrying assertion would wait out, passing on main.

async function seed(page: Page) {
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel1905-src",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "amount", type: "integer" },
    ],
    rows: [
      ["2026-09-10", 1],
      ["2026-09-11", 2],
    ],
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel1905-pipe",
    roots: [{ sourceId: source.id }],
  });
  const step = await post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/steps`, {
    type: "filter",
    config: { combinator: "and", conditions: [{ field: "amount", operator: ">=", value: "0" }] },
  });
  const out = (name: string, kind: string, config: unknown = {}) =>
    post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/outputs`, {
      kind,
      name,
      nodeStepId: step.id,
      config,
    });
  await out("Revenue", "table");
  const costs = await out("Costs", "table");
  await out("Weekly summary", "insight", { prompt: "Summarise", reads: { outputs: [costs.id] } });
  return pipeline.id;
}

const column = (page: Page) => page.getByRole("region", { name: "Live Output" }).first();

/** One-shot: the picker's current text and the option texts, taken now. */
async function shownNow(page: Page) {
  const picker = await column(page)
    .getByRole("combobox", { name: "Displayed Output" })
    .evaluate((el) => el.textContent?.trim() ?? "");
  await column(page).getByRole("combobox", { name: "Displayed Output" }).click();
  const options = await page.getByRole("option").allTextContents();
  await page.keyboard.press("Escape");
  return { picker, options };
}

for (const theme of ["light", "dark"] as const) {
  test(`a refused save never brings the deleted Output back into the live column, ${theme}`, async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, {
      ...AUTH,
      prefix: "hel1905",
      label: `deleted-${theme}`,
    });
    const pipelineId = await seed(page);
    await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
    await page.goto(`/pipelines/${pipelineId}`);
    await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
    await expect(page.getByRole("button", { name: "Open Revenue output" })).toBeVisible();
    await selectRow(page, 0);
    await page.locator(".pipeline-detail-page__filter-condition-row input").last().fill("1");
    await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();

    await page.getByRole("button", { name: "Open Weekly summary output" }).click();
    let sheet = outputSheet(page);
    await sheetReady(page);
    await sheet.getByRole("checkbox", { name: /Costs/ }).uncheck();
    await sheet.getByRole("checkbox", { name: /Revenue/ }).check();
    await sheet.getByRole("button", { name: "Save", exact: true }).click();
    await expect(sheet).toBeHidden();
    await expect(column(page).getByRole("combobox", { name: "Displayed Output" })).toHaveText(
      "Revenue",
    );
    await page.getByRole("button", { name: "Open Revenue output" }).click();
    sheet = outputSheet(page);
    await sheetReady(page);
    await sheet.getByRole("button", { name: "Delete", exact: true }).click();
    await sheet.getByRole("button", { name: /^Confirm delete/ }).click();
    await expect(sheet).toBeHidden();

    // Right after the delete confirms (no wait): the deleted Output is not in the column.
    const afterDelete = await shownNow(page);
    expect(afterDelete.picker).not.toBe("Revenue");
    expect(afterDelete.options).not.toContain("Revenue");

    // Save and run is refused (the insight reads the deleted Output): still not in the column, right after the alert.
    await page.getByRole("button", { name: "Save and run" }).click();
    await page
      .getByRole("alert")
      .filter({ hasText: "Couldn't save" })
      .waitFor({ state: "visible" });
    const afterAlert = await shownNow(page);
    expect(afterAlert.picker).not.toBe("Revenue");
    expect(afterAlert.options).not.toContain("Revenue");
    expect(afterAlert.options).toEqual(["Costs", "Weekly summary"]);
  });
}
