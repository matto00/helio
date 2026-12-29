import { expect, test } from "@playwright/test";

import {
  THEMES,
  VIEWPORTS,
  countApplies,
  expectNoOverflow,
  openProposalConversation,
  shot,
} from "./support/hel2043-proposal-card";
import { cellsWhere } from "./support/nightly";

// HEL-2043 -- a dashboard proposal is reviewed, applied and rejected IN the conversation, the outcome is recorded by the
// real backend and survives a refresh. Apply, reject and a failed apply (a prewrite refusal that is retried after the
// reviewer removes the bad panel), each followed by a refresh, at 390x844 (dark) and 1280x800 (light). Transcripts are
// seeded through POST /api/assistant-conversations/:id/messages; no model call.

const CARD = ".proposal-card";

// One theme per size: nothing here reads a colour.
for (const viewport of VIEWPORTS) {
  // sweep: the card lays out differently on a phone
  for (const theme of cellsWhere(THEMES, (t) => (t === "light") === (viewport.width === 1280))) {
    const tag = `${viewport.width}px ${theme}`;

    test(
      `HEL-2043 dashboard: apply, then refresh, at ${tag}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        const world = await openProposalConversation(page, request, {
          kind: "dashboard",
          label: `dash-apply-${tag}`,
          theme,
          ...viewport,
        });
        const card = page.locator(CARD);
        await expect(card.getByRole("button", { name: "Apply" })).toBeVisible();
        await expect(card.getByText("Orders table").first()).toBeVisible();
        await expectNoOverflow(page);
        await shot(page, `dashboard-undecided-${theme}-${viewport.width}`);

        await card.getByRole("button", { name: "Apply" }).click();
        await expect(card.getByText("Applied")).toBeVisible();
        const link = card.getByRole("link", { name: world.dashboardName });
        await expect(link).toHaveAttribute("href", /\/dashboards\/[0-9a-f-]+$/);
        await expect(card.getByRole("button", { name: "Apply" })).toHaveCount(0);
        await shot(page, `dashboard-applied-${theme}-${viewport.width}`);

        await page.reload();
        await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
        await expect(
          page.locator(CARD).getByRole("link", { name: world.dashboardName }),
        ).toBeVisible();
        await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toHaveCount(0);
        await expectNoOverflow(page);
      },
    );

    test(
      `HEL-2043 dashboard: reject, then refresh, at ${tag}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        await openProposalConversation(page, request, {
          kind: "dashboard",
          label: `dash-reject-${tag}`,
          theme,
          ...viewport,
        });
        const card = page.locator(CARD);
        await card.getByRole("button", { name: "Reject" }).click();
        await expect(card.getByText("Rejected")).toBeVisible();
        await expect(card.getByRole("button", { name: "Apply" })).toHaveCount(0);
        await shot(page, `dashboard-rejected-${theme}-${viewport.width}`);

        await page.reload();
        await expect(page.locator(CARD).getByText("Rejected")).toBeVisible();
        await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toHaveCount(0);
      },
    );

    test(
      `HEL-2043 dashboard: failed apply, retry, then refresh, at ${tag}`,
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        const world = await openProposalConversation(page, request, {
          kind: "dashboard",
          label: `dash-fail-${tag}`,
          theme,
          badBinding: true,
          ...viewport,
        });
        const applies = countApplies(page);
        const card = page.locator(CARD);
        await expect(card.getByText("Bound Output not found in this workspace")).toBeVisible();
        await card.getByRole("button", { name: "Apply" }).click();
        await expect(card.getByRole("alert")).toContainText("Didn't apply");
        await expect(card.getByRole("button", { name: "Apply" })).toBeEnabled();
        await expect(card.getByRole("button", { name: "Reject" })).toBeEnabled();
        await shot(page, `dashboard-failed-${theme}-${viewport.width}`);

        // Refresh keeps the recorded failure, and it is still retryable.
        await page.reload();
        await expect(page.locator(CARD).getByRole("alert")).toContainText("Didn't apply");

        // The reviewer removes the bad panel and retries.
        await page.locator(CARD).getByRole("button", { name: "Remove panel Broken panel" }).click();
        await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
        await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
        await expect(
          page.locator(CARD).getByRole("link", { name: world.dashboardName }),
        ).toBeVisible();
        // One request per click: the refused first apply and the retry.
        expect(applies()).toBe(2);

        await page.reload();
        await expect(page.locator(CARD).getByText("Applied")).toBeVisible();
        await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toHaveCount(0);
      },
    );
  }
}
