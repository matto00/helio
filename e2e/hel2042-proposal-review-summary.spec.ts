import { expect, test } from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { seedWorld } from "./support/hel1746-ask-ui";
import { cells } from "./support/nightly";
import { createConversation, stubConversationRead } from "./support/hel2039-chat-latest";
import {
  KINDS,
  MAPPING_TEXT,
  proposalFor,
  proposalTranscript,
  seedSource,
} from "./support/hel2042-review-summary";
import { setUserTierForTest } from "./support/historySeed";
import { loginThenIsolate } from "./support/isolateLivePage";

// HEL-2042 -- every proposal review screen reads as a summary: names, plain labels, no ids / timestamps / "Mapping" /
// JSON in the default view; "Show details" opens by keyboard and shows the raw JSON with its ids. Dashboard, pipeline and
// combined reviews are reached through the REAL assistant handoff ("Review proposal" on a route-stubbed transcript; no
// model call) with the command palette never opened, so naming on the path people take is proven against the real
// backend. The patch set is built from this run's real dashboard/panel ids, so its preview runs against the real
// backend (the seam). One test per kind at 390 px (dark) and 1280 px (light).

const TIMESTAMP = /\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/;

for (const kind of KINDS) {
  for (const width of [390, 1280]) {
    // One theme per size: nothing here reads a colour.
    const desktop = width === 1280;
    // sweep: the review dialog lays out differently on a phone
    for (const theme of cells([desktop ? "light" : "dark"], [desktop ? "dark" : "light"])) {
      test(
        `HEL-2042 ${kind} review reads as a summary at ${width}px, ${theme}`,
        {
          tag: "@nightly",
        },
        async ({ page, request }) => {
          test.setTimeout(120_000);
          const credentials = await registerUser(request, {
            prefix: "hel2042",
            label: `${kind}-${width}-${theme}`,
            displayName: "HEL-2042",
            logEmail: false,
          });
          setUserTierForTest(await currentUserId(request), "beta");
          const world = await seedWorld(request, `hel2042 ${kind}`);
          const feed = await seedSource(request, `${kind} ${width} ${theme}`);
          await loginThenIsolate(page, credentials);
          await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);

          const input = proposalFor(kind, {
            outputId: world.output1,
            panelId: world.panelIds[0],
            sourceId: feed.sourceId,
          });
          const conversation = await createConversation(request, `HEL-2042 ${kind}`);
          await stubConversationRead(
            page,
            conversation,
            `HEL-2042 ${kind}`,
            proposalTranscript(kind, input) as unknown as Parameters<
              typeof stubConversationRead
            >[3],
          );
          await page.setViewportSize({ width, height: 900 });
          await page.goto("/chat");
          // HEL-2043: a dashboard or patch-set proposal is reviewed in the conversation (its card's "Open full size" holds
          // the same body in a dialog); pipeline and combined still go through the hand-off to their review pages.
          const inConversation = kind === "dashboard" || kind === "patch";
          await page
            .getByRole("button", { name: inConversation ? "Open full size" : "Review proposal" })
            .click();

          const dialog = page.getByRole("dialog");
          await expect(dialog).toBeVisible();
          await expect(dialog.getByRole("button", { name: /show details/i }).first()).toBeVisible();
          await expect(dialog.getByText("Loading…")).toHaveCount(0);
          await page.screenshot({
            path: evidencePath("HEL-2042", `${kind}-${theme}-${width}.png`),
          });

          const visible = await dialog.innerText();
          const ids = [world.output1, world.panelIds[0], world.dashboardId, feed.sourceId];
          for (const id of ids) expect(visible).not.toContain(id);
          expect(visible).not.toContain("Mapping");
          expect(visible).not.toContain(MAPPING_TEXT);
          expect(visible).not.toMatch(TIMESTAMP);
          expect(visible).not.toContain('{"');
          expect(visible).not.toContain("not found");

          if (kind === "dashboard" || kind === "combined") {
            await expect(dialog.getByText("Orders table").first()).toBeVisible();
          }
          if (kind === "pipeline" || kind === "combined") {
            await expect(dialog.getByText(/existing data source/i).first()).toBeVisible();
            await expect(dialog.getByText("amount >= 100").first()).toBeVisible();
          }
          if (kind === "patch") {
            await expect(dialog.getByText("Update panel", { exact: false }).first()).toBeVisible();
            await expect(dialog.getByText("Orders (HEL-2042 review)").first()).toBeVisible();
          }

          // Show details opens by keyboard and the raw JSON carries what the summary hides.
          const opener = dialog.getByRole("button", { name: /show details/i }).first();
          const controls = await opener.getAttribute("aria-controls");
          const toggle = dialog.locator(`button[aria-controls="${controls}"]`);
          await toggle.focus();
          await page.keyboard.press("Enter");
          await expect(toggle).toHaveAttribute("aria-expanded", "true");
          const region = page.locator(`[id="${controls}"]`);
          const rawId =
            kind === "patch"
              ? world.panelIds[0]
              : kind === "pipeline"
                ? feed.sourceId
                : world.output1;
          await expect(region).toContainText(rawId);
          await page.keyboard.press("Space");
          await expect(toggle).toHaveAttribute("aria-expanded", "false");

          // No horizontal page overflow, and the dialog does not widen past the viewport.
          const overflow = await page.evaluate(() => ({
            page: document.documentElement.scrollWidth - document.documentElement.clientWidth,
            dialog:
              (document.querySelector("dialog") as HTMLElement).scrollWidth -
              (document.querySelector("dialog") as HTMLElement).clientWidth,
          }));
          expect(overflow.page).toBeLessThanOrEqual(0);
          expect(overflow.dialog).toBeLessThanOrEqual(0);
          if (width === 390) {
            const expander = await toggle.evaluate((el) => getComputedStyle(el, "::after").height);
            expect(expander).toBe("44px");
          }
        },
      );
    }
  }
}
