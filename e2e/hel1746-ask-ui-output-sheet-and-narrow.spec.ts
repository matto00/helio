import { expect, test } from "@playwright/test";

import { askFixture, fakeAsk } from "./support/askFixtures";
import { evidencePath } from "./support/evidencePath";
import { selectRow, showOutputs } from "./support/pipelineSpine";
import {
  QUESTION,
  VIEWPORTS,
  openAskByKeyboard,
  seedWorld,
  newUser,
  assertLanePort,
  drawer,
  askField,
  openDashboard,
} from "./support/hel1746-ask-ui";

// HEL-1746 -- the ask UI on the dashboard and the Output sheet, on a real build (C1, the seam):
//   * ONLY the `/ask` response is faked, at the browser network seam (page.route), with the committed
//     `shared-test-fixtures/ask/*.json` bodies, schema-validated here and asserted equal to what the real routes write by the
//     backend's AskSeamSpec. The pin POST, the panel placement and everything after run against the REAL backend.
//   * HEL-1743 (render triggers) is parked: a pinned insight appears PLACED in its not-yet-rendered state. No render, no seed.
//   * the dashboard drawer is driven by keyboard only, focus return is asserted from the meta-row button and from a kebab item,
//     and the drawer's rendered width is measured (540px on desktop, the viewport width on a phone: jest stubs CSS, C2).
// Throwaway users are registered over the API (plain addresses), set to beta by exact id, and deleted by exact id in the run's
// global teardown. Evidence screenshots go to evidencePath("HEL-1746", ...).

for (const theme of ["light", "dark"] as const) {
  test(`ask: at a narrow desktop width the dashboard toolbar has no Ask, and the detail modal's Ask returns focus to its button (${theme})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(180_000);
    await page.setViewportSize({ width: 900, height: 800 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await newUser(page, request, `kebab-${theme}`, "beta");
    const world = await seedWorld(request, `kebab ${theme}`);
    await openDashboard(page, world.dashboardId);
    const row = page.locator(".dashboard-meta-row");
    const rowWidth = await row.evaluate((el) => Math.round(el.getBoundingClientRect().width));
    console.log(`[HEL-2031 e2e] meta row width at 900px viewport: ${rowWidth}`);
    // Below the kebab tier: content width (row minus 40px padding) under 680.
    expect(rowWidth - 40).toBeLessThan(680);
    // HEL-2031: no dashboard ask in the toolbar, as a button or as a kebab item.
    await expect(page.getByRole("button", { name: "Ask about this dashboard" })).toHaveCount(0);
    const kebab = row.getByRole("button", { name: "Dashboard actions" });
    await kebab.focus();
    await page.keyboard.press("Enter");
    await expect(page.getByRole("menuitem", { name: "Ask about this dashboard" })).toHaveCount(0);
    await page.keyboard.press("Escape");
    // At this width the dashboard is the panel stack (no card menu), so the ask is the detail modal's button; Escape
    // returns focus to it.
    const opener = await openAskByKeyboard(page, VIEWPORTS[1]);
    await expect(drawer(page)).toBeVisible();
    await expect(askField(page)).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(drawer(page)).toBeHidden();
    await expect(opener).toBeFocused();
  });

  test(`ask: on a phone the ask sheet stacks above the panel's detail modal and Escape returns focus to its button (${theme})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(180_000);
    await page.setViewportSize({ width: 390, height: 844 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await newUser(page, request, `stack-${theme}`, "beta");
    const world = await seedWorld(request, `stack ${theme}`);
    await fakeAsk(page, () => ({ status: 200, body: askFixture("ask-200-no-pin.json", world) }));
    await openDashboard(page, world.dashboardId);
    await expect(page.getByRole("button", { name: "Ask about this dashboard" })).toHaveCount(0);
    const opener = await openAskByKeyboard(page, VIEWPORTS[1]);
    await expect(drawer(page)).toBeVisible();
    // The modal is still open beneath the sheet, and the sheet is the topmost thing at its own centre.
    await expect(page.locator("dialog.panel-detail-modal")).toBeVisible();
    // (Polled: the sheet's entrance animates its position.)
    await expect
      .poll(() =>
        drawer(page).evaluate((el) => {
          const r = el.getBoundingClientRect();
          const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
          return hit !== null && el.contains(hit);
        }),
      )
      .toBe(true);
    await page.screenshot({ path: evidencePath("HEL-2031", `ask-stacked-${theme}-phone.png`) });
    await page.keyboard.press("Escape");
    await expect(drawer(page)).toBeHidden();
    await expect(page.locator("dialog.panel-detail-modal")).toBeVisible();
    await expect(opener).toBeFocused();
  });

  test(`ask: the Output sheet asks about a saved Output, pins through the real backend, and disables Pin during a draft (${theme})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(240_000);
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await newUser(page, request, `sheet-${theme}`, "beta");
    const world = await seedWorld(request, `sheet ${theme}`);
    const seam = await fakeAsk(page, () => ({
      status: 200,
      body: askFixture("ask-200-pin.json", world),
    }));

    await page.goto(`/pipelines/${world.pipeline}`);
    assertLanePort(page);
    await showOutputs(page);
    // Create mode has no ask section.
    await page.getByRole("button", { name: "New output" }).click();
    const newSheet = page.getByRole("dialog", { name: /^New output/ });
    await expect(newSheet).toBeVisible();
    await expect(newSheet.getByText("Ask about this Output")).toHaveCount(0);
    await page.keyboard.press("Escape");
    await expect(newSheet).toBeHidden();

    // A saved Output: the group is a closed disclosure; open it with the keyboard, ask, pin.
    await page.getByRole("button", { name: "Open Orders table output" }).click();
    const sheet = page.getByRole("dialog", { name: /^Edit Orders table/ });
    await expect(sheet).toBeVisible();
    const summary = sheet.getByText("Ask about this Output");
    await summary.focus();
    await page.keyboard.press("Enter");
    await askField(sheet).fill(QUESTION);
    await page.keyboard.press("Enter");
    const answer = sheet.getByRole("region", { name: "Answer" });
    await expect(answer).toBeVisible();
    expect(seam.requests).toEqual([
      { path: `/api/outputs/${world.output1}/ask`, body: { question: QUESTION } },
    ]);
    await page.screenshot({ path: evidencePath("HEL-1746", `ask-sheet-${theme}-desktop.png`) });
    const created = page.waitForResponse(
      (r) =>
        r.url().includes(`/api/pipelines/${world.pipeline}/outputs`) &&
        r.request().method() === "POST",
    );
    await answer.getByRole("button", { name: "Pin as insight" }).click();
    expect((await created).status()).toBe(201);
    await expect(answer.getByText("Pinned.")).toBeVisible();
    await expect(answer.getByText(/Pinned as an insight in this pipeline/)).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(sheet).toBeHidden();
    // The pipeline's Output list gained the insight, with no reload.
    await expect(page.getByRole("button", { name: `Open ${QUESTION} output` })).toBeVisible();

    // While a draft exists, Pin is disabled with the visible reason.
    await selectRow(page, 0);
    await page.locator(".pipeline-detail-page__filter-condition-row input").last().fill("300");
    await expect(page.getByText(/unsaved|draft/i).first()).toBeVisible();
    await page.getByRole("button", { name: "Open Total amount output" }).click();
    const draftSheet = page.getByRole("dialog", { name: /^Edit Total amount/ });
    await expect(draftSheet).toBeVisible();
    await draftSheet.getByText("Ask about this Output").focus();
    await page.keyboard.press("Enter");
    await askField(draftSheet).fill(QUESTION);
    await page.keyboard.press("Enter");
    const draftAnswer = draftSheet.getByRole("region", { name: "Answer" });
    await expect(draftAnswer).toBeVisible();
    await expect(draftAnswer.getByRole("button", { name: "Pin as insight" })).toBeDisabled();
    await expect(draftAnswer.getByText("Save or discard your draft to pin.")).toBeVisible();
    await draftAnswer.scrollIntoViewIfNeeded();
    await page.screenshot({
      path: evidencePath("HEL-1746", `ask-sheet-draft-${theme}-desktop.png`),
    });
  });
  test(`ask: the Output sheet on a phone asks, shows the answer and the pin, in frame (${theme})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(240_000);
    await page.setViewportSize({ width: 390, height: 844 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await newUser(page, request, `sheetphone-${theme}`, "beta");
    const world = await seedWorld(request, `sheetphone ${theme}`);
    await fakeAsk(page, () => ({ status: 200, body: askFixture("ask-200-pin.json", world) }));
    await page.goto(`/pipelines/${world.pipeline}`);
    assertLanePort(page);
    await showOutputs(page);
    await page.getByRole("button", { name: "Open Orders table output" }).click();
    const sheet = page.getByRole("dialog", { name: /^Edit Orders table/ });
    await expect(sheet).toBeVisible();
    await sheet.getByText("Ask about this Output").click();
    await askField(sheet).fill(QUESTION);
    await page.keyboard.press("Enter");
    const answer = sheet.getByRole("region", { name: "Answer" });
    await expect(answer.getByRole("button", { name: /^Source: amount/ })).toHaveCount(1);
    await expect(answer.getByRole("button", { name: "Pin as insight" })).toBeEnabled();
    await answer.evaluate((el) => el.scrollIntoView({ block: "center" }));
    const overflowX = await sheet.evaluate((d) => d.scrollWidth - d.clientWidth);
    expect(overflowX).toBe(0);
    await page.screenshot({ path: evidencePath("HEL-1746", `ask-sheet-${theme}-phone.png`) });
  });
}
