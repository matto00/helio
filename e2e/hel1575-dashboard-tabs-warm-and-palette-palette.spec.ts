import { expect, test } from "@playwright/test";
import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { setUserTierForTest } from "./support/historySeed";
import { loginThenIsolate } from "./support/isolateLivePage";
import {
  askFromPalette,
  AUTH,
  expectTableRendered,
  seedWorkspace,
  stubConverse,
  VIEWPORT,
} from "./support/hel1575-dashboard-tabs";

// HEL-1575 -- dashboard tabs (open/replace/close/reorder, warm cache, logout wipe) and the palette ask box.
// One of the `hel1575-dashboard-tabs-*.spec.ts` parts (HEL-1789 split the spec so CI's file-level sharding can place them on
// different legs); the shared helpers, the seeding and the rationale live in support/hel1575-dashboard-tabs.ts.
// Every test registers its own user and seeds its own dashboards, so the parts share no state.

test.describe.configure({ mode: "parallel" });

test.describe("HEL-1575 palette box and ask handoff", () => {
  test.setTimeout(120_000);

  test("the Search, jump, or ask box opens the palette", async ({ page, request }) => {
    await page.setViewportSize(VIEWPORT);
    await registerAndLogin(page, request, AUTH);
    const ws = await seedWorkspace(request);
    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expectTableRendered(page, "Tabs A");
    const box = page.getByRole("button", { name: "Search, jump, or ask" });
    await expect(box).toBeVisible();
    await expect(box).toHaveAttribute("aria-keyshortcuts", /^(Control|Meta)\+K$/);
    await box.click();
    const search = page.getByRole("dialog").getByRole("combobox", { name: "Search commands" });
    await expect(search).toBeVisible();
    await expect(search).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(search).toBeHidden();
  });

  test("Ask the assistant hands the text to /chat and sends exactly one converse request", async ({
    page,
    request,
  }) => {
    await page.setViewportSize(VIEWPORT);
    const credentials = await registerUser(request, {
      prefix: "hel1575ask",
      displayName: "HEL-1575",
    });
    const userId = await currentUserId(request);
    console.log(
      `[HEL-1575 e2e] created user ${userId}; tier set for ${setUserTierForTest(userId, "beta")}`,
    );
    await loginThenIsolate(page, credentials);
    const ws = await seedWorkspace(request, ["Tabs A"]);

    // No real Claude call, no quota: the converse route is answered here. Conversation creation stays real.
    const converseBodies = await stubConverse(page);

    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expectTableRendered(page, "Tabs A");
    await page.getByRole("button", { name: "Search, jump, or ask" }).click();
    const search = page.getByRole("dialog").getByRole("combobox", { name: "Search commands" });
    await search.fill("zzqx show me revenue by region");
    const ask = page.getByRole("option", {
      name: /Ask the assistant: "zzqx show me revenue by region"/,
    });
    await expect(ask).toBeVisible();
    // The Ask action is the last one in the list.
    const options = page.getByRole("dialog").getByRole("option");
    await expect(options.last()).toHaveText(/Ask the assistant/);
    await ask.click();

    await expect(page).toHaveURL(/\/chat$/);
    await expect(page.getByText("stubbed reply")).toBeVisible();
    await page.waitForTimeout(1_000);
    expect(converseBodies).toEqual(["zzqx show me revenue by region"]);
  });

  test("Ask the assistant while already on /chat sends once per ask, and a reload sends nothing", async ({
    page,
    request,
  }) => {
    await page.setViewportSize(VIEWPORT);
    const credentials = await registerUser(request, {
      prefix: "hel1575chat",
      displayName: "HEL-1575",
    });
    const userId = await currentUserId(request);
    console.log(
      `[HEL-1575 e2e] created user ${userId}; tier set for ${setUserTierForTest(userId, "beta")}`,
    );
    await loginThenIsolate(page, credentials);
    const converseBodies = await stubConverse(page);
    const creates: string[] = [];
    page.on("request", (r) => {
      const url = new URL(r.url());
      if (r.method() === "POST" && url.pathname === "/api/assistant-conversations") {
        creates.push(url.pathname);
      }
    });

    await page.goto("/chat");
    await expect(page.getByLabel("Message")).toBeVisible();
    await askFromPalette(page, "zzqx first question");
    await expect(page.getByText("stubbed reply")).toBeVisible();
    expect(converseBodies).toEqual(["zzqx first question"]);
    expect(creates).toHaveLength(1);

    // Already on /chat: the same route, no remount -- the hand-off must still be honoured, once.
    await askFromPalette(page, "zzqx second question");
    await expect
      .poll(() => converseBodies)
      .toEqual(["zzqx first question", "zzqx second question"]);
    await page.waitForTimeout(2_000);
    expect(creates).toHaveLength(2);
    expect(converseBodies).toHaveLength(2);

    // The hand-off is consumed: a reload must not replay it.
    await page.reload();
    await expect(page.getByLabel("Message")).toBeVisible();
    await page.waitForTimeout(2_500);
    expect(creates).toHaveLength(2);
    expect(converseBodies).toHaveLength(2);
  });
});
