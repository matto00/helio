import { expect, test } from "@playwright/test";

import { CSRF_HEADER } from "./support/auth";
import { onScreen } from "./support/hel2043-open-over";
import {
  VIEWPORTS,
  clientNavigate,
  dashboardToolUseId,
  openProposalConversation,
} from "./support/hel2043-proposal-card";

// HEL-2043 (skeptic-final-1) -- what the user SEES after the card's outcome link, by in-app navigation (no reload):
// the renamed panel on a dashboard the app already loaded, Undo from the toast and from the conversation, a dashboard
// applied in another tab (409) or after a lost response (poll) that must exist in the app, and a failed apply whose
// reason must be on screen beside the buttons, at both widths, with a proposal taller than the viewport.

const CARD = ".proposal-card";
const DESKTOP = VIEWPORTS[1];

test.describe("HEL-2043 outcome link and failure placement", () => {
  test("a panel rename applied from the card shows on the loaded dashboard, and Undo from the toast restores it", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await openProposalConversation(page, request, {
      kind: "patch",
      label: "follow-patch-toast",
      theme: "light",
      startOnDashboard: true,
      ...DESKTOP,
    });
    const card = page.locator(CARD);
    await card.getByRole("button", { name: "Apply" }).click();
    await expect(card.getByText("Applied")).toBeVisible();
    await card.getByRole("link").first().click();
    await expect(onScreen(page, "Renamed follow-patch-toast").first()).toBeVisible();
    await page.getByRole("button", { name: "Undo", exact: true }).click();
    await expect(page.getByText("Orders", { exact: true }).first()).toBeVisible();
    await expect(page.getByText("Renamed follow-patch-toast")).toHaveCount(0);
  });

  test("Undo clicked in the conversation, then the link, shows the restored panel", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await openProposalConversation(page, request, {
      kind: "patch",
      label: "follow-patch-undo-first",
      theme: "light",
      startOnDashboard: true,
      ...DESKTOP,
    });
    const card = page.locator(CARD);
    await card.getByRole("button", { name: "Apply" }).click();
    await expect(card.getByText("Applied")).toBeVisible();
    await card.getByRole("link").first().click();
    await expect(onScreen(page, "Renamed follow-patch-undo-first").first()).toBeVisible();
    await clientNavigate(page, "/chat");
    await page.getByRole("button", { name: "Undo", exact: true }).click();
    await expect(page.getByRole("button", { name: "Undo", exact: true })).toHaveCount(0);
    await page.locator(CARD).getByRole("link").first().click();
    await expect(page.getByText("Orders", { exact: true }).first()).toBeVisible();
    await expect(page.getByText("Renamed follow-patch-undo-first")).toHaveCount(0);
  });

  test("a dashboard applied in another tab (409 applied) opens as a dashboard, not 'Dashboard not found'", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    const world = await openProposalConversation(page, request, {
      kind: "dashboard",
      label: "follow-409",
      theme: "light",
      ...DESKTOP,
    });
    const card = page.locator(CARD);
    await expect(card.getByRole("button", { name: "Apply" })).toBeVisible();
    const other = await request.post(
      `/api/assistant-conversations/${world.conversationId}/proposals/${dashboardToolUseId}/apply`,
      {
        headers: { [CSRF_HEADER]: "1" },
        data: {
          proposal: {
            dashboardName: world.dashboardName,
            panels: [
              {
                title: "Orders table",
                type: "output",
                outputId: world.outputId,
                layout: { x: 0, y: 0, w: 6, h: 4 },
              },
            ],
          },
        },
      },
    );
    expect(other.status()).toBeLessThan(300);
    await card.getByRole("button", { name: "Apply" }).click();
    await expect(card.getByText("Applied")).toBeVisible();
    await card.getByRole("link", { name: world.dashboardName }).click();
    await expect(page.getByText("Dashboard not found")).toHaveCount(0);
    await expect(page.getByText("Orders table").first()).toBeVisible();
  });

  test("a dashboard whose apply response is lost, settled by the poll, opens as a dashboard", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    const world = await openProposalConversation(page, request, {
      kind: "dashboard",
      label: "follow-lost",
      theme: "light",
      ...DESKTOP,
    });
    await page.route(/\/proposals\/[^/]+\/apply$/, async (route) => {
      await route.fetch();
      await route.abort("connectionreset");
    });
    const card = page.locator(CARD);
    await card.getByRole("button", { name: "Apply" }).click();
    await expect(card.getByText("Applied")).toBeVisible({ timeout: 30_000 });
    await card.getByRole("link", { name: world.dashboardName }).click();
    await expect(page.getByText("Dashboard not found")).toHaveCount(0);
    await expect(page.getByText("Orders table").first()).toBeVisible();
  });

  for (const viewport of VIEWPORTS) {
    test(`a failed apply's reason is on screen beside the actions at ${viewport.width}px`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await openProposalConversation(page, request, {
        kind: "dashboard",
        label: `follow-failure-${viewport.width}`,
        theme: "light",
        badBinding: true,
        extraPanels: 12,
        ...viewport,
      });
      const card = page.locator(CARD);
      await card.getByRole("button", { name: "Apply" }).click();
      const alert = card.getByRole("alert");
      await expect(alert).toContainText("Didn't apply");
      await expect(alert).toBeInViewport();
      await expect(card.getByRole("button", { name: "Apply" })).toBeInViewport();

      await card.getByRole("button", { name: "Open full size" }).click();
      const dialog = page.getByRole("dialog");
      await dialog.getByRole("button", { name: "Apply" }).click();
      await expect(dialog.locator(".proposal-card__failure")).toBeInViewport();
    });
  }
});
