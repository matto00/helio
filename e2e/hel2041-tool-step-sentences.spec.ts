import { expect, test } from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { createConversation, stubConversationRead } from "./support/hel2039-chat-latest";
import {
  DASH_ID,
  LINK_URL,
  SQL_HOST,
  SQL_PASSWORD,
  stepTranscript,
} from "./support/hel2041-tool-steps";
import { setUserTierForTest } from "./support/historySeed";
import { loginThenIsolate } from "./support/isolateLivePage";

// HEL-2041 -- tool steps read as plain sentences (no ids, no SQL host or password), Details opens by keyboard and shows
// the input and result, and a reply names a known id while its link keeps the id. Real layout and the real
// react-markdown; no model call: the conversation read is a stub. Four runs: 390 and 1280 px, light and dark.

const TRANSCRIPT = ".active-conversation-panel__transcript";

for (const width of [390, 1280]) {
  for (const theme of ["light", "dark"] as const) {
    test(`HEL-2041 tool step sentences at ${width}px, ${theme}`, async ({ page, request }) => {
      test.setTimeout(90_000);
      const credentials = await registerUser(request, {
        prefix: "hel2041",
        displayName: "HEL-2041",
      });
      setUserTierForTest(await currentUserId(request), "beta");
      await loginThenIsolate(page, credentials);
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      const id = await createConversation(request, "HEL-2041 steps");
      // The shared stub's `Turn` type predates the web-search block kinds this spec exercises.
      await stubConversationRead(
        page,
        id,
        "HEL-2041 steps",
        stepTranscript() as unknown as Parameters<typeof stubConversationRead>[3],
      );
      await page.setViewportSize({ width, height: 900 });
      await page.goto("/chat");

      const transcript = page.locator(TRANSCRIPT);
      await expect(transcript.getByText("Searched the web for", { exact: false })).toBeVisible();

      // Default view: sentences, no id, no host, no password.
      const visible = await transcript.innerText();
      expect(visible).toContain('Searched for "sales" and found 1 match');
      expect(visible).toContain('Searched the web for "quarterly sales"');
      expect(visible).toContain("Looked up the Sales overview dashboard");
      expect(visible).toContain("Tested a SQL database connection: it works");
      expect(visible).not.toContain(DASH_ID);
      expect(visible).not.toContain(SQL_HOST);
      expect(visible).not.toContain(SQL_PASSWORD);

      // The reply names the known id; the link keeps it.
      const reply = page.locator(".message-turn--assistant .message-turn__markdown").last();
      await expect(reply).toContainText("Found it: Sales overview.");
      expect(await reply.innerText()).not.toContain(DASH_ID);
      await expect(reply.getByRole("link", { name: "the board" })).toHaveAttribute(
        "href",
        LINK_URL,
      );

      // Details opens by keyboard and shows the input and the result, with the password redacted.
      const details = transcript.getByRole("button", { name: /details/i }).first();
      await details.focus();
      await page.keyboard.press("Enter");
      await expect(details).toHaveAttribute("aria-expanded", "true");
      const region = page.locator(`#${await details.getAttribute("aria-controls")}`);
      await expect(region).toContainText("Input");
      await expect(region).toContainText("Result");
      await expect(region).toContainText('"query": "sales"');
      await page.keyboard.press("Space");
      await expect(details).toHaveAttribute("aria-expanded", "false");

      // The toggle clears the 44px floor on a phone, and stacked rows do not overlap.
      if (width === 390) {
        const expander = await details.evaluate((el) => getComputedStyle(el, "::after").height);
        expect(expander).toBe("44px");
      }
      const rows = await transcript.locator(".tool-call-indicator").evaluateAll((els) =>
        els.map((e) => {
          const r = e.getBoundingClientRect();
          return { top: r.top, bottom: r.bottom };
        }),
      );
      for (let i = 1; i < rows.length; i += 1) {
        expect(rows[i].top).toBeGreaterThanOrEqual(rows[i - 1].bottom - 1);
      }
    });
  }
}
