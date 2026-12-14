import { expect, type APIRequestContext, type Page, test } from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  createConversation,
  geometry,
  inView,
  stubConversationRead,
} from "./support/hel2039-chat-latest";
import {
  BLOCK_REPLY,
  MD_IMAGE_URL,
  measureGaps,
  measureWide,
  RAW_HTML_REPLY,
  RAW_IMAGE_URL,
  RICH_REPLY,
  rowTops,
  SOFT_BREAK_REPLY,
  turns,
  WIDE_REPLY,
} from "./support/hel2040-markdown";
import { setUserTierForTest } from "./support/historySeed";
import { loginThenIsolate } from "./support/isolateLivePage";

// HEL-2040 -- assistant replies render as sanitised markdown inside the bubble; user turns stay plain. Real layout and
// the real react-markdown (jest mocks it), no model call: the conversation read is a stub. Every case here is red on main
// (red-run.txt); none is a guard. The user-turn guard lives in jest. The `td` overflow-wrap mutation is red only at 1280px
// (at 390px the crushed table is wider than the bubble either way).

const ASSISTANT = ".message-turn--assistant .message-turn__markdown";

async function openChat(
  page: Page,
  request: APIRequestContext,
  transcript: ReturnType<typeof turns>,
  width = 1280,
) {
  const credentials = await registerUser(request, { prefix: "hel2040", displayName: "HEL-2040" });
  setUserTierForTest(await currentUserId(request), "beta");
  await loginThenIsolate(page, credentials);
  const id = await createConversation(request, "HEL-2040 md");
  await stubConversationRead(page, id, "HEL-2040 md", transcript);
  await page.setViewportSize({ width, height: 800 });
  await page.goto("/chat");
}

function recordRequests(page: Page): string[] {
  const urls: string[] = [];
  page.on("request", (r) => urls.push(r.url()));
  return urls;
}

test.describe("HEL-2040 assistant reply markdown", () => {
  test.setTimeout(90_000);

  test("renders the markdown element set with no raw syntax", async ({ page, request }) => {
    await openChat(page, request, turns(RICH_REPLY));
    const root = page.locator(ASSISTANT).first();
    await expect(root.locator("h2")).toHaveText("Heading two");
    await expect(root.locator("ul > li")).toHaveCount(2);
    await expect(root.locator("ol > li")).toHaveCount(2);
    await expect(root.locator("strong")).toHaveText("bold words");
    await expect(root.locator("em")).toHaveText("italic words");
    await expect(root.locator("p code")).toHaveText("inline code");
    await expect(root.locator("pre")).toContainText("const answer = 42;");
    await expect(root.locator("table th")).toHaveCount(2);
    const text = await root.innerText();
    expect(text).not.toContain("**");
    expect(text).not.toContain("##");
    expect(text).not.toContain("|");
  });

  test("links: https opens a new tab safely, an unsafe scheme is inert", async ({
    page,
    request,
  }) => {
    await openChat(page, request, turns(RICH_REPLY));
    const root = page.locator(ASSISTANT).first();
    const safe = root.getByRole("link", { name: "safe link" });
    await expect(safe).toHaveAttribute("href", "https://example.com");
    await expect(safe).toHaveAttribute("target", "_blank");
    expect(await safe.getAttribute("rel")).toMatch(/noopener/);
    expect(await safe.getAttribute("rel")).toMatch(/noreferrer/);
    await expect(root.getByText("bad link")).toBeVisible();
    await expect(root.locator('a[href^="javascript"]')).toHaveCount(0);
    await expect(root.getByRole("link", { name: "bad link" })).toHaveCount(0);
  });

  test("images are never rendered or fetched; raw HTML is shown as text, not parsed", async ({
    page,
    request,
  }) => {
    const urls = recordRequests(page);
    await openChat(page, request, turns(`${RICH_REPLY}\n\n${RAW_HTML_REPLY}`));
    const root = page.locator(ASSISTANT).first();
    await expect(root.locator("table")).toBeVisible();
    await expect(root.locator("img")).toHaveCount(0);
    await expect(root).toContainText("chart alt");
    // D5 probe result: react-markdown 10 without rehype-raw turns the raw node into literal text.
    await expect(root).toContainText("Raw tag follows:");
    await page.waitForTimeout(500);
    expect(urls.filter((u) => u.includes("hel2040-"))).toEqual([]);
  });

  for (const width of [390, 1280]) {
    test(`wide code and table scroll inside the bubble at ${width}px`, async ({
      page,
      request,
    }) => {
      const urls = recordRequests(page);
      await openChat(page, request, turns(WIDE_REPLY), width);
      await page.locator(ASSISTANT).first().locator("table").waitFor();
      const m = await measureWide(page);
      expect(m.preScrolls, "code block scrolls").toBe(true);
      expect(m.scrollerClass, "table is wrapped").toBe(true);
      expect(m.tableScrolls, "table scrolls").toBe(true);
      expect(m.bubbleRight).toBeLessThanOrEqual(m.transcriptRight + 1);
      expect(m.pageOverflow).toBeLessThanOrEqual(0);
      expect(urls.filter((u) => u.includes(MD_IMAGE_URL) || u.includes(RAW_IMAGE_URL))).toEqual([]);
    });
  }

  test("soft breaks render on two rows", async ({ page, request }) => {
    await openChat(page, request, turns(SOFT_BREAK_REPLY));
    await page.locator(`${ASSISTANT} p`).first().waitFor();
    const tops = await rowTops(page, `${ASSISTANT} p`);
    expect(tops.length).toBe(2);
  });

  test("blocks have no blank-line gaps between them", async ({ page, request }) => {
    await openChat(page, request, turns(BLOCK_REPLY));
    await page.locator(`${ASSISTANT} h2`).first().waitFor();
    const { gaps, limit } = await measureGaps(page);
    expect(gaps.length).toBeGreaterThan(3);
    for (const g of gaps) expect(g.gap, g.what).toBeLessThan(limit);
  });

  test("the fallback shows a two-line reply on two rows while the view chunk is held", async ({
    page,
    request,
  }) => {
    let release: () => void = () => undefined;
    const held = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route(/AssistantMarkdownView/, async (route) => {
      await held;
      await route.continue();
    });
    await openChat(page, request, turns(SOFT_BREAK_REPLY));
    const plain = page.locator(".message-turn--assistant .message-turn__plain").first();
    await expect(plain).toBeVisible();
    const tops = await rowTops(page, ".message-turn--assistant .message-turn__plain");
    expect(tops.length).toBeGreaterThanOrEqual(2);
    release();
    await page.locator(ASSISTANT).first().waitFor();
  });

  for (const theme of ["light", "dark"] as const) {
    for (const width of [390, 1280]) {
      test(`evidence: ${theme} ${width}px screenshot of a rendered reply`, async ({
        page,
        request,
      }) => {
        await openChat(page, request, turns(`${RICH_REPLY}\n\n${BLOCK_REPLY}`), width);
        await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
        await page.reload();
        await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
        await page.locator(ASSISTANT).first().locator("table").waitFor();
        await page.screenshot({ path: evidencePath("HEL-2040", `reply-${theme}-${width}.png`) });
      });
    }
  }

  test("a markdown conversation opens at its latest message with the composer in view", async ({
    page,
    request,
  }) => {
    const long = Array.from({ length: 20 }, (_, i) => [
      { role: "user" as const, content: [{ blockType: "text" as const, text: `q ${i}` }] },
      {
        role: "assistant" as const,
        content: [
          { blockType: "text" as const, text: `## Answer ${i}\n\n- one\n- two\n\n${RICH_REPLY}` },
        ],
      },
    ]).flat();
    const transcript = [
      ...long,
      { role: "assistant" as const, content: [{ blockType: "text" as const, text: "LAST-MD" }] },
    ];
    await openChat(page, request, transcript as ReturnType<typeof turns>);
    await page.locator(ASSISTANT).first().waitFor();
    await expect
      .poll(
        async () => {
          const g = await geometry(page, "LAST-MD");
          return inView(g, g.message) && inView(g, g.composer);
        },
        { timeout: 5_000 },
      )
      .toBe(true);
  });
});
