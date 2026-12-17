import { expect, test } from "@playwright/test";

import {
  VIEWPORTS,
  clientNavigate,
  openProposalConversation,
} from "./support/hel2043-proposal-card";
import { CARD, applyInLauncher } from "./support/hel2043-open-over";
import { PIPELINE_PAGE_ROWS } from "./support/hel2043-matrix-rows";
import { closePalette, outputRows, searchPalette } from "./support/hel2043-palette";
import { salesPanel } from "./support/hel2043-output-board";
import {
  prepareOutputBoard,
  reloadShows,
  showsNote,
  type OutputBoard,
} from "./support/hel2043-output-board";

// HEL-2043 (skeptic-final-2, CR1) -- an applied Output update must reach a dashboard that shows the Output, whether the apply
// came from the launcher over the open board, a card on /chat whose answer was lost (settled by the poll), another tab (409),
// and must stay after a reload. Default run: the launcher cell. The rest is opt-in with the grid (HELIO_REFRESH_MATRIX=1).

const FULL = Boolean(process.env.HELIO_REFRESH_MATRIX);
const SKIP_REASON = "opt-in with the full refresh grid: HELIO_REFRESH_MATRIX=1";
const UNDO = { name: "Undo", exact: true } as const;
const APPLY = /\/proposals\/[^/]+\/apply$/;

async function open(
  page: Parameters<typeof openProposalConversation>[0],
  request: Parameters<typeof openProposalConversation>[1],
  tag: string,
) {
  const board: { current: OutputBoard | null } = { current: null };
  await openProposalConversation(page, request, {
    kind: "patch",
    label: `output-board-${tag}`,
    theme: "light",
    ...VIEWPORTS[1],
    prepare: (r, w) => prepareOutputBoard(r, w, board),
  });
  await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toBeVisible();
  return board.current!;
}

test("output-update | Ctrl+J over the open board: the panel shows the new config at once, and after a reload", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  const board = await open(page, request, "over");
  await clientNavigate(page, `/dashboards/${board.boardId}`);
  await showsNote(page, "Old note");
  await applyInLauncher(page);
  await showsNote(page, "New note");
  await reloadShows(page, "New note");
});

test("output-update | applied from /chat, the answer lost and settled by the poll, then the board and a reload", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  const board = await open(page, request, "lost");
  await clientNavigate(page, `/dashboards/${board.boardId}`);
  await showsNote(page, "Old note");
  await clientNavigate(page, "/chat");
  await page.route(APPLY, async (route) => {
    await route.fetch();
    await route.abort("connectionreset");
  });
  await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await expect(page.locator(CARD).getByText("Applied")).toBeVisible({ timeout: 30_000 });
  await clientNavigate(page, `/dashboards/${board.boardId}`);
  await showsNote(page, "New note");
  await reloadShows(page, "New note");
});

test("output-update | another tab applied it first (409 here), the board is open under the launcher", async ({
  page,
  request,
  context,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  const board = await open(page, request, "second");
  await clientNavigate(page, `/dashboards/${board.boardId}`);
  await showsNote(page, "Old note");
  await page.keyboard.press("Control+j");
  await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toBeVisible();
  const other = await context.newPage();
  await other.goto("/chat");
  await other.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await expect(other.locator(CARD).getByText("Applied")).toBeVisible();
  await other.close();
  await page.bringToFront();
  await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
  await page.keyboard.press("Escape");
  await showsNote(page, "New note");
  await reloadShows(page, "New note");
});

test("output-update | Undo: the server has none for an Output update, the panel keeps the applied state, also after a reload", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  const board = await open(page, request, "undo");
  await clientNavigate(page, `/dashboards/${board.boardId}`);
  await showsNote(page, "Old note");
  await applyInLauncher(page);
  await showsNote(page, "New note");
  await page.getByRole("button", UNDO).click();
  await expect(page.getByRole("alert").or(page.getByText("Undone."))).toBeVisible();
  await showsNote(page, "New note");
  await reloadShows(page, "New note");
});

// The other screen that lists Outputs by name: the command palette (its list loads on the first open and is held after that).
// Each test matches the Output's OWN row (support/hel2043-palette.ts), never the assistant row that echoes the query.
for (const rowId of ["output-update", "output-create", "output-delete"] as const) {
  test(`${rowId} | the command palette lists the Outputs as they are after the apply`, async ({
    page,
    request,
  }) => {
    test.setTimeout(150_000);
    test.skip(!FULL, SKIP_REASON);
    const row = PIPELINE_PAGE_ROWS.find((r) => r.id === rowId)!;
    await openProposalConversation(page, request, {
      kind: "patch",
      label: `palette-${rowId}`,
      theme: "light",
      ...VIEWPORTS[1],
      prepare: async (r, w) => (await row.prepare(r, w, `palette-${rowId}`)).edits,
    });
    const L = `palette-${rowId}`;
    // Opened once BEFORE the apply, so the list is held (the stale case): what the reader would have seen.
    const before = {
      "output-update": `Out ${L}`,
      "output-create": `New out ${L}`,
      "output-delete": `Gone out ${L}`,
    }[rowId];
    await searchPalette(page, before);
    if (rowId === "output-create") await expect(outputRows(page, before)).toHaveCount(0);
    else await expect(outputRows(page, before)).toHaveCount(1);
    await closePalette(page);
    await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
    await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
    if (rowId === "output-update") {
      await searchPalette(page, `Out ${L} v2`);
      await expect(outputRows(page, `Out ${L} v2`)).toHaveCount(1);
      await expect(outputRows(page, new RegExp(`Out ${L}(?! v2)`))).toHaveCount(0);
    } else if (rowId === "output-create") {
      await searchPalette(page, before);
      await expect(outputRows(page, before)).toHaveCount(1);
    } else {
      await searchPalette(page, before);
      await expect(outputRows(page, before)).toHaveCount(0);
    }
  });
}

test("output-update | the panel's fullscreen detail view, open while the apply lands, shows the new config", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  const board = await open(page, request, "detail");
  await clientNavigate(page, `/dashboards/${board.boardId}`);
  await showsNote(page, "Old note");
  await page.getByRole("button", { name: "Fullscreen Sales" }).click();
  const detail = page.getByRole("dialog").filter({ hasText: "Old note" });
  await expect(detail).toBeVisible();
  await applyInLauncher(page);
  await expect(page.getByRole("dialog").filter({ hasText: "New note" })).toBeVisible({
    timeout: 15_000,
  });
  await expect(page.getByRole("dialog").filter({ hasText: "Old note" })).toHaveCount(0);
});

// Names shown on a dashboard panel (its provenance popover: the pipeline and the sources behind the data), read once and held.
for (const edit of ["pipelineName", "sourceName"] as const) {
  test(`${edit === "pipelineName" ? "pipeline-update" : "datasource-update"} | the panel's provenance popover shows the new name, also after a reload`, async ({
    page,
    request,
  }) => {
    test.setTimeout(150_000);
    test.skip(!FULL, SKIP_REASON);
    const board: { current: OutputBoard | null } = { current: null };
    await openProposalConversation(page, request, {
      kind: "patch",
      label: `prov-${edit}`,
      theme: "light",
      ...VIEWPORTS[1],
      prepare: (r, w) => prepareOutputBoard(r, w, board, edit),
    });
    const b = board.current!;
    const was = edit === "pipelineName" ? b.pipelineName : b.sourceName;
    const esc = was.replace(/[.*+?^$()|[\]\\]/g, "\\$&");
    const popover = async (renamed: boolean) => {
      await salesPanel(page).getByRole("button", { name: "Data provenance" }).click();
      const pop = page.locator(".provenance-popover");
      await expect(pop.getByText(renamed ? `${was} renamed` : was).first()).toBeVisible({
        timeout: 15_000,
      });
      await expect(
        pop.getByText(new RegExp(renamed ? `^${esc}(?! renamed)` : `^${esc} renamed`)),
      ).toHaveCount(0);
      await page.keyboard.press("Escape");
      await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
    };
    await clientNavigate(page, `/dashboards/${b.boardId}`);
    await popover(false);
    await applyInLauncher(page);
    await popover(true);
    await page.reload();
    await popover(true);
  });
}

test("output-update | applied from /chat while the board is not open, then a fresh load of the board shows the new config", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  const board = await open(page, request, "stored");
  await clientNavigate(page, `/dashboards/${board.boardId}`);
  await showsNote(page, "Old note");
  // Still the active dashboard while on /chat: the page being left is captured into the browser's stored copy of it.
  await clientNavigate(page, "/chat");
  await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
  await page.waitForTimeout(3000);
  await page.goto(`/dashboards/${board.boardId}`);
  await showsNote(page, "New note", 30_000);
});
