import { writeFileSync } from "node:fs";

import { expect, test, type Page } from "@playwright/test";

import { evidencePath } from "./support/evidencePath";
import {
  buildTranscript,
  createConversation,
  stubConversationRead,
} from "./support/hel2039-chat-latest";
import { cellsWhere } from "./support/nightly";
import { VIEWPORTS, newUser, openDashboard, seedWorld } from "./support/hel1746-ask-ui";

// HEL-1875 -- the assistant (a new, empty conversation and a loaded one) and "Refine with AI" each show one plain sentence
// saying the user is talking to an AI, visible without hover, at 1280 px (light) and 390 px (dark); at 390 px the composer and
// the sentence both fit on the first screen. No model call: a loaded conversation is a stubbed read, and Refine is only opened.
// Measurements are written to e2e-evidence/HEL-1875/.

const NOTICE = /talking to an AI assistant/;

async function assistantMeasurements(page: Page) {
  return page.evaluate(() => {
    const rect = (el: Element | null) => {
      if (!el) return null;
      const r = el.getBoundingClientRect();
      return { top: r.top, bottom: r.bottom, width: r.width, height: r.height };
    };
    return {
      viewport: { width: window.innerWidth, height: window.innerHeight },
      composer: rect(document.querySelector("textarea")),
      panel: rect(document.querySelector(".active-conversation-panel")),
      notice: rect(
        Array.from(document.querySelectorAll("p")).find((p) =>
          /talking to an AI assistant/.test(p.textContent ?? ""),
        ) ?? null,
      ),
    };
  });
}

for (const theme of ["light", "dark"] as const) {
  // sweep: desktop and phone lay the conversation out differently
  for (const viewport of cellsWhere(
    VIEWPORTS,
    (v) => (v.name === "desktop") === (theme === "light"),
  )) {
    const tag = `${theme} ${viewport.name}`;

    test(
      `AI disclosure: assistant (new and loaded) and Refine with AI state it once (${tag})`,
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        test.setTimeout(120_000);
        await page.setViewportSize({ width: viewport.width, height: viewport.height });
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
        await newUser(page, request, `disclosure-${theme}-${viewport.name}`, "beta");

        // A new, empty conversation: the sentence is visible and the composer is on the first screen (the page scrolls a
        // loaded conversation to its end, so visibility is only asserted here).
        await page.goto("/chat");
        const notice = page.getByText(NOTICE);
        await expect(notice).toBeVisible({ timeout: 30_000 });
        await expect(notice).toHaveCount(1);
        await expect(page.getByLabel("Message")).toBeInViewport();
        await expect(notice).toBeInViewport();
        const empty = await assistantMeasurements(page);
        await page.screenshot({
          path: evidencePath("HEL-1875", `assistant-empty-${theme}-${viewport.name}.png`),
        });
        writeFileSync(
          evidencePath("HEL-1875", `assistant-empty-${theme}-${viewport.name}.json`),
          JSON.stringify(empty, null, 2),
        );

        // A loaded conversation: once, and before the transcript.
        const id = await createConversation(request, "HEL-1875 loaded");
        await stubConversationRead(page, id, "HEL-1875 loaded", buildTranscript("D"));
        await page.goto("/chat");
        await expect(page.getByRole("log")).toBeVisible({ timeout: 30_000 });
        await expect(page.getByText(NOTICE)).toHaveCount(1);
        const precedes = await page.evaluate(() => {
          const n = Array.from(document.querySelectorAll("p")).find((p) =>
            /talking to an AI assistant/.test(p.textContent ?? ""),
          );
          const log = document.querySelector('[role="log"]');
          if (!n || !log) return false;
          return (
            !log.contains(n) &&
            Boolean(n.compareDocumentPosition(log) & Node.DOCUMENT_POSITION_FOLLOWING)
          );
        });
        expect(
          precedes,
          "the sentence precedes the transcript and sits outside the live region",
        ).toBe(true);

        // Refine with AI on a real dashboard: visible in the dialog before any turn.
        const world = await seedWorld(page.request, `disclosure ${tag}`);
        await openDashboard(page, world.dashboardId);
        await page.getByRole("button", { name: "Dashboard actions" }).click();
        await page.getByRole("menuitem", { name: "Refine with AI" }).click();
        const dialog = page.getByRole("dialog", { name: "Refine with AI" });
        await expect(dialog).toBeVisible();
        await expect(dialog.getByText(NOTICE)).toBeVisible();
        await expect(dialog.getByText(NOTICE)).toHaveCount(1);
        await page.screenshot({
          path: evidencePath("HEL-1875", `refine-${theme}-${viewport.name}.png`),
        });
      },
    );
  }
}

// The size comparison at 390 px (light). It asserts nothing about the notice, so the same test runs unchanged on main (before)
// and on this branch (after); the numbers go to e2e-evidence/HEL-1875/size-<label>.json, where the label is E2E_SIZE_LABEL.
test("390 px size: composer, message area and Refine field (measured on main and on this branch)", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 390, height: 844 });
  await newUser(page, request, "size-390", "beta");
  const box = (selector: string) =>
    page.evaluate((sel) => {
      const el = document.querySelector(sel);
      if (!el) return null;
      const r = el.getBoundingClientRect();
      return { width: r.width, height: r.height };
    }, selector);

  await page.goto("/chat");
  await expect(page.getByLabel("Message")).toBeVisible({ timeout: 30_000 });
  const empty = { composer: await box("textarea"), panel: await box(".active-conversation-panel") };

  const id = await createConversation(request, "HEL-1875 size");
  await stubConversationRead(page, id, "HEL-1875 size", buildTranscript("S", 3));
  await page.goto("/chat");
  await expect(page.getByRole("log")).toBeVisible({ timeout: 30_000 });
  const loaded = {
    composer: await box("textarea"),
    panel: await box(".active-conversation-panel"),
    transcript: await box(".active-conversation-panel__transcript"),
  };

  const world = await seedWorld(page.request, "size 390");
  await openDashboard(page, world.dashboardId);
  await page.getByRole("button", { name: "Dashboard actions" }).click();
  await page.getByRole("menuitem", { name: "Refine with AI" }).click();
  const dialog = page.getByRole("dialog", { name: "Refine with AI" });
  await expect(dialog).toBeVisible();
  const refine = {
    dialog: await box("dialog.refinement-dialog"),
    body: await box("dialog.refinement-dialog .ui-modal__body"),
    field: await box("dialog.refinement-dialog textarea"),
  };

  const measured = { empty, loaded, refine };
  writeFileSync(
    evidencePath("HEL-1875", `size-${process.env.E2E_SIZE_LABEL ?? "branch"}.json`),
    JSON.stringify(measured, null, 2),
  );
  // The composer and the Refine field keep a usable size, and the message area keeps its width, with or without the notice.
  expect(empty.composer?.height ?? 0).toBeGreaterThan(40);
  expect(empty.composer?.width ?? 0).toBeGreaterThan(250);
  expect(loaded.transcript?.width ?? 0).toBeGreaterThan(250);
  expect(refine.field?.height ?? 0).toBeGreaterThan(60);
});
