import { expect, test, type Page } from "@playwright/test";

import { onScreen } from "./support/hel2043-open-over";

import {
  VIEWPORTS,
  clientNavigate,
  openProposalConversation,
  type SetupOptions,
} from "./support/hel2043-proposal-card";

// HEL-2043 (evaluation-3) -- the app learns of an applied proposal whether or not the card is on screen, and a delete the
// card applies leaves the lists the app already loaded. Everything navigates in-app (no reload), so the Redux store the
// apply changed is the one the next page reads.

const CARD = ".proposal-card";
const DESKTOP = VIEWPORTS[1];
const APPLY_ROUTE = /\/proposals\/[^/]+\/apply$/;

async function delayApplies(page: Page, ms: number) {
  await page.route(APPLY_ROUTE, async (route) => {
    await new Promise((resolve) => setTimeout(resolve, ms));
    await route.continue();
  });
}

const deletes: Array<{ edits: NonNullable<SetupOptions["edits"]>; startAt: string; what: string }> =
  [
    { edits: "delete-dashboard", startAt: "/dashboards", what: "dashboard" },
    { edits: "delete-pipeline", startAt: "/pipelines", what: "pipeline" },
    // A data source delete is not here: the Sources page reads its list on mount, so that case passes with the listener
    // unregistered and proves nothing (evaluation-4). The refresh matrix drives it (datasource-delete) and says so.
  ];

test.describe("HEL-2043 deletes and a card that is not on screen", () => {
  for (const { edits, startAt, what } of deletes) {
    test(`a ${what} deleted from the card is gone from the list the app already loaded`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      const world = await openProposalConversation(page, request, {
        kind: "patch",
        label: `refresh-${edits}`,
        theme: "light",
        edits,
        startAt,
        ...DESKTOP,
      });
      const doomed = world.extras.doomedName as string;
      const card = page.locator(CARD);
      await card.getByRole("button", { name: "Apply" }).click();
      await expect(card.getByText("Applied")).toBeVisible();
      await clientNavigate(page, startAt);
      // Not getByText: the toast and its live region still say "Deleted ... <name>"; and not the command palette (its recent-visit option for a deleted board is a separate, older gap).
      await expect(page.locator("a, button:not([role=option])", { hasText: doomed })).toHaveCount(
        0,
      );
    });
  }

  test("a panel create and delete from the card show on the loaded dashboard after the link", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    const world = await openProposalConversation(page, request, {
      kind: "patch",
      label: "refresh-panels",
      theme: "light",
      edits: "panel-create-delete",
      startOnDashboard: true,
      ...DESKTOP,
    });
    const card = page.locator(CARD);
    await card.getByRole("button", { name: "Apply" }).click();
    await expect(card.getByText("Applied")).toBeVisible();
    await card.getByRole("link").first().click();
    await expect(onScreen(page, world.extras.createdTitle as string).first()).toBeVisible();
    await expect(page.getByText("Total", { exact: true })).toHaveCount(0);
  });

  test("the reader leaves before a slow apply answers and opens the dashboard without the link", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    const world = await openProposalConversation(page, request, {
      kind: "patch",
      label: "refresh-leave",
      theme: "light",
      startOnDashboard: true,
      ...DESKTOP,
    });
    await delayApplies(page, 4000);
    await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
    await clientNavigate(page, `/dashboards/${world.dashboardId}`);
    await page.waitForTimeout(9000);
    await expect(onScreen(page, "Renamed refresh-leave").first()).toBeVisible({ timeout: 2000 });
    await expect(page.getByText("Orders", { exact: true })).toHaveCount(0);
  });

  test("the reader leaves while Applying and follows the link after it settled", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    const world = await openProposalConversation(page, request, {
      kind: "patch",
      label: "refresh-return",
      theme: "light",
      startOnDashboard: true,
      ...DESKTOP,
    });
    await delayApplies(page, 4000);
    await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
    const dashboardPath = `/dashboards/${world.dashboardId}`;
    await clientNavigate(page, dashboardPath);
    await page.waitForTimeout(9000);
    await clientNavigate(page, "/chat");
    await expect(page.locator(CARD).getByText("Applied")).toBeVisible({ timeout: 15_000 });
    await page.locator(CARD).getByRole("link").first().click();
    await expect(onScreen(page, "Renamed refresh-return").first()).toBeVisible();
    await expect(page.getByText("Orders", { exact: true })).toHaveCount(0);
  });
});
