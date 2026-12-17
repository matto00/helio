import { expect, test, type Page } from "@playwright/test";

import { clientNavigate } from "./support/hel2043-proposal-card";
import { applyInLauncher, openOver, shows } from "./support/hel2043-open-over";
import { STEP_ROWS } from "./support/hel2043-matrix-steps";

// HEL-2043 (cycle 7): every way out of the state "the assistant changed the pipeline under an open draft" (refresh-matrix.md,
// "Ways out of the stale-draft state"). The shared start: a draft edit (ANY (OR)) on the open pipeline page, then the assistant
// applies a step update (n >= 11 becomes n >= 77), so the draft is flagged stale. Opt-in with the rest of the grid (the Discard
// cell of hel2043-open-page.spec.ts is the default one).

const FULL = Boolean(process.env.HELIO_REFRESH_MATRIX);
const NOTICE = "This pipeline changed since you started editing.";
const UNDO = { name: "Undo", exact: true } as const;

test.skip(!FULL, "opt-in with the full refresh grid: HELIO_REFRESH_MATRIX=1");

async function staleDraft(page: Page, request: Parameters<typeof openOver>[1], tag: string) {
  const { prep } = await openOver(page, request, STEP_ROWS[0], tag);
  await expect(page.getByText("n ≥ 11", { exact: true }).first()).toBeVisible();
  await page.locator("main").getByRole("button", { name: "ANY (OR)" }).first().click();
  await applyInLauncher(page);
  await expect(page.getByText(NOTICE)).toBeVisible();
  return prep;
}

test("Save and run refused: the notice stays, the draft stays, then Reload and Save and run succeed", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await staleDraft(page, request, "exit-save");
  await page.getByRole("button", { name: "Save and run" }).click();
  await expect(page.getByText(NOTICE)).toBeVisible();
  await expect(page.getByRole("button", { name: "Discard draft" })).toBeVisible();
  await page.getByRole("button", { name: "Reload the saved pipeline" }).click();
  await expect(page.getByText(NOTICE)).toHaveCount(0);
  await page.getByRole("button", { name: "Save and run" }).click();
  await expect(page.getByRole("button", { name: "Discard draft" })).toHaveCount(0);
  await expect(page.getByText(NOTICE)).toHaveCount(0);
});

test("a reload of the browser tab: the kept draft returns flagged stale, and Discard then shows the saved step", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const prep = await staleDraft(page, request, "exit-tab");
  await page.reload();
  await expect(page.getByText(NOTICE)).toBeVisible();
  await page.getByRole("button", { name: "Discard draft" }).click();
  await shows(page, prep.applied);
  await expect(page.getByText(NOTICE)).toHaveCount(0);
});

test("navigating away and back: the kept draft is restored and still flagged stale", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const prep = await staleDraft(page, request, "exit-nav");
  await clientNavigate(page, "/dashboards");
  await clientNavigate(page, prep.screen);
  await expect(page.getByText(NOTICE)).toBeVisible();
  await expect(page.getByRole("button", { name: "Discard draft" })).toBeVisible();
});

test("the assistant's own Undo while the draft is open: the saved steps go back to the draft's base and the notice stays", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const prep = await staleDraft(page, request, "exit-own-undo");
  // The Undo is the apply toast's (the card has none); it undoes the patch set directly and does not go through the page's
  // "Discard draft and undo", which belongs to the page's own "Saved." toast.
  await page.getByRole("button", UNDO).click();
  await shows(page, prep.undone ?? {});
  // Cautious, not wrong: the draft was made from this very step list, but nothing re-checks that, so Reload or Discard clears it.
  await expect(page.getByText(NOTICE)).toBeVisible();
  await page.getByRole("button", { name: "Discard draft" }).click();
  await expect(page.getByText(NOTICE)).toHaveCount(0);
  await shows(page, prep.undone ?? {});
});
