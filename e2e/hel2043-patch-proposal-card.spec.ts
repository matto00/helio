import { expect, test } from "@playwright/test";

import { CSRF_HEADER } from "./support/auth";
import {
  THEMES,
  VIEWPORTS,
  countApplies,
  expectNoOverflow,
  openProposalConversation,
  shot,
} from "./support/hel2043-proposal-card";
import { cellsWhere } from "./support/nightly";

// HEL-2043 -- a patch-set proposal is reviewed, applied and rejected IN the conversation against the real backend: apply
// (with the Undo toast once), reject, and a failed apply (the target panel is deleted elsewhere after the preview, so the
// apply records a retryable failure; the retry re-previews first, the re-preview fails, nothing is re-sent, and Reject
// still works), each followed by a refresh, at 390x844 (dark) and 1280x800 (light). A stale refusal (the target
// changed after the preview) then Re-preview and Apply covers a successful retry.

const CARD = ".proposal-card";

// One theme per size: nothing here reads a colour.
for (const viewport of VIEWPORTS) {
  // sweep: the card lays out differently on a phone
  for (const theme of cellsWhere(THEMES, (t) => (t === "light") === (viewport.width === 1280))) {
    const tag = `${viewport.width}px ${theme}`;

    test(
      `HEL-2043 patch: apply, then refresh, at ${tag}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        const world = await openProposalConversation(page, request, {
          kind: "patch",
          label: `patch-apply-${tag}`,
          theme,
          ...viewport,
        });
        const card = page.locator(CARD);
        await expect(card.getByText(`Update panel · Renamed patch-apply-${tag}`)).toBeVisible();
        await expectNoOverflow(page);
        await shot(page, `patch-undecided-${theme}-${viewport.width}`);

        await card.getByRole("button", { name: "Apply" }).click();
        await expect(card.getByText("Applied")).toBeVisible();
        await expect(page.getByRole("button", { name: "Undo" })).toBeVisible();
        const link = card.getByRole("link").first();
        await expect(link).toHaveAttribute("href", `/dashboards/${world.dashboardId}`);
        await shot(page, `patch-applied-${theme}-${viewport.width}`);

        await page.reload();
        await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
        await expect(page.locator(CARD).getByRole("link").first()).toHaveAttribute(
          "href",
          `/dashboards/${world.dashboardId}`,
        );
        await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toHaveCount(0);
        // The Undo toast belongs to the click, not to the reload.
        await expect(page.getByRole("button", { name: "Undo" })).toHaveCount(0);
      },
    );

    test(
      `HEL-2043 patch: reject, then refresh, at ${tag}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        await openProposalConversation(page, request, {
          kind: "patch",
          label: `patch-reject-${tag}`,
          theme,
          ...viewport,
        });
        const card = page.locator(CARD);
        await card.getByRole("button", { name: "Reject" }).click();
        await expect(card.getByText("Rejected")).toBeVisible();
        await shot(page, `patch-rejected-${theme}-${viewport.width}`);

        await page.reload();
        await expect(page.locator(CARD).getByText("Rejected")).toBeVisible();
        await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toHaveCount(0);
      },
    );

    test(
      `HEL-2043 patch: failed apply, retry re-previews, then refresh, at ${tag}`,
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        const world = await openProposalConversation(page, request, {
          kind: "patch",
          label: `patch-fail-${tag}`,
          theme,
          ...viewport,
        });
        const applies = countApplies(page);
        const card = page.locator(CARD);
        await expect(card.getByText(`Update panel · Renamed patch-fail-${tag}`)).toBeVisible();

        // Someone deletes the target after the preview was shown.
        const deleted = await request.delete(`/api/panels/${world.panelId}`, {
          headers: { [CSRF_HEADER]: "1" },
        });
        expect(deleted.status()).toBeLessThan(300);

        await card.getByRole("button", { name: "Apply" }).click();
        await expect(card.getByRole("alert")).toContainText("Didn't apply");
        await shot(page, `patch-failed-${theme}-${viewport.width}`);
        expect(applies()).toBe(1);

        // A recorded failure re-previews at once (a retry never reuses the old fingerprints); the re-preview fails here,
        // so there is no Apply to click, no second apply is sent, and Reject remains.
        await expect(card.getByText(/Couldn't preview these changes/)).toBeVisible();
        await expect(card.getByRole("button", { name: "Apply" })).toHaveCount(0);
        await expect(card.getByRole("button", { name: "Reject" })).toBeEnabled();
        expect(applies()).toBe(1);

        await page.reload();
        await expect(page.locator(CARD).getByRole("alert")).toContainText("Didn't apply");
        await page.locator(CARD).getByRole("button", { name: "Reject" }).click();
        await expect(page.locator(CARD).getByText("Rejected")).toBeVisible();
        await page.reload();
        await expect(page.locator(CARD).getByText("Rejected")).toBeVisible();
      },
    );

    // A successful retry. A RECORDED failure cannot be followed by one here: it happens only when the target is gone,
    // and a deleted panel cannot be recreated under the same id. The refusal that can be retried to success is the
    // stale one: the target changes elsewhere after the preview, apply is refused with nothing recorded, and
    // Re-preview then Apply goes through with the fresh fingerprints.
    test(
      `HEL-2043 patch: stale refusal, re-preview, successful retry, at ${tag}`,
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        const world = await openProposalConversation(page, request, {
          kind: "patch",
          label: `patch-stale-${tag}`,
          theme,
          ...viewport,
        });
        const applies = countApplies(page);
        const card = page.locator(CARD);
        await expect(card.getByText(`Update panel · Renamed patch-stale-${tag}`)).toBeVisible();

        const changed = await request.patch(`/api/panels/${world.panelId}`, {
          headers: { [CSRF_HEADER]: "1" },
          data: { title: "Changed elsewhere" },
        });
        expect(changed.status()).toBeLessThan(300);

        await card.getByRole("button", { name: "Apply" }).click();
        await expect(card.getByText(/changed since this preview/)).toBeVisible();
        await expect(card.getByRole("button", { name: "Apply" })).toHaveCount(0);
        expect(applies()).toBe(1);

        await card.getByRole("button", { name: "Re-preview" }).click();
        await card.getByRole("button", { name: "Apply" }).click();
        await expect(card.getByText("Applied")).toBeVisible();
        expect(applies()).toBe(2);

        await page.reload();
        await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
      },
    );
  }
}
