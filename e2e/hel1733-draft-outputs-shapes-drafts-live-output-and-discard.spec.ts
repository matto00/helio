import { expect, test } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { clickRowMenuItem, selectRow, spineRows } from "./support/pipelineSpine";
import {
  AUTH,
  DRAFT_TEXT,
  SAVED_OUTPUT,
  seed,
  recordApi,
  outputNames,
  openPipeline,
  closeStepSheet,
  openDraft,
  stepMenu,
  outputSheet,
  sheetReady,
  pickOption,
  NEW,
  ACTIONS,
} from "./support/hel1733-draft-outputs-shapes";
import { createOnStepOne } from "./support/hel1733-draft-outputs-shapes-drafts";

// HEL-1733: Output create, edit and delete, shapes and the aggregate tail are DRAFT entries while a pipeline draft is
// open. Each of the eight actions, with a draft already open: is enabled; sends no Output/step write and no request that
// names a client id (`draft-...`); shows the change in the spine's Outputs section; and Save & run then sends ONE
// `draft/save` whose body carries it. After a reload the saved Outputs equal what the draft showed. Desktop runs in
// light, the 375px phone in dark; one desktop-dark and one phone-light smoke cover the other pairs. Every wait is a
// readiness signal (an aria-current row, a loaded row count, the sheet's populated field picker).
// Part of HEL-1733 split by HEL-1778 (hel1733-draft-outputs-shapes.spec.ts): the drafts part; shared code in support/hel1733-draft-outputs-shapes.ts.

test.describe("HEL-1733 draft Outputs: the Live Output column, Discard of everything, the type seam (live)", () => {
  test.use({ viewport: { width: 1280, height: 800 }, actionTimeout: 15_000 });
  test.setTimeout(120_000);

  test("the Live Output column renders a created Output from the draft rows and requests nothing by its client id", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "livecol" });
    const { pipelineId } = await seed(page);
    await openPipeline(page, pipelineId, "light");
    await openDraft(page, "desktop");
    await closeStepSheet(page);
    await ACTIONS[1].run(page, "desktop");
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT, NEW]);

    const recording = recordApi(page);
    const column = page.getByRole("region", { name: "Live Output" });
    await column.getByRole("combobox", { name: "Displayed Output" }).click();
    await page.getByRole("option", { name: NEW }).click();
    // A root Output renders the cached sample: all 14 rows, labelled as the sample (a readiness signal, not a skeleton).
    await expect(column.getByText("Rendered from the cached sample.")).toBeVisible();
    await expect(
      column
        .locator(".live-output__tile")
        .filter({ hasText: "Rows out" })
        .locator(".live-output__tile-value"),
    ).toHaveText("14");
    await page.waitForTimeout(800);
    expect(
      recording.stop().filter((r) => /draft-[0-9a-z]/.test(r.replace(/\/draft-preview/g, ""))),
      "no request names the created Output's client id",
    ).toEqual([]);
    await page.screenshot({
      path: evidencePath("HEL-1733", "desktop-light-live-output-created.png"),
    });
  });

  test("Discard drops a created Output, an edit, a delete, a shape and an aggregate tail at once, with no request", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "discardall" });
    const { pipelineId } = await seed(page);
    await openPipeline(page, pipelineId, "light");
    const savedTitles = await spineRows(page).locator(".spine-row__title").allTextContents();
    await openDraft(page, "desktop");
    await closeStepSheet(page);

    // create, then edit a saved Output, then delete it, then a shape and an aggregate tail.
    await createOnStepOne(page, NEW);
    await page.getByRole("button", { name: `Open ${SAVED_OUTPUT} output` }).click();
    let s = outputSheet(page);
    await sheetReady(page);
    await s.getByLabel("Name").fill("hel1733 renamed");
    await s.getByRole("button", { name: "Save", exact: true }).click();
    await expect(s).toBeHidden();
    await page.getByRole("button", { name: "Open hel1733 renamed output" }).click();
    s = outputSheet(page);
    await sheetReady(page);
    await s.getByRole("button", { name: "Delete", exact: true }).click();
    await s.getByRole("button", { name: /^Confirm delete/ }).click();
    await expect(s).toBeHidden();
    await ACTIONS[6].run(page, "desktop");
    await ACTIONS[7].run(page, "desktop");
    await closeStepSheet(page);
    await expect.poll(() => outputNames(page)).toEqual([NEW, "hel1733 by status"]);
    await expect(spineRows(page)).toHaveCount(savedTitles.length + 2);

    const recording = recordApi(page);
    await page.getByRole("button", { name: "Discard draft" }).click();
    await expect(page.getByText(DRAFT_TEXT)).toHaveCount(0);
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT]);
    await expect
      .poll(() => spineRows(page).locator(".spine-row__title").allTextContents())
      .toEqual(savedTitles);
    await page.waitForTimeout(1200);
    expect(recording.stop()).toEqual([]);
  });

  test("the sheet's histogram field follows the DRAFT's column types from the real analyze-proposal: a draft cast makes a text column offerable", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "typeseam" });
    const { pipelineId } = await seed(page);
    await openPipeline(page, pipelineId, "light");
    await openDraft(page, "desktop");
    await clickRowMenuItem(page, 2, "Insert step after");
    const option = page.locator("#step-palette-option-cast");
    await expect(option).toBeVisible();
    await option.click();
    await expect(option).toBeHidden();
    await selectRow(page, 3);
    // The cast editor lists the columns the draft frame delivers: ready once `status` has its row.
    const castStatus = page.getByRole("combobox", { name: "Target type for status" });
    await expect(castStatus).toBeVisible();

    const histogramOffers = async (): Promise<string[]> => {
      await clickRowMenuItem(page, 3, "Add output");
      const sheet = outputSheet(page);
      await sheetReady(page);
      await pickOption(page, "Chart type", "Histogram");
      await sheet.getByRole("combobox", { name: "Histogram field" }).click();
      const names = await page.getByRole("option").allTextContents();
      await page.keyboard.press("Escape");
      await sheet.getByRole("button", { name: "Cancel" }).click();
      await expect(sheet).toBeHidden();
      return names;
    };
    expect(await histogramOffers(), "before the cast `status` is text").not.toContain("status");

    await castStatus.click();
    await page.getByRole("option", { name: "float", exact: true }).click();
    await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
    await page.screenshot({ path: evidencePath("HEL-1733", "desktop-light-type-seam.png") });
    expect(await histogramOffers(), "after the draft cast `status` is a float").toContain("status");
  });
});

for (const [viewport, theme] of [
  ["desktop", "light"],
  ["desktop", "dark"],
  ["phone", "light"],
  ["phone", "dark"],
] as const) {
  test.describe(`HEL-1733 the sheet's draft hint is read before Save: ${viewport}, ${theme} (live)`, () => {
    test.use({
      viewport: viewport === "phone" ? { width: 375, height: 812 } : { width: 1280, height: 800 },
      actionTimeout: 15_000,
    });
    test.setTimeout(120_000);

    test("create and edit mode show it in view, spaced from the fields", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, { ...AUTH, label: `hint-${viewport}-${theme}` });
      const { pipelineId } = await seed(page);
      await openPipeline(page, pipelineId, theme);
      await openDraft(page, viewport);
      for (const mode of ["create", "edit"] as const) {
        if (mode === "create") await stepMenu(page, viewport, 0, "Add output");
        else {
          await closeStepSheet(page);
          await page.getByRole("button", { name: `Open ${SAVED_OUTPUT} output` }).click();
        }
        const s = outputSheet(page);
        await sheetReady(page);
        const hint = s.getByText("Saved with the draft on Save & run");
        // Readable without scrolling the body, and not flush against the field above it.
        await expect(hint).toBeInViewport();
        const gap = await hint.evaluate((el) => {
          const prev = el.previousElementSibling as HTMLElement;
          return el.getBoundingClientRect().top - prev.getBoundingClientRect().bottom;
        });
        expect(gap).toBeGreaterThanOrEqual(8);
        await page.screenshot({
          path: evidencePath("HEL-1733", `sheet-hint-${viewport}-${theme}-${mode}.png`),
        });
        await s.getByRole("button", { name: "Cancel" }).click();
        await expect(s).toBeHidden();
      }
    });
  });
}
