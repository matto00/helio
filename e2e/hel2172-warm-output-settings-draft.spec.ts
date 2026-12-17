import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  NEW,
  OLD,
  clientNavigate,
  openAThenB,
  seedBoard,
  showsNote,
} from "./support/hel2172-output-settings";
import { selectRow } from "./support/pipelineSpine";

// HEL-2172 -- the pipeline draft save and its Undo change an Output's settings through the DRAFT path (`draft/save`, then the
// journal Undo), not through the Output editor's own PATCH. Each test opens A, makes the change here, then opens A again from
// inside the app (no reload): the card must show the saved settings, not the stored copy of A.

const DRAFT_TEXT = "Draft · unsaved changes";

/** Opens a draft by editing the seeded filter step's threshold, then edits the chart Output's note inside the draft. */
async function draftNote(page: Page, pipelineId: string, note: string): Promise<void> {
  await clientNavigate(page, `/pipelines/${pipelineId}`);
  await selectRow(page, 0);
  await page.locator(".pipeline-detail-page__filter-condition-row input").last().fill("1");
  await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
  await page.getByRole("button", { name: "Open Sales chart output" }).click();
  const sheet = page.getByRole("dialog", { name: /^(New output|Edit )/ });
  await expect(sheet.getByLabel("Name")).toBeVisible();
  await sheet.getByRole("textbox", { name: "Annotation text" }).fill(note);
  await sheet.getByRole("button", { name: "Save", exact: true }).click();
  await expect(sheet).toBeHidden();
}

async function saveDraft(page: Page): Promise<void> {
  const saved = page.waitForResponse(
    (r) => r.url().includes("/draft/save") && r.request().method() === "POST" && r.status() < 300,
  );
  await page.getByRole("button", { name: "Save and run" }).click();
  await saved;
  await expect(page.getByLabel("Notifications").getByText("Saved.")).toBeVisible();
}

test("a pipeline draft save that changes the Output's note: opening A from inside the app shows the new note", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request, { withFilterStep: true });
  await openAThenB(page, board);
  await draftNote(page, board.pipelineId, NEW);
  await saveDraft(page);
  await clientNavigate(page, `/dashboards/${board.a}`);
  await showsNote(page, NEW, 30_000);
});

// The draft Undo answers `[{"status":"restored"}]` with no Output state, so the client can only raise the session floor. A's
// copy must hold the NEW note when the Undo happens (else the stored copy is right by luck), so A is opened between the save
// and the Undo. The toast outlives the navigation.
test("Undo of that draft save: opening A from inside the app shows the old note again", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request, { withFilterStep: true });
  await openAThenB(page, board);
  await draftNote(page, board.pipelineId, NEW);
  await saveDraft(page);
  await clientNavigate(page, `/dashboards/${board.a}`);
  await showsNote(page, NEW, 30_000);
  const undone = page.waitForResponse(
    (r) => /\/api\/patch-sets\/[^/]+\/undo$/.test(r.url()) && r.request().method() === "POST",
  );
  await page.getByRole("button", { name: "Undo" }).click();
  expect((await undone).status()).toBe(200);
  await clientNavigate(page, `/dashboards/${board.b}`);
  await expect(page.getByText("Table B panel").first()).toBeVisible();
  await clientNavigate(page, `/dashboards/${board.a}`);
  await showsNote(page, OLD, 30_000);
});
