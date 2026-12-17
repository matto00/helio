import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  NEW,
  OLD,
  OUTPUT_META,
  PANEL_LIST,
  clientNavigate,
  expectStored,
  load,
  openAThenB,
  recorder,
  saveNoteInEditor,
  seedBoard,
  showsNote,
  showsTotal,
} from "./support/hel2172-output-settings";

// HEL-2172 -- a dashboard opened earlier must show an Output's saved settings, in the app as shipped (StrictMode on, a real
// browser store, real page loads). Every test registers its own user. This file: the change is saved in THIS tab.

test("this tab's Output save: the address-bar load and a reload of A show the new note", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request);
  await openAThenB(page, board);
  await saveNoteInEditor(page, board.pipelineId, NEW);
  await load(page, board, board.a);
  await showsNote(page, NEW, 30_000);
  await page.reload();
  await showsNote(page, NEW, 30_000);
});

test("this tab's Output save: opening A from inside the app, after a reload, shows the new note", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request);
  await openAThenB(page, board);
  // A reload: B is now restored from the browser store and A is only stored.
  await page.reload();
  await expect(page.locator(".react-grid-item").first()).toBeVisible();
  await saveNoteInEditor(page, board.pipelineId, NEW);
  await clientNavigate(page, `/dashboards/${board.a}`);
  await showsNote(page, NEW, 30_000);
});

test("this tab's Output save: opening A from inside the app with no reload in between shows the new note", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request);
  await openAThenB(page, board);
  await saveNoteInEditor(page, board.pipelineId, NEW);
  await clientNavigate(page, `/dashboards/${board.a}`);
  await showsNote(page, NEW, 30_000);
  await showsTotal(page, "1,075");
});

test("an unchanged dashboard still opens from its stored copy: no panel list and no Output metadata request", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request);
  await load(page, board, board.c);
  await expectStored(page, 1);
  await load(page, board, board.a);
  await showsNote(page, OLD);
  await expectStored(page, 2);
  await load(page, board, board.b);
  await expectStored(page, 3);
  // An Output C does not show changes in this tab.
  await saveNoteInEditor(page, board.pipelineId, NEW);
  await page.goto(`/dashboards/${board.c}`);
  await expect(page.locator(".react-grid-item").first()).toBeVisible();
  const log = recorder(page);
  const from = log.mark();
  await page.reload();
  await expect(page.getByRole("heading", { name: "Table C panel" })).toBeVisible();
  await expect(page.getByRole("cell", { name: "East", exact: true })).toBeVisible();
  expect(log.since(from, PANEL_LIST)).toEqual([]);
  expect(log.since(from, OUTPUT_META)).toEqual([]);
});
