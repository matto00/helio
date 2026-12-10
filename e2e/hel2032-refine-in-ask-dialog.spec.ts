import { expect, test, type Page, type Route } from "@playwright/test";

import { evidencePath } from "./support/evidencePath";
import { VIEWPORTS, api, newUser, openDashboard, seedWorld } from "./support/hel1746-ask-ui";

// HEL-2032 -- "Refine with AI" opens in the ask's presentation (the shared BottomSheet at size md), and the dashboard toolbar
// has no conversation button. On a real build (C1, the seam):
//   * ONLY `POST /api/refinements` is faked, at the browser network seam (page.route), with a patch set built from THIS run's
//     real dashboard/panel ids. The review page's preview, the apply and the undo run against the REAL backend, and the panel
//     title is read back over the API after each.
//   * the toolbar carries no "Open assistant" at 1280px and 390px; conversations stay reachable (the desktop rail; on a phone
//     Home > Open assistant > Browse all conversations).
// Throwaway users are registered over the API (plain addresses), set to beta by exact id, and deleted by exact id in the run's
// global teardown. Evidence screenshots go to evidencePath("HEL-2032", ...).

const REFINED_TITLE = "Orders (refined by HEL-2032)";

const refineDialog = (page: Page) => page.getByRole("dialog", { name: "Refine with AI" });
const kebab = (page: Page) => page.getByRole("button", { name: "Dashboard actions" });

async function openRefine(page: Page) {
  await kebab(page).click();
  await page.getByRole("menuitem", { name: "Refine with AI" }).click();
  await expect(refineDialog(page)).toBeVisible();
}

async function panelTitles(page: Page, dashboardId: string): Promise<string[]> {
  const res = await page.request.get(`/api/dashboards/${dashboardId}/panels`);
  expect(res.status()).toBe(200);
  const body = (await res.json()) as { items: Array<{ title: string }> };
  return body.items.map((panel) => panel.title);
}

for (const theme of ["light", "dark"] as const) {
  for (const viewport of VIEWPORTS) {
    const tag = `${theme} ${viewport.name}`;

    test(`refine: the ask's dialog, no toolbar conversation button, retry, result, review, apply, undo (${tag})`, async ({
      page,
      request,
    }) => {
      test.setTimeout(240_000);
      await page.setViewportSize({ width: viewport.width, height: viewport.height });
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await newUser(page, request, `refine-${theme}-${viewport.name}`, "beta");
      const world = await seedWorld(page.request, `refine ${tag}`);
      const shot = (name: string) =>
        page.screenshot({
          path: evidencePath("HEL-2032", `${name}-${theme}-${viewport.name}.png`),
        });

      // The patch set names this dashboard's real panel: a title update the real preview/apply/undo can run.
      const patchSet = {
        summary: "Rename the Orders panel",
        edits: [
          {
            target: { kind: "panel", id: world.panelIds[0] },
            op: "update",
            patch: { title: REFINED_TITLE },
          },
        ],
      };
      const bodies: unknown[] = [];
      let release: () => void = () => {};
      const gate = new Promise<void>((resolve) => {
        release = resolve;
      });
      await page.route("**/api/refinements", async (route: Route) => {
        bodies.push(route.request().postDataJSON());
        if (bodies.length === 1) {
          await route.fulfill({
            status: 500,
            contentType: "application/json",
            body: JSON.stringify({ message: "The service had a problem." }),
          });
          return;
        }
        await gate;
        await route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({ patchSet, conversationId: "conv-hel2032" }),
        });
      });

      await openDashboard(page, world.dashboardId);

      // The toolbar has no conversation button (any width); the kebab with Refine is there.
      await expect(page.getByRole("button", { name: "Open assistant" })).toHaveCount(0);
      await expect(kebab(page)).toBeVisible();
      await shot("toolbar");

      // Opens in the ask's presentation: a 540px centred dialog on desktop, the full-width sheet on a phone.
      await openRefine(page);
      const dialog = refineDialog(page);
      await expect(page.locator(".refinement-drawer")).toHaveCount(0);
      await expect(dialog).toHaveClass(/ui-modal--md/);
      await expect(dialog).toHaveClass(/bottom-sheet/);
      // Settled width (the entrance animation scales the dialog): 540px on desktop, the viewport on a phone.
      await expect
        .poll(async () => Math.round((await dialog.boundingBox())?.width ?? 0))
        .toBe(viewport.name === "desktop" ? 540 : viewport.width);
      const field = dialog.getByRole("textbox", { name: "Describe a change" });
      await expect(field).toBeFocused();
      await shot("idle");

      // Closing returns focus to the toolbar's kebab (the opener unmounted with its menu).
      await page.keyboard.press("Escape");
      await expect(dialog).toBeHidden();
      await expect(kebab(page)).toBeFocused();
      await openRefine(page);

      // Error state (a 5xx offers the banner retry), then the retry re-sends the same message.
      await field.fill("Rename the Orders panel");
      await dialog.getByRole("button", { name: "Propose changes" }).click();
      const banner = dialog.locator(".inline-error--banner");
      await expect(banner).toContainText("The service had a problem.");
      await expect(field).toHaveValue("Rename the Orders panel");
      await shot("error");
      await banner.getByRole("button", { name: /retry/i }).click();

      // Loading state: the submit carries the spinner and is disabled, the status region says so.
      const submit = dialog.getByRole("button", { name: /Composing your patch set/ });
      await expect(submit).toBeDisabled();
      await expect(dialog.locator("p[role=status]")).toHaveText("Composing your patch set…");
      await shot("loading");
      release();

      // Result: the thread, then Review & apply. Two POSTs, the same body.
      const review = dialog.getByRole("button", { name: "Review & apply" });
      await expect(review).toBeVisible();
      await expect(dialog.getByText("Rename the Orders panel").first()).toBeVisible();
      expect(bodies).toHaveLength(2);
      expect(bodies[1]).toEqual(bodies[0]);
      expect(bodies[0]).toMatchObject({
        target: { kind: "dashboard", id: world.dashboardId },
        message: "Rename the Orders panel",
      });
      // Nothing was written by the proposal itself.
      expect(await panelTitles(page, world.dashboardId)).not.toContain(REFINED_TITLE);
      await shot("result");

      // Review & apply hands the patch set to the review page; apply and undo run against the real backend.
      await review.click();
      await expect(page).toHaveURL(/\/patch-sets\/review$/);
      await page.getByRole("button", { name: "Accept & apply" }).click();
      const toasts = page.getByLabel("Notifications");
      await expect(toasts.getByText("Applied.")).toBeVisible({ timeout: 30_000 });
      await expect.poll(() => panelTitles(page, world.dashboardId)).toContain(REFINED_TITLE);
      await shot("applied");
      await page.getByRole("button", { name: "Undo" }).click();
      await expect(toasts.getByText("Undone.")).toBeVisible({ timeout: 30_000 });
      await expect.poll(() => panelTitles(page, world.dashboardId)).not.toContain(REFINED_TITLE);
      expect(await panelTitles(page, world.dashboardId)).toContain("Orders");
      await api(page.request, "get", `/api/dashboards/${world.dashboardId}/panels`, undefined, 200);
    });
  }
}

test("conversations stay reachable on desktop: the rail's Assistant link, with no toolbar button", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 1280, height: 800 });
  await newUser(page, request, "rail-desktop", "beta");
  const world = await seedWorld(page.request, "rail desktop");
  await openDashboard(page, world.dashboardId);
  await expect(page.getByRole("button", { name: "Open assistant" })).toHaveCount(0);
  await page.locator(".app-rail").getByRole("link", { name: "Assistant" }).click();
  await expect(page).toHaveURL(/\/chat$/);
  await expect(page.getByRole("main").getByRole("textbox", { name: "Message" })).toBeVisible();
});

test("conversations stay reachable on a phone: Home, Open assistant, Browse all conversations", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 390, height: 844 });
  await newUser(page, request, "rail-phone", "beta");
  const world = await seedWorld(page.request, "rail phone");
  await openDashboard(page, world.dashboardId);
  await expect(page.getByRole("button", { name: "Open assistant" })).toHaveCount(0);
  await page.locator(".bottom-nav").getByRole("link", { name: "Home" }).click();
  await expect(page).toHaveURL(/\/home$/);
  await page.getByRole("button", { name: "Open assistant" }).click();
  await page.getByRole("link", { name: /Browse all conversations/ }).click();
  await expect(page).toHaveURL(/\/chat$/);
  await expect(page.getByRole("main").getByRole("textbox", { name: "Message" })).toBeVisible();
});
