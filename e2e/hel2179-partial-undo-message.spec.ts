import { expect, test, type Page } from "@playwright/test";

import { openProposalConversation } from "./support/hel2043-proposal-card";

// HEL-2179 -- an undo that the server answers 200 with an edit not undone must not say "Undone." The apply is REAL (the
// backend journals it and returns an applicationId). Only the undo POST is intercepted, because a real Phase-2 failure
// needs a race the app cannot trigger on demand (the resource changing between the conflict check and the restore); the
// server side of that answer is covered by PatchSetUndoRefusalSpec. Runs in the real app (StrictMode on), on both
// surfaces: the assistant conversation's applied toast and the patch-set review page's applied toast.

const VIEWPORT = { width: 1280, height: 800 } as const;

/** Answers the undo POST with a 200 whose only edit is `failed`, and returns the application id it was sent for. */
async function interceptPartialUndo(page: Page): Promise<() => string | null> {
  let undoneApplication: string | null = null;
  await page.route("**/api/patch-sets/*/undo", async (route) => {
    undoneApplication = new URL(route.request().url()).pathname.split("/").at(-2) ?? null;
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ edits: [{ index: 0, status: "failed" }] }),
    });
  });
  return () => undoneApplication;
}

test("HEL-2179 assistant conversation: a not-undone edit is named, and the toast never says Undone.", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await openProposalConversation(page, request, {
    kind: "patch",
    label: "partial-undo-chat",
    theme: "light",
    ...VIEWPORT,
  });
  const applied = page.waitForResponse(
    (res) => res.url().includes("/proposals/") && res.url().endsWith("/apply"),
  );
  const undoneApplication = await interceptPartialUndo(page);
  await page.locator(".proposal-card").getByRole("button", { name: "Apply" }).click();
  expect((await applied).status()).toBeLessThan(300);
  await page.getByRole("button", { name: "Undo", exact: true }).click();

  const toast = page.locator(".toast__message", { hasText: "Nothing was undone" });
  await expect(toast).toBeVisible();
  await expect(toast).toContainText("the change to the Renamed partial-undo-chat panel");
  await expect(toast).not.toContainText(/failed|notAttempted|edit \d/);
  await expect(page.getByText("Undone.", { exact: true })).toHaveCount(0);
  expect(undoneApplication()).toMatch(/^[0-9a-f-]{36}$/);
});

test("HEL-2179 review page: a not-undone edit is named, and the toast never says Undone.", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const world = await openProposalConversation(page, request, {
    kind: "patch",
    label: "partial-undo-review",
    theme: "light",
    ...VIEWPORT,
  });
  const patchSet = {
    summary: "Rename the panel",
    edits: [
      {
        target: { kind: "panel", id: world.panelId },
        op: "update",
        patch: { title: "Reviewed partial-undo" },
      },
    ],
  };
  // The review page is entered with the patch set as router state (the refinement dialog does this); do the same in-app.
  await page.evaluate(
    (state) => {
      const idx = (window.history.state?.idx ?? 0) + 1;
      window.history.pushState({ usr: state, key: "hel2179", idx }, "", "/patch-sets/review");
      window.dispatchEvent(new PopStateEvent("popstate"));
    },
    { patchSet },
  );
  await expect(page.getByRole("heading", { name: "Review Changes" })).toBeVisible();

  const applied = page.waitForResponse(
    (res) => res.url().endsWith("/api/patch-sets/apply") && res.request().method() === "POST",
  );
  const undoneApplication = await interceptPartialUndo(page);
  await page.getByRole("button", { name: /accept & apply/i }).click();
  const applyResponse = await applied;
  expect(applyResponse.status()).toBeLessThan(300);
  const { applicationId } = (await applyResponse.json()) as { applicationId: string };
  await page.getByRole("button", { name: "Undo", exact: true }).click();

  const toast = page.locator(".toast__message", { hasText: "Nothing was undone" });
  await expect(toast).toBeVisible();
  await expect(toast).toContainText("the change to the Reviewed partial-undo panel");
  await expect(toast).not.toContainText(/failed|notAttempted|edit \d/);
  await expect(page.getByText("Undone.", { exact: true })).toHaveCount(0);
  expect(undoneApplication()).toBe(applicationId);
});
