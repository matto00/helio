import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { expect, type Page, test } from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { setUserTierForTest } from "./support/historySeed";
import { loginThenIsolate } from "./support/isolateLivePage";

// HEL-2038 -- a converse request that is cut off (no response at all, or the 503 CONVERSE_TIMEOUT body) must not end in a
// bare "Network Error": the chat keeps showing that the assistant is working, picks up the saved reply by polling the
// conversation (no manual refresh), and sends the message exactly once. No real model call and no quota: the converse
// route is answered (aborted, or 503) here, and the saved reply is served by a stub of the conversation read. Conversation
// creation stays real. Both send paths are covered (the composer and the command palette's auto-send).

const REPLY = "Built it. The dashboard is ready.";
const QUESTION = "zzqx build me a revenue dashboard";
const WORKING = "The assistant is still working…";
const TIMEOUT_BODY = readFileSync(
  resolve(__dirname, "../shared-test-fixtures/converse-timeout/response.json"),
  "utf8",
);

interface Recorded {
  converseBodies: Array<{ message: string; idempotencyKey: string }>;
  readsAfterConverse: number;
}

/** Cuts the converse request off ("abort") or answers the shared 503 body ("timeout"); the third conversation read after
 *  it (the thunk's immediate reconcile, then two 3 s polls) returns the saved turn. */
async function stubCutOff(page: Page, mode: "abort" | "timeout"): Promise<Recorded> {
  const recorded: Recorded = { converseBodies: [], readsAfterConverse: 0 };
  await page.route("**/api/assistant-conversations/*/converse", async (route) => {
    recorded.converseBodies.push(
      route.request().postDataJSON() as { message: string; idempotencyKey: string },
    );
    if (mode === "abort") await route.abort("failed");
    else await route.fulfill({ status: 503, contentType: "application/json", body: TIMEOUT_BODY });
  });
  await page.route(/\/api\/assistant-conversations\/[^/?]+$/, async (route) => {
    if (route.request().method() !== "GET" || recorded.converseBodies.length === 0) {
      await route.fallback();
      return;
    }
    recorded.readsAfterConverse += 1;
    if (recorded.readsAfterConverse < 3) {
      await route.fallback();
      return;
    }
    const id = new URL(route.request().url()).pathname.split("/").pop();
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        id,
        title: "HEL-2038 saved turn",
        pinned: false,
        updatedAt: new Date().toISOString(),
        lastIdempotencyKey: recorded.converseBodies[0].idempotencyKey,
        transcript: [
          { role: "user", content: [{ blockType: "text", text: QUESTION }] },
          { role: "assistant", content: [{ blockType: "text", text: REPLY }] },
        ],
      }),
    });
  });
  return recorded;
}

async function betaUserOnChat(page: Page, request: Parameters<typeof registerUser>[0]) {
  const credentials = await registerUser(request, { prefix: "hel2038", displayName: "HEL-2038" });
  const userId = await currentUserId(request);
  console.log(`[HEL-2038 e2e] user ${userId}; tier set for ${setUserTierForTest(userId, "beta")}`);
  await loginThenIsolate(page, credentials);
}

async function expectRecovered(page: Page, recorded: Recorded) {
  await expect(page.getByText(WORKING)).toBeVisible();
  await expect(page.getByText(REPLY)).toBeVisible({ timeout: 30_000 });
  await expect(page.getByText(WORKING)).toBeHidden();
  await expect(page.getByText("Network Error")).toHaveCount(0);
  await expect(page.locator(".inline-error")).toHaveCount(0);
  await expect(page.getByText(REPLY)).toHaveCount(1);
  await page.waitForTimeout(1_000);
  expect(recorded.converseBodies).toHaveLength(1);
  expect(recorded.converseBodies[0].message).toBe(QUESTION);
}

test.describe.configure({ mode: "parallel" });

test.describe("HEL-2038 converse cut-off recovery", () => {
  test.setTimeout(90_000);

  test("composer: a cut-off send shows the working state, then the saved reply, with one converse request", async ({
    page,
    request,
  }) => {
    await betaUserOnChat(page, request);
    const recorded = await stubCutOff(page, "abort");
    await page.goto("/chat");
    await page.getByLabel("Message").fill(QUESTION);
    await page.getByRole("button", { name: "Send" }).click();
    await expectRecovered(page, recorded);
  });

  test("palette auto-send: the same recovery, with the working state shown and one converse request", async ({
    page,
    request,
  }) => {
    await betaUserOnChat(page, request);
    const recorded = await stubCutOff(page, "abort");
    await page.goto("/chat");
    await expect(page.getByLabel("Message")).toBeVisible();
    await page.keyboard.press("Control+k");
    const search = page.getByRole("dialog").getByRole("combobox", { name: "Search commands" });
    await search.fill(QUESTION);
    await page.getByRole("option", { name: `Ask the assistant: "${QUESTION}"` }).click();
    await expectRecovered(page, recorded);
  });

  test("composer: a 503 CONVERSE_TIMEOUT body recovers the same way, never as an error", async ({
    page,
    request,
  }) => {
    await betaUserOnChat(page, request);
    const recorded = await stubCutOff(page, "timeout");
    await page.goto("/chat");
    await page.getByLabel("Message").fill(QUESTION);
    await page.getByRole("button", { name: "Send" }).click();
    await expectRecovered(page, recorded);
  });
});
