import { expect, test, type Browser } from "@playwright/test";

import { askFixture, fakeAsk } from "./support/askFixtures";
import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setUserTierForTest } from "./support/historySeed";
import { cellsWhere } from "./support/nightly";
import {
  QUESTION,
  VIEWPORTS,
  type Viewport,
  api,
  seedWorld,
  newUser,
  drawer,
  askField,
  openAskByKeyboard,
  openDashboard,
} from "./support/hel1746-ask-ui";

// HEL-1746 -- the ask UI on the dashboard and the Output sheet, on a real build (C1, the seam):
//   * ONLY the `/ask` response is faked, at the browser network seam (page.route), with the committed
//     `shared-test-fixtures/ask/*.json` bodies, schema-validated here and asserted equal to what the real routes write by the
//     backend's AskSeamSpec. The pin POST, the panel placement and everything after run against the REAL backend.
//   * HEL-1743 (render triggers) is parked: a pinned insight appears PLACED in its not-yet-rendered state. No render, no seed.
//   * the panel ask drawer is driven by keyboard only (HEL-2031: the panel's menu on desktop, the detail-modal button on a phone),
//     and the drawer's rendered width is measured (540px on desktop, the viewport width on a phone: jest stubs CSS, C2).
// Throwaway users are registered over the API (plain addresses), set to beta by exact id, and deleted by exact id in the run's
// global teardown. Evidence screenshots go to evidencePath("HEL-1746", ...).

async function collaborator(
  browser: Browser,
  baseURL: string | undefined,
  viewport: Viewport,
  theme: string,
) {
  const context = await browser.newContext({ baseURL, viewport });
  await context.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  const page = await context.newPage();
  return { context, page };
}

for (const theme of ["light", "dark"] as const) {
  // sweep: desktop and phone use different surfaces; no colour is read
  for (const viewport of cellsWhere(
    VIEWPORTS,
    (v) => (v.name === "desktop") === (theme === "light"),
  )) {
    const tag = `${theme} ${viewport.name}`;

    test(
      `ask: a viewer sees no pin, a free user sees the upsell and sends no ask, and the error states (${tag})`,
      {
        tag: "@nightly",
      },
      async ({ page, request, browser, baseURL }) => {
        test.setTimeout(240_000);
        await page.setViewportSize({ width: viewport.width, height: viewport.height });
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
        await newUser(page, request, `owner2-${theme}-${viewport.name}`, "beta");
        const world = await seedWorld(request, `${tag} viewers`);

        // Error states, on the owner's drawer: each shows its own copy and keeps the question (fixtures, validated against their schemas).
        const script = [
          { status: 200, body: askFixture("ask-200-no-pin.json", world) },
          { status: 422, body: askFixture("ask-422-ungrounded.json", world) },
          { status: 422, body: askFixture("ask-422-truncated.json", world) },
          { status: 503, body: { message: "unavailable" } },
          { status: 200, body: askFixture("ask-200-no-pin.json", world) },
        ];
        const seam = await fakeAsk(page, (n) => script[Math.min(n, script.length - 1)]);
        await openDashboard(page, world.dashboardId);
        await openAskByKeyboard(page, viewport);
        await expect(drawer(page)).toBeVisible();
        // The drawer moves focus to the field after it opens; typing before that would be lost.
        await expect(askField(page)).toBeFocused();
        await page.keyboard.type(QUESTION);
        await page.keyboard.press("Enter");
        const answer = drawer(page).getByRole("region", { name: "Answer" });
        await expect(answer.getByRole("button", { name: /^Source: amount/ })).toHaveCount(1);
        // `pin: null` (the response a viewer gets): no pin action. The server half is AskSeamSpec's viewer case.
        await expect(drawer(page).getByRole("button", { name: /pin/i })).toHaveCount(0);
        const submit = drawer(page).getByRole("button", { name: "Ask", exact: true });
        await submit.click();
        await expect(
          drawer(page).getByText("Couldn't ground an answer in this data."),
        ).toBeVisible();
        await expect(drawer(page)).not.toContainText("not backed");
        await page.screenshot({
          path: evidencePath("HEL-1746", `ask-ungrounded-${theme}-${viewport.name}.png`),
        });
        await submit.click();
        await expect(
          drawer(page).getByText("That answer ran out of room. Try a narrower question."),
        ).toBeVisible();
        await submit.click();
        await expect(drawer(page).getByText("Ask is unavailable right now.")).toBeVisible();
        await expect(askField(page)).toHaveValue(QUESTION);
        await page.screenshot({
          path: evidencePath("HEL-1746", `ask-unavailable-${theme}-${viewport.name}.png`),
        });
        await drawer(page).getByRole("button", { name: "Retry" }).click();
        await expect(answer).toBeVisible();
        expect(seam.requests.map((r) => r.body)).toEqual(Array(5).fill({ question: QUESTION }));

        // The viewer: a beta user holding a PIPELINE viewer grant. (A dashboard-only grantee cannot open the dashboard in the shell:
        // `GET /api/dashboards` lists owned dashboards only, so the viewer's Ask is the Output sheet's.)
        const viewer = await collaborator(browser, baseURL, viewport, theme);
        await registerUser(viewer.context.request, {
          prefix: "hel1746",
          label: `viewer-${theme}-${viewport.name}`,
          displayName: "HEL-1746",
          logEmail: false,
        });
        const viewerId = await currentUserId(viewer.context.request);
        setUserTierForTest(viewerId, "beta");
        await api(
          request,
          "post",
          `/api/pipelines/${world.pipeline}/permissions`,
          { granteeId: viewerId, role: "viewer" },
          201,
        );
        await fakeAsk(viewer.page, () => ({
          status: 200,
          body: askFixture("ask-200-no-pin.json", world),
        }));
        await viewer.page.goto(`/pipelines/${world.pipeline}`);
        await viewer.page.getByRole("button", { name: "Open Orders table output" }).click();
        const viewerSheet = viewer.page.getByRole("dialog", { name: "Orders table", exact: true });
        await expect(viewerSheet).toBeVisible();
        await viewerSheet.getByText("Ask about this Output").click();
        await askField(viewerSheet).fill(QUESTION);
        await viewer.page.keyboard.press("Enter");
        await expect(
          viewerSheet
            .getByRole("region", { name: "Answer" })
            .getByRole("button", { name: /^Source: amount/ }),
        ).toHaveCount(1);
        await expect(viewerSheet.getByRole("button", { name: /pin/i })).toHaveCount(0);
        // Bring the answer (and the absence of a pin under it) into frame before the capture.
        await viewerSheet.getByRole("region", { name: "Answer" }).scrollIntoViewIfNeeded();
        await viewer.page.screenshot({
          path: evidencePath("HEL-1746", `ask-viewer-${theme}-${viewport.name}.png`),
        });
        await viewer.context.close();

        // The free-tier user (left as registered): the upsell in place of the field, and zero ask requests.
        const free = await collaborator(browser, baseURL, viewport, theme);
        const freeCredentials = await registerUser(free.context.request, {
          prefix: "hel1746",
          label: `free-${theme}-${viewport.name}`,
          displayName: "HEL-1746",
          logEmail: false,
        });
        console.log(
          `[HEL-1746 e2e] free user ${await currentUserId(free.context.request)} left on the free tier`,
        );
        void freeCredentials;
        let freeAsks = 0;
        free.page.on("request", (r) => {
          if (/\/ask$/.test(new URL(r.url()).pathname)) freeAsks += 1;
        });
        // The free user has no dashboard of the owner's, so open Ask on a board of their own with an Output panel
        // (HEL-2031: the entry is the panel's, so the board needs one).
        const freeWorld = await seedWorld(free.context.request, `${tag} free`);
        await openDashboard(free.page, freeWorld.dashboardId);
        await openAskByKeyboard(free.page, viewport);
        await expect(drawer(free.page)).toBeVisible();
        await expect(
          drawer(free.page).getByText(/Asking about your data is on the beta plan\./),
        ).toBeVisible();
        await expect(
          drawer(free.page).getByRole("link", { name: /Request Beta access/ }),
        ).toHaveAttribute("href", "/settings#beta-access");
        await expect(askField(free.page)).toHaveCount(0);
        await free.page.screenshot({
          path: evidencePath("HEL-1746", `ask-upsell-${theme}-${viewport.name}.png`),
        });
        expect(freeAsks).toBe(0);
        await free.context.close();
      },
    );
  }
}
