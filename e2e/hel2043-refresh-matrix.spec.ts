import { expect, test, type Page } from "@playwright/test";

import {
  VIEWPORTS,
  clientNavigate,
  openProposalConversation,
} from "./support/hel2043-proposal-card";
import { shows as screenShows } from "./support/hel2043-open-over";
import { STEP_ROWS } from "./support/hel2043-matrix-steps";
import {
  PIPELINE_PAGE_ROWS,
  ROWS,
  type Check,
  type Prepared,
  type Row,
} from "./support/hel2043-matrix-rows";

// HEL-2043 (cycle 5) -- the refresh matrix: for every (target kind, op) a patch set can carry, what the screens show
// WITHOUT a reload after an apply from the card, an Undo (from the toast on the affected screen, and from the card), an apply
// in a second tab, and an answer that arrives after the reader left. Each test name is "<row> | <column>", so the JSON
// reporter's output is the matrix (openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md).

const CARD = ".proposal-card";
const DESKTOP = VIEWPORTS[1];
const APPLY = /\/proposals\/[^/]+\/apply$/;
const UNDO = { name: "Undo", exact: true } as const;
// Rows whose second-tab and late-answer columns are driven (the same listener serves every row; these cover each list kind).
const DEEP = new Set([
  "dashboard-update",
  "dashboard-delete",
  "panel-create",
  "pipeline-update",
  "pipeline-create",
  "datasource-update",
]);

// The full 63-cell grid is opt-in (HELIO_REFRESH_MATRIX=1, about 8 minutes at 2 workers). The default run keeps ONE cell per code
// path that was red before the fix and green after it (refresh-matrix.md lists the path each stands for), plus one late answer.
const FULL = Boolean(process.env.HELIO_REFRESH_MATRIX);
const SKIP_REASON =
  "full refresh grid is opt-in: HELIO_REFRESH_MATRIX=1 (the default run keeps one cell per code path, see refresh-matrix.md)";
const DEFAULT_CELLS = new Set([
  "dashboard-update | second",
  "dashboard-delete | second",
  "panel-create | second",
  "pipeline-update | second",
  "datasource-update | second",
  "pipeline-update | undotoast",
  "datasource-update | undotoast",
  "output-create | undotoast",
  "output-update | undotoast",
  "output-delete | undotoast",
  "datasource-update | undoconv",
  "dashboard-update | late",
]);
const inRun = (row: Row, column: string) => FULL || DEFAULT_CELLS.has(`${row.id} | ${column}`);

async function shows(page: Page, check: Check | null, fallback: Check) {
  await screenShows(page, check ?? fallback);
}

async function open(
  page: Page,
  request: Parameters<typeof openProposalConversation>[1],
  row: Row,
  tag: string,
) {
  let prep!: Prepared;
  const world = await openProposalConversation(page, request, {
    kind: "patch",
    label: `${row.id}-${tag}`,
    theme: "light",
    startAt: () => prep.screen,
    prepare: async (r, w) => {
      prep = await row.prepare(r, w, `${row.id}-${tag}`.replace(/[^a-z0-9-]/gi, "-"));
      return prep.edits;
    },
    ...DESKTOP,
  });
  return { prep, world };
}

const applyHere = async (page: Page) => {
  await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
};

for (const row of [...ROWS, ...PIPELINE_PAGE_ROWS, ...STEP_ROWS]) {
  test.describe(row.id, () => {
    test(`${row.id} | apply here`, async ({ page, request }) => {
      test.setTimeout(120_000);
      test.skip(!inRun(row, "apply"), SKIP_REASON);
      const { prep } = await open(page, request, row, "apply");
      await applyHere(page);
      await clientNavigate(page, prep.screen);
      await shows(page, prep.applied, prep.applied);
    });

    test(`${row.id} | undo from the toast on the affected screen`, async ({ page, request }) => {
      test.setTimeout(120_000);
      test.skip(!inRun(row, "undotoast"), SKIP_REASON);
      const { prep } = await open(page, request, row, "undotoast");
      await applyHere(page);
      await clientNavigate(page, prep.screen);
      // The screen must already show the applied state, or an "absent" check after Undo could pass before it has rendered.
      await shows(page, prep.applied, prep.applied);
      if (prep.undone === null) {
        // HEL-2176: a set the server cannot undo offers no Undo, and says why in plain words (no internal kind names).
        await expect(
          page.locator(".toast__message", { hasText: "Undo isn't available" }),
        ).toBeVisible();
        await expect(page.getByRole("button", UNDO)).toHaveCount(0);
        return;
      }
      await page.getByRole("button", UNDO).click();
      await expect(
        page.getByText("Undone.", { exact: false }).or(page.getByRole("alert")).first(),
      ).toBeVisible();
      await shows(page, prep.undone, prep.applied);
    });

    test(`${row.id} | undo from the conversation`, async ({ page, request }) => {
      test.setTimeout(120_000);
      test.skip(!inRun(row, "undoconv"), SKIP_REASON);
      const { prep } = await open(page, request, row, "undoconv");
      await applyHere(page);
      // The Undo is the toast's, offered on the chat screen too (the card itself has no Undo button).
      if (prep.undone === null) {
        await expect(
          page.locator(".toast__message", { hasText: "Undo isn't available" }),
        ).toBeVisible();
        await expect(page.getByRole("button", UNDO)).toHaveCount(0);
        return;
      }
      await page.getByRole("button", UNDO).click();
      await expect(
        page.getByText("Undone.", { exact: false }).or(page.getByRole("alert")).first(),
      ).toBeVisible();
      await clientNavigate(page, prep.screen);
      await shows(page, prep.undone, prep.applied);
    });

    if (!DEEP.has(row.id)) return;

    test(`${row.id} | applied in a second tab, then back in the conversation`, async ({
      page,
      request,
      context,
    }) => {
      test.setTimeout(150_000);
      test.skip(!inRun(row, "second"), SKIP_REASON);
      const { prep } = await open(page, request, row, "othertab");
      await clientNavigate(page, prep.screen);
      const other = await context.newPage();
      await other.goto("/chat");
      await applyHere(other);
      await other.close();
      await page.bringToFront();
      await clientNavigate(page, "/chat");
      await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
      await clientNavigate(page, prep.screen);
      await shows(page, prep.applied, prep.applied);
    });

    test(`${row.id} | late answer, reader left, screen opened without the link`, async ({
      page,
      request,
    }) => {
      test.setTimeout(150_000);
      test.skip(!inRun(row, "late"), SKIP_REASON);
      const { prep } = await open(page, request, row, "late");
      await page.route(APPLY, async (route) => {
        await new Promise((resolve) => setTimeout(resolve, 4000));
        await route.continue();
      });
      const answered = page.waitForResponse(APPLY);
      await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
      await clientNavigate(page, prep.screen);
      await answered;
      await shows(page, prep.applied, prep.applied);
    });

    test(`${row.id} | late answer, reader left, back and follows the link`, async ({
      page,
      request,
    }) => {
      test.setTimeout(150_000);
      test.skip(!inRun(row, "latelink"), SKIP_REASON);
      const { prep } = await open(page, request, row, "latelink");
      await page.route(APPLY, async (route) => {
        await new Promise((resolve) => setTimeout(resolve, 4000));
        await route.continue();
      });
      const answered = page.waitForResponse(APPLY);
      await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
      await clientNavigate(page, prep.screen);
      await answered;
      await clientNavigate(page, "/chat");
      await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
      const link = page.locator(CARD).getByRole("link").first();
      await link.waitFor({ timeout: 4000 }).catch(() => undefined);
      test.skip(
        (await link.count()) === 0,
        "the outcome has no link (a delete, or an edit of a panel in place)",
      );
      await link.click();
      await clientNavigate(page, prep.screen);
      await shows(page, prep.applied, prep.applied);
    });
  });
}
