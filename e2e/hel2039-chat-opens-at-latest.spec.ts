import { expect, type APIRequestContext, type Page, test } from "@playwright/test";

import { gotoAndAwaitAppBoot } from "./support/appBootWait";
import { currentUserId, registerUser } from "./support/auth";
import {
  buildTranscript,
  createConversation,
  detailBody,
  geometry,
  inView,
  lastMessageText,
  stubConversationRead,
} from "./support/hel2039-chat-latest";
import { setUserTierForTest } from "./support/historySeed";
import { loginThenIsolate } from "./support/isolateLivePage";

// HEL-2039 -- opening or switching to an assistant conversation must land on its latest message with the composer in
// view, keep it there while content below grows late, follow a new turn only while the reader is near the bottom, and
// on phones rest with the Send button clear of the floating bottom nav (HEL-785). Real layout, no model call: the
// conversation read is a stub carrying a long transcript, the converse route is held and fulfilled here.
//
// Red/green on the pre-fix code is recorded per case in the change's probe.md. A case green on main is labelled GUARD in
// its title (it cannot fail on today's code; the mutation that turns it red is named in the case).

async function betaUser(page: Page, request: APIRequestContext, theme?: "light" | "dark") {
  const credentials = await registerUser(request, { prefix: "hel2039", displayName: "HEL-2039" });
  setUserTierForTest(await currentUserId(request), "beta");
  await loginThenIsolate(page, credentials);
  if (theme) {
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  }
}

async function expectAtLatest(page: Page, text: string) {
  await page.getByText(text, { exact: true }).waitFor();
  await expect
    .poll(
      async () => {
        const g = await geometry(page, text);
        return inView(g, g.message) && inView(g, g.composer);
      },
      { timeout: 5_000, message: `"${text}" and the composer are inside the visible scroll area` },
    )
    .toBe(true);
}

async function heldConverse(page: Page) {
  let release: (body: string) => void = () => undefined;
  const gate = new Promise<string>((resolve) => {
    release = resolve;
  });
  let requested: () => void = () => undefined;
  const sent = new Promise<void>((resolve) => {
    requested = resolve;
  });
  await page.route("**/api/assistant-conversations/*/converse", async (route) => {
    requested();
    await route.fulfill({ status: 200, contentType: "application/json", body: await gate });
  });
  return { sent, release };
}

test.describe("HEL-2039 assistant chat opens at the latest message", () => {
  test.setTimeout(90_000);

  test("GUARD desktop: opening a long conversation lands on its latest message (mutation: never scroll)", async ({
    page,
    request,
  }) => {
    await betaUser(page, request);
    const id = await createConversation(request, "HEL-2039 A");
    await stubConversationRead(page, id, "HEL-2039 A", buildTranscript("A"));
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto("/chat");
    await expectAtLatest(page, lastMessageText("A"));
  });

  test("desktop: switching to a second conversation with the same turn count lands on its latest message", async ({
    page,
    request,
  }) => {
    await betaUser(page, request);
    const a = await createConversation(request, "HEL-2039 first");
    const b = await createConversation(request, "HEL-2039 second");
    await stubConversationRead(page, a, "HEL-2039 first", buildTranscript("A"));
    await stubConversationRead(page, b, "HEL-2039 second", buildTranscript("B"));
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto("/chat");
    await expectAtLatest(page, lastMessageText("B"));
    await page.getByText("HEL-2039 first", { exact: true }).first().click();
    await expectAtLatest(page, lastMessageText("A"));
    await page.getByText("HEL-2039 second", { exact: true }).first().click();
    await expectAtLatest(page, lastMessageText("B"));
  });

  test("desktop: content that grows below the last message late keeps the page at the bottom (synthetic growth)", async ({
    page,
    request,
  }) => {
    await betaUser(page, request);
    const id = await createConversation(request, "HEL-2039 A");
    await stubConversationRead(page, id, "HEL-2039 A", buildTranscript("A"));
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto("/chat");
    await expectAtLatest(page, lastMessageText("A"));
    // No real late-loading element exists on this page (the model label renders from the id before /api/assistant-models
    // answers), so the growth is appended inside the panel root, below the transcript and above the composer.
    await page.evaluate(() => {
      const filler = document.createElement("div");
      filler.setAttribute("data-testid", "hel2039-late-growth");
      filler.style.height = "480px";
      document
        .querySelector(".active-conversation-panel__transcript")
        ?.insertAdjacentElement("afterend", filler);
    });
    await expectAtLatest(page, lastMessageText("A"));
  });

  test("desktop: a new turn does not move a reader who scrolled up", async ({ page, request }) => {
    await betaUser(page, request);
    const id = await createConversation(request, "HEL-2039 A");
    const reads = await stubConversationRead(page, id, "HEL-2039 A", buildTranscript("A"));
    const converse = await heldConverse(page);
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto("/chat");
    await expectAtLatest(page, lastMessageText("A"));
    await page.getByLabel("Message").fill("zzqx a follow-up question");
    await page.getByRole("button", { name: "Send" }).click();
    await converse.sent;
    await page.evaluate(() => {
      (document.querySelector(".app-content") as HTMLElement).scrollTop = 1200;
    });
    await page.waitForTimeout(300);
    const before = (await geometry(page, lastMessageText("A"))).container.scrollTop;
    expect(before).toBeGreaterThan(1000);
    const next = [
      ...reads.current(),
      {
        role: "user" as const,
        content: [{ blockType: "text" as const, text: "zzqx a follow-up question" }],
      },
      {
        role: "assistant" as const,
        content: [{ blockType: "text" as const, text: "NEWTURN reply" }],
      },
    ];
    reads.setTranscript(next);
    converse.release(JSON.stringify(detailBody(id, "HEL-2039 A", next)));
    await page.getByText("NEWTURN reply", { exact: true }).waitFor({ state: "attached" });
    await page.waitForTimeout(500);
    const after = (await geometry(page, "NEWTURN reply")).container.scrollTop;
    expect(Math.abs(after - before)).toBeLessThanOrEqual(4);
  });

  test("GUARD desktop: a new turn at the bottom scrolls into view (mutation: drop the follow-at-bottom scroll)", async ({
    page,
    request,
  }) => {
    await betaUser(page, request);
    const id = await createConversation(request, "HEL-2039 A");
    const reads = await stubConversationRead(page, id, "HEL-2039 A", buildTranscript("A"));
    const converse = await heldConverse(page);
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto("/chat");
    await expectAtLatest(page, lastMessageText("A"));
    await page.getByLabel("Message").fill("zzqx a follow-up question");
    await page.getByRole("button", { name: "Send" }).click();
    await converse.sent;
    const long = ("NEWTURN reply. " + "A longer answer line that wraps. ".repeat(8)).trim();
    const next = [
      ...reads.current(),
      {
        role: "user" as const,
        content: [{ blockType: "text" as const, text: "zzqx a follow-up question" }],
      },
      { role: "assistant" as const, content: [{ blockType: "text" as const, text: long }] },
    ];
    reads.setTranscript(next);
    converse.release(JSON.stringify(detailBody(id, "HEL-2039 A", next)));
    await expectAtLatest(page, long);
  });

  test("phone 375: switching to a second conversation with the same turn count lands on its latest message", async ({
    page,
    request,
  }) => {
    await betaUser(page, request);
    const a = await createConversation(request, "HEL-2039 first");
    const b = await createConversation(request, "HEL-2039 second");
    await stubConversationRead(page, a, "HEL-2039 first", buildTranscript("A"));
    await stubConversationRead(page, b, "HEL-2039 second", buildTranscript("B"));
    await page.setViewportSize({ width: 375, height: 812 });
    await gotoAndAwaitAppBoot(page, "/chat");
    await expectAtLatest(page, lastMessageText("B"));
    await page.getByRole("button", { name: /^Switch assistant/i }).click();
    await page.getByRole("dialog").getByText("HEL-2039 first", { exact: true }).click();
    await expectAtLatest(page, lastMessageText("A"));
    const g = await geometry(page, lastMessageText("A"));
    expect(g.sendCentreHit, `element at the Send button centre: ${g.hitTag}`).toBe("send");
  });

  for (const theme of ["light", "dark"] as const) {
    for (const size of [
      { width: 375, height: 812 },
      { width: 430, height: 932 },
    ]) {
      // GUARD (green on main: HEL-1605's scroll-padding already clears the nav). Mutation that turns it red (run once,
      // 375 light): `.app-content { padding-bottom: 0 }` in App.mobile.css, so the rest position leaves the composer at
      // the scrollport's bottom edge; the hit-test at the Send centre then returns `NAV.bottom-nav`.
      test(`GUARD phone ${size.width} ${theme}: latest message and composer in view, Send button is the element at its centre`, async ({
        page,
        request,
      }) => {
        await betaUser(page, request, theme);
        const id = await createConversation(request, "HEL-2039 A");
        await stubConversationRead(page, id, "HEL-2039 A", buildTranscript("A"));
        await page.setViewportSize(size);
        await gotoAndAwaitAppBoot(page, "/chat");
        await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
        await expectAtLatest(page, lastMessageText("A"));
        const g = await geometry(page, lastMessageText("A"));
        expect(g.sendCentreHit, `element at the Send button centre: ${g.hitTag}`).toBe("send");
      });
    }
  }
});
