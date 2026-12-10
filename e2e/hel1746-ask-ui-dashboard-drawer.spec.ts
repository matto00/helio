import { expect, test, type Page } from "@playwright/test";

import { askFixture, fakeAsk } from "./support/askFixtures";
import { evidencePath } from "./support/evidencePath";
import {
  QUESTION,
  VIEWPORTS,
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
//   * the dashboard drawer is driven by keyboard only, focus return is asserted from the meta-row button and from a kebab item,
//     and the drawer's rendered width is measured (540px on desktop, the viewport width on a phone: jest stubs CSS, C2).
// Throwaway users are registered over the API (plain addresses), set to beta by exact id, and deleted by exact id in the run's
// global teardown. Evidence screenshots go to evidencePath("HEL-1746", ...).

/** The popover's geometry, hit-test and focus, read in the real page (the chip's provenance popover). */
async function popoverOpenWithFocus(page: Page) {
  await expect
    .poll(async () =>
      page.evaluate(() => {
        const el = document.querySelector<HTMLElement>(".provenance-popover");
        if (!el) return false;
        const r = el.getBoundingClientRect();
        const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
        return (
          getComputedStyle(el).visibility === "visible" &&
          r.width > 0 &&
          r.height > 0 &&
          hit !== null &&
          el.contains(hit) &&
          el.contains(document.activeElement)
        );
      }),
    )
    .toBe(true);
}

for (const theme of ["light", "dark"] as const) {
  for (const viewport of VIEWPORTS) {
    const tag = `${theme} ${viewport.name}`;

    test(`ask: keyboard-only drawer, cited answer, chip provenance, real pin placed (keyless failed state), focus return (${tag})`, async ({
      page,
      request,
    }) => {
      test.setTimeout(240_000);
      await page.setViewportSize({ width: viewport.width, height: viewport.height });
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await newUser(page, request, `owner-${theme}-${viewport.name}`, "beta");
      const world = await seedWorld(request, tag);
      const seam = await fakeAsk(page, () => ({
        status: 200,
        body: askFixture("ask-200-pin.json", world),
      }));

      await openDashboard(page, world.dashboardId);
      const opener = await openAskByKeyboard(page, viewport);

      // Opens to the question field, at the width the size and phone rules give it (C2: measured, not a jsdom class).
      await expect(drawer(page)).toBeVisible();
      await expect(askField(page)).toBeFocused();
      // The dialog's entrance animates its size, so the width is read once it has settled.
      await expect
        .poll(async () =>
          drawer(page).evaluate((el) => ({
            width: Math.round(el.getBoundingClientRect().width),
            viewportWidth: document.documentElement.clientWidth,
          })),
        )
        .toEqual(
          viewport.name === "desktop"
            ? { width: 540, viewportWidth: viewport.width }
            : { width: viewport.width, viewportWidth: viewport.width },
        );
      expect(await page.getByRole("combobox").count()).toBe(0);

      // Ask by keyboard: Enter submits exactly one request, {question} only.
      await page.keyboard.type(QUESTION);
      await page.keyboard.press("Enter");
      const answer = drawer(page).getByRole("region", { name: "Answer" });
      await expect(answer).toBeVisible();
      expect(seam.requests).toEqual([
        {
          path: `/api/dashboards/${world.dashboardId}/panels/${world.panelIds[0]}/ask`,
          body: { question: QUESTION },
        },
      ]);
      await expect(drawer(page).locator(".ask-panel > p[role=status]")).toContainText(
        "Answer ready.",
      );
      await expect(askField(page)).toHaveValue(QUESTION);
      await expect(answer).toContainText("Based on Orders table");
      // The real markdown renderer: the one cited marker becomes one chip (a panel ask reads one Output).
      const chips = answer.getByRole("button", { name: /^Source: amount/ });
      await expect(chips).toHaveCount(1);
      await expect(chips.nth(0)).toHaveText("1");
      expect(await answer.locator("a, img, script, iframe").count()).toBe(0);

      // The shared `ui-modal-btn` recipe: painted at its normal height, with a 44px hit region on a phone (no inflated min-height).
      if (viewport.name === "phone") {
        for (const [name, button] of [
          ["Ask", drawer(page).getByRole("button", { name: "Ask", exact: true })],
          ["Pin as insight", answer.getByRole("button", { name: "Pin as insight" })],
        ] as const) {
          const facts = await button.evaluate((el) => {
            const r = el.getBoundingClientRect();
            const cx = r.left + r.width / 2;
            const at = (y: number) => document.elementFromPoint(cx, y) === el;
            return {
              height: Math.round(r.height),
              hitAbove: at(r.top - 5),
              hitBelow: at(r.bottom + 5),
              hitFar: at(r.top - 14),
            };
          });
          console.log(`[HEL-1746 e2e] ${name} button at 390px: ${JSON.stringify(facts)}`);
          expect(facts.height, name).toBeLessThan(40);
          expect(
            facts.hitAbove && facts.hitBelow,
            `${name} hit region reaches 44px: ${JSON.stringify(facts)}`,
          ).toBe(true);
          expect(facts.hitFar, `${name} hit region stops short of 50px`).toBe(false);
        }
      }

      // A chip opens the cited Output's REAL provenance, anchored in the page; Escape returns focus to the chip.
      await chips.nth(0).focus();
      await page.keyboard.press("Enter");
      await popoverOpenWithFocus(page);
      await page.screenshot({
        path: evidencePath("HEL-1746", `ask-provenance-${theme}-${viewport.name}.png`),
      });
      await page.keyboard.press("Escape");
      await expect(chips.nth(0)).toBeFocused();
      await expect(drawer(page)).toBeVisible();

      // Pin by keyboard: the real POST creates the insight Output, then a panel is placed on the dashboard.
      const pinButton = answer.getByRole("button", { name: "Pin as insight" });
      await expect(pinButton).toBeEnabled();
      await page.screenshot({
        path: evidencePath("HEL-1746", `ask-answer-${theme}-${viewport.name}.png`),
      });
      const created = page.waitForResponse(
        (r) =>
          r.url().includes(`/api/pipelines/${world.pipeline}/outputs`) &&
          r.request().method() === "POST",
      );
      const placed = page.waitForResponse(
        (r) => new URL(r.url()).pathname === "/api/panels" && r.request().method() === "POST",
      );
      await pinButton.focus();
      await page.keyboard.press("Enter");
      const createdRes = await created;
      expect(createdRes.status()).toBe(201);
      const posted = createdRes.request().postDataJSON() as Record<string, unknown>;
      expect(posted).toEqual(
        (askFixture("ask-200-pin.json", world).pin as { request: unknown }).request,
      );
      expect(JSON.stringify(posted)).not.toContain("An amount is");
      const insight = (await createdRes.json()) as { id: string; kind: string };
      expect(insight.kind).toBe("insight");
      expect((await placed).status()).toBe(201);
      await expect(answer.getByText("Pinned.")).toBeVisible();
      await expect(drawer(page).locator(".ask-panel > p[role=status]")).toContainText(
        "Pinned as an insight.",
      );
      await expect(answer.getByRole("button", { name: "Pin as insight" })).toHaveCount(0);
      await page.screenshot({
        path: evidencePath("HEL-1746", `ask-pinned-${theme}-${viewport.name}.png`),
      });

      // Escape closes the drawer and returns focus to the opener (the panel's menu trigger; the modal's button on a phone).
      await page.keyboard.press("Escape");
      await expect(drawer(page)).toBeHidden();
      await expect(opener).toBeFocused();

      // The new insight Output is stored, and a panel bound to it is on the dashboard. HEL-1743: the pin starts one render with trigger
      // `pin`; the e2e backend has no model key, so that render is recorded as a no-model `failed` attempt and the panel shows the
      // failed state (the not-yet-rendered state is what it shows only until that first attempt is recorded).
      const outputs = await api<{ items: Array<{ id: string; kind: string; name: string }> }>(
        request,
        "get",
        `/api/pipelines/${world.pipeline}/outputs`,
        undefined,
        200,
      );
      expect(outputs.items.filter((o) => o.kind === "insight").map((o) => o.id)).toEqual([
        insight.id,
      ]);
      const card = page.locator("article.panel-grid-card").filter({ hasText: QUESTION });
      await expect(card.getByText("The last update failed")).toBeVisible({ timeout: 30_000 });
      const read = await api<{ lastAttempt: { status: string; trigger: string } | null }>(
        request,
        "get",
        `/api/outputs/${insight.id}/insight`,
        undefined,
        200,
      );
      expect(read.lastAttempt).toMatchObject({ status: "failed", trigger: "pin" });
      const history = await api<{ items: Array<{ trigger: string }> }>(
        request,
        "get",
        `/api/outputs/${insight.id}/insight/history`,
        undefined,
        200,
      );
      expect(history.items.map((i) => i.trigger)).toEqual(["pin"]); // exactly one attempt, from the one pin render
      await page.screenshot({
        path: evidencePath("HEL-1746", `ask-placed-${theme}-${viewport.name}.png`),
      });
      expect(seam.requests).toHaveLength(1);
    });
  }
}
