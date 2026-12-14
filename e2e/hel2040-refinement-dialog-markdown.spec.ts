import { expect, test, type Page, type Route } from "@playwright/test";

import { evidencePath } from "./support/evidencePath";
import { VIEWPORTS, newUser, openDashboard, seedWorld } from "./support/hel1746-ask-ui";
import { MD_IMAGE_URL, RAW_IMAGE_URL, WIDE_REPLY } from "./support/hel2040-markdown";

// HEL-2040 -- the Refine with AI dialog renders its assistant turns through the same MessageTurn, so a markdown reply
// renders as markdown there and a wide code block / table scroll inside the bubble without widening the BottomSheet.
// No model call: only `POST /api/refinements` is faked (page.route); the patch set's `summary` is the assistant turn.
// Per-test throwaway users, as hel2032-refine-in-ask-dialog.spec.ts.

const REPLY = `## Plan\n\n**Rename** the panel and see \`details\`.\n\n${WIDE_REPLY}`;

async function measure(page: Page) {
  return page.evaluate(() => {
    const dialog = document.querySelector("dialog[open].refinement-dialog") as HTMLElement;
    const root = dialog.querySelector(
      ".refinement-dialog__thread .message-turn__markdown",
    ) as HTMLElement;
    const pre = root.querySelector("pre") as HTMLElement;
    const scroller = root.querySelector(".message-turn__table-scroll") as HTMLElement | null;
    const bubble = root.closest(".message-turn") as HTMLElement;
    return {
      preScrolls: pre.scrollWidth > pre.clientWidth,
      tableScrolls: !!scroller && scroller.scrollWidth > scroller.clientWidth,
      bubbleRight: bubble.getBoundingClientRect().right,
      dialogRight: dialog.getBoundingClientRect().right,
      dialogOverflow: dialog.scrollWidth - dialog.clientWidth,
      pageOverflow: document.documentElement.scrollWidth - window.innerWidth,
    };
  });
}

for (const viewport of VIEWPORTS) {
  test(`refinement dialog renders an assistant markdown turn and contains wide content (${viewport.name})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    const urls: string[] = [];
    page.on("request", (r) => urls.push(r.url()));
    await page.setViewportSize({ width: viewport.width, height: viewport.height });
    await newUser(page, request, `hel2040-refine-${viewport.name}`, "beta");
    const world = await seedWorld(page.request, `hel2040 ${viewport.name}`);
    await page.route("**/api/refinements", async (route: Route) => {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({
          patchSet: {
            summary: REPLY,
            edits: [
              {
                target: { kind: "panel", id: world.panelIds[0] },
                op: "update",
                patch: { title: "Orders (HEL-2040)" },
              },
            ],
          },
          conversationId: "conv-hel2040",
        }),
      });
    });
    await openDashboard(page, world.dashboardId);
    await page.getByRole("button", { name: "Dashboard actions" }).click();
    await page.getByRole("menuitem", { name: "Refine with AI" }).click();
    const dialog = page.getByRole("dialog", { name: "Refine with AI" });
    await dialog
      .getByRole("textbox", { name: "Describe a change" })
      .fill("Rename the Orders panel");
    await dialog.getByRole("button", { name: "Propose changes" }).click();

    const bubble = dialog.locator(".message-turn--assistant .message-turn__markdown");
    await expect(bubble.locator("h2")).toHaveText("Plan");
    await expect(bubble.locator("strong")).toHaveText("Rename");
    await expect(bubble.locator("p code").first()).toHaveText("details");
    await bubble.locator("table").waitFor();
    await expect(bubble.locator("img")).toHaveCount(0);
    const text = await bubble.innerText();
    expect(text).not.toContain("**");
    expect(text).not.toContain("##");

    // Settle the dialog's entrance animation before measuring.
    await expect
      .poll(async () => Math.round((await dialog.boundingBox())?.width ?? 0))
      .toBe(viewport.name === "desktop" ? 540 : viewport.width);
    const m = await measure(page);
    expect(m.preScrolls, "code block scrolls").toBe(true);
    expect(m.tableScrolls, "table scrolls").toBe(true);
    expect(m.bubbleRight).toBeLessThanOrEqual(m.dialogRight + 1);
    expect(m.dialogOverflow).toBeLessThanOrEqual(0);
    expect(m.pageOverflow).toBeLessThanOrEqual(0);
    expect(urls.filter((u) => u.includes(MD_IMAGE_URL) || u.includes(RAW_IMAGE_URL))).toEqual([]);
    await page.screenshot({
      path: evidencePath("HEL-2040", `refinement-dialog-${viewport.name}.png`),
    });
  });
}
