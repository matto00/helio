import { expect, test, type Browser } from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import {
  AUTH,
  NEW,
  applyNotePatchSet,
  load,
  openAThenB,
  patchNote,
  post,
  saveNoteInEditor,
  seedBoard,
  showsNote,
  showsTotal,
} from "./support/hel2172-output-settings";

// HEL-2172 -- the same promise when the Output was changed somewhere else: another tab, another person who can edit it,
// an agent's applied patch set. The next page load (address bar or reload) must show the saved settings. Each test
// registers its own user (the general /api limit is per user).

test("another tab saved the Output: the address-bar load and a reload of A show the new note", async ({
  page,
  request,
  context,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request);
  await openAThenB(page, board);
  const other = await context.newPage();
  await other.goto("/home");
  await saveNoteInEditor(other, board.pipelineId, NEW);
  await other.close();
  await page.bringToFront();
  await load(page, board, board.a);
  await showsNote(page, NEW, 30_000);
  await page.reload();
  await showsNote(page, NEW, 30_000);
});

async function editorGrantee(browser: Browser, baseURL: string | undefined) {
  const context = await browser.newContext({ baseURL });
  await registerUser(context.request, {
    prefix: "hel2172",
    label: "editor",
    displayName: "HEL-2172",
  });
  return { context, id: await currentUserId(context.request) };
}

test("another person with edit access saved the Output: the address-bar load shows the new note and the new metric format", async ({
  page,
  request,
  browser,
  baseURL,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request);
  const editor = await editorGrantee(browser, baseURL);
  try {
    await post(request, `/api/pipelines/${board.pipelineId}/permissions`, {
      granteeId: editor.id,
      role: "editor",
    });
    await openAThenB(page, board);
    await patchNote(editor.context.request, board.chartId, NEW);
    const res = await editor.context.request.patch(`/api/outputs/${board.metricId}`, {
      data: {
        config: {
          fieldMapping: {},
          aggregation: { value: "amount", agg: "sum" },
          format: "currency",
        },
      },
      headers: { "X-Helio-Requested-With": "1" },
    });
    expect(res.status()).toBe(200);
    await load(page, board, board.a);
    await showsNote(page, NEW, 30_000);
    await showsTotal(page, "$1,075.00", 30_000);
    await page.reload();
    await showsNote(page, NEW, 30_000);
    await showsTotal(page, "$1,075.00", 30_000);
  } finally {
    await editor.context.close();
  }
});

test("an agent's applied patch set changed the Output: the address-bar load and a reload of A show the new note", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const board = await seedBoard(request);
  await openAThenB(page, board);
  await applyNotePatchSet(request, board.chartId, NEW);
  await load(page, board, board.a);
  await showsNote(page, NEW, 30_000);
  await page.reload();
  await showsNote(page, NEW, 30_000);
});
