import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { settleTransitions } from "./support/settleTransitions";
import {
  assertFits,
  AUTH,
  CSRF,
  navTop,
  openPipeline,
  rectOf,
  seedPipeline,
  sheet,
  THEMES,
} from "./support/hel1582Phone";

// HEL-1582: the phone pipeline detail page (header, Steps / Preview / Runs tabs, the step list, the step sheet and
// the run pills) proven against the running app at 375x812, 390x844 and 768x1024 in both themes.
// AC1 fit, AC2 swipe + close + every step kind editable in the sheet, AC3 pill clearance, AC4 the 44px touch floor
// (hit extent, via the repo's own tap-target probe), plus phone hover / focus / pressed contrast for the new
// controls (the HEL-866 guard only measures desktop widths, HEL-1649). Each guard also proves it can go red: a
// mutation injected into the live page must fail the same assertion.
//
// HEL-1582: AC1 fit, AC2 sheet gestures and editors, AC3 pill clearance and the AC4 44px touch floor (the loops over the three viewports).
// One of the `hel1582-mobile-pipeline-*.spec.ts` parts (HEL-1789 split the spec so CI's file-level sharding can place them on
// different legs); the file-level `test.use` is repeated here exactly. The shared fixtures live in support/hel1582Phone.ts.

test.use({
  viewport: { width: 375, height: 812 },
  isMobile: true,
  hasTouch: true,
  deviceScaleFactor: 2,
});

test.describe("HEL-1582 phone pipeline page (live)", () => {
  test("AC1: at 375x812 the source, all 3 steps and the Output fit without scrolling, in both themes", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "fit" });
    const pipelineId = await seedPipeline(page);
    const evidence: Record<string, unknown> = {};
    for (const theme of THEMES) {
      await openPipeline(page, pipelineId, theme);
      evidence[theme] = await assertFits(page);
      await page.screenshot({ path: evidencePath("HEL-1582", `steps-375x812-${theme}.png`) });
    }
    writeFileSync(evidencePath("HEL-1582", "fit-375x812.json"), JSON.stringify(evidence, null, 2));
  });

  test("AC1 guard can fail: a taller row makes the fit assertion go red", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "fit-mutation" });
    const pipelineId = await seedPipeline(page);
    await openPipeline(page, pipelineId);
    await page.addStyleTag({
      content: ".spine-row--phone .spine-row__select { min-height: 150px !important; }",
    });
    await expect(assertFits(page)).rejects.toThrow();
  });

  test("AC2: a touch drag on the handle dismisses the sheet; a short drag returns it; the body never drags it; the close control closes it", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "swipe" });
    const pipelineId = await seedPipeline(page);
    await openPipeline(page, pipelineId);
    const client = await page.context().newCDPSession(page);

    /** A real CDP touch drag; `whileDown` runs with the finger still down (to read the sheet mid-gesture). */
    const touchDrag = async (
      x: number,
      fromY: number,
      toY: number,
      stepMs: number,
      whileDown?: () => Promise<void>,
      steps = 12,
    ) => {
      await client.send("Input.dispatchTouchEvent", {
        type: "touchStart",
        touchPoints: [{ x, y: fromY }],
      });
      for (let i = 1; i <= steps; i++) {
        await client.send("Input.dispatchTouchEvent", {
          type: "touchMove",
          touchPoints: [{ x, y: fromY + ((toY - fromY) * i) / steps }],
        });
        await page.waitForTimeout(stepMs);
      }
      if (whileDown) await whileDown();
      await client.send("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] });
    };
    const inlineTransform = () => sheet(page).evaluate((el) => (el as HTMLElement).style.transform);
    /** Opens a step's sheet and waits for its entrance animation to finish, so geometry is read at rest. */
    const open = async (n: number) => {
      // Chromium drops the click of a tap that lands while the previous touch gesture is still latched (right
      // after a swipe), so the tap is retried until the sheet opens: the retry is the readiness condition.
      await expect(async () => {
        await page.locator(".spine-row__select").nth(n).tap();
        await expect(sheet(page)).toBeVisible({ timeout: 1000 });
      }).toPass({ timeout: 10_000 });
      await sheet(page).evaluate((el) =>
        Promise.all(el.getAnimations().map((a) => a.finished.catch(() => undefined))),
      );
      await settleTransitions(page);
    };

    await open(1);
    const header = await rectOf(sheet(page).locator(".ui-modal__header"));
    const handleX = (header.left + header.right) / 2;
    const handleY = header.top + 14;

    // A short, slow drag follows the finger, then springs back and leaves no transform at rest.
    await touchDrag(handleX, handleY, handleY + 40, 40, async () => {
      expect(await inlineTransform(), "the sheet follows the finger").toMatch(
        /translateY\(([2-4]\d)/,
      );
    });
    await expect(sheet(page)).toBeVisible();
    await expect
      .poll(() => sheet(page).evaluate((el) => getComputedStyle(el).transform))
      .toBe("none");
    expect(await inlineTransform()).toBe("");

    // A drag inside the body scrolls the body, never the sheet, and never dismisses it.
    const body = await rectOf(sheet(page).locator(".ui-modal__body"));
    await touchDrag((body.left + body.right) / 2, body.top + 40, body.top + 500, 20, async () => {
      expect(await inlineTransform(), "the body never moves the sheet").toBe("");
    });
    await expect(sheet(page)).toBeVisible();
    expect(await inlineTransform()).toBe("");

    // A long drag dismisses.
    await touchDrag(handleX, handleY, handleY + 400, 16);
    await expect(sheet(page)).toBeHidden();

    // The visible close control dismisses too (the same request path).
    await open(0);
    await sheet(page).getByRole("button", { name: "Close" }).tap();
    await expect(sheet(page)).toBeHidden();
    await expect(page.locator("dialog[open]")).toHaveCount(0);

    // HEL-1631: an edit made, then a swipe, stays in the unsaved draft (no request); the action bar shows it.
    await open(1);
    const stepConfigPatches: string[] = [];
    page.on("request", (r) => {
      if (r.method() === "PATCH" && r.url().includes("/api/pipeline-steps/"))
        stepConfigPatches.push(r.url());
    });
    const sortSelect = sheet(page)
      .getByRole("button", { name: /asc|desc/i })
      .first();
    await sortSelect.tap();
    await touchDrag(handleX, handleY, handleY + 400, 16);
    await expect(sheet(page)).toBeHidden();
    await expect(page.locator('[data-slot="draft-status"]')).toHaveText("Draft · unsaved changes");
    await page.waitForTimeout(1200);
    expect(stepConfigPatches).toEqual([]);
  });

  test("AC2: the sheet's Step actions menu opens above the modal, Move step down works from it, and focus stays in the sheet", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "sheet-menu" });
    const pipelineId = await seedPipeline(page);
    await openPipeline(page, pipelineId);
    const titles = () => page.locator(".spine-row__title").allTextContents();
    const before = await titles();
    await page.locator(".spine-row__select").nth(0).tap();
    await expect(sheet(page)).toBeVisible();
    await settleTransitions(page);
    const trigger = sheet(page).getByRole("button", { name: /^Step actions for/ });
    await trigger.tap();
    const item = page.getByRole("menuitem", { name: /^Move step down/ });
    await expect(item).toBeVisible();
    // The panel is inside the modal dialog (top layer): the item is what a touch at its centre actually hits.
    const hit = await item.evaluate((el) => {
      const r = el.getBoundingClientRect();
      const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
      return top === el || el.contains(top);
    });
    expect(hit, "the menu item is not occluded by the modal").toBe(true);
    expect(await item.evaluate((el) => el.closest("dialog") !== null)).toBe(true);
    const reordered = page.waitForRequest(
      (r) => r.method() === "PUT" && r.url().endsWith("/steps/order"),
    );
    await item.tap();
    await reordered;
    await expect(sheet(page)).toBeVisible();
    await expect.poll(titles).not.toEqual(before);
    // Focus stays inside the sheet, on its Step actions trigger (never dropped to the body).
    await expect
      .poll(() =>
        page.evaluate(() => {
          const active = document.activeElement;
          return {
            inSheet: active?.closest("dialog[open]") !== null && active !== document.body,
            label: active?.getAttribute("aria-label") ?? "",
          };
        }),
      )
      .toMatchObject({ inSheet: true, label: expect.stringMatching(/^Step actions for/) });
  });

  test("AC2: every step kind's editor opens in the sheet at 375px with every control inside it", async ({
    page,
    request,
  }) => {
    test.setTimeout(240_000);
    await registerAndLogin(page, request, { ...AUTH, label: "kinds" });
    const pipelineId = await seedPipeline(page, true);
    await openPipeline(page, pipelineId);
    const rows = page.locator(".spine-row__select");
    const count = await rows.count();
    expect(count).toBeGreaterThanOrEqual(10);
    const labels: string[] = [];
    for (let i = 0; i < count; i++) {
      await rows.nth(i).scrollIntoViewIfNeeded();
      await rows.nth(i).tap();
      await expect(sheet(page)).toBeVisible();
      await settleTransitions(page);
      const label = (await rows.nth(i).locator(".spine-row__title").textContent()) ?? "";
      labels.push(label);
      const geometry = await sheet(page).evaluate((dialog) => {
        const d = dialog.getBoundingClientRect();
        const outside: string[] = [];
        for (const el of dialog.querySelectorAll<HTMLElement>(
          "input, select, textarea, button, [role=combobox]",
        )) {
          const r = el.getBoundingClientRect();
          if (r.width === 0 || r.height === 0) continue;
          if (r.left < d.left - 0.5 || r.right > d.right + 0.5)
            outside.push(
              `${el.getAttribute("aria-label") ?? el.textContent?.trim().slice(0, 24)} ${Math.round(r.left)}-${Math.round(r.right)}`,
            );
        }
        return {
          overflow: dialog.scrollWidth - dialog.clientWidth,
          outside,
          sheet: [d.left, d.right],
        };
      });
      expect(geometry.overflow, `${label}: no horizontal overflow`).toBeLessThanOrEqual(1);
      expect(geometry.outside, `${label}: controls inside the sheet ${geometry.sheet}`).toEqual([]);
      // The editor really rendered (not the "Configure this ... step" fallback).
      await expect(sheet(page).locator(".step-focused__body")).toBeVisible();
      await expect(sheet(page).getByText(/^Configure this .* step\.?$/)).toHaveCount(0);
      await sheet(page).getByRole("button", { name: "Close" }).tap();
      await expect(sheet(page)).toBeHidden();
    }
    console.log(`[HEL-1582 e2e] editors opened in the sheet: ${labels.join(", ")}`);
    writeFileSync(
      evidencePath("HEL-1582", "sheet-step-kinds.json"),
      JSON.stringify(labels, null, 2),
    );
  });

  test(
    "held sideways with a draft and a notice, the pills clear the nav and a whole step row can be read",
    { tag: "@layout" },
    async ({ page, request }) => {
      await page.setViewportSize({ width: 667, height: 375 });
      await registerAndLogin(page, request, { ...AUTH, label: "sideways" });
      const pipelineId = await seedPipeline(page);
      await openPipeline(page, pipelineId);

      // A draft, then a change to the same pipeline from elsewhere: saving raises the "changed" notice.
      await page.locator(".spine-row__select").nth(1).tap();
      await sheet(page)
        .getByRole("button", { name: /asc|desc/i })
        .first()
        .tap();
      await sheet(page).getByRole("button", { name: "Close" }).tap();
      await expect(sheet(page)).toBeHidden();
      const listed = await page.request.get(`/api/pipelines/${pipelineId}/steps`);
      const [first] = (await listed.json()) as { id: string }[];
      const patched = await page.request.patch(`/api/pipeline-steps/${first.id}`, {
        data: {
          config: {
            combinator: "and",
            conditions: [{ field: "duration_s", operator: ">=", value: "300" }],
          },
        },
        headers: CSRF,
      });
      expect(patched.status()).toBeLessThan(300);
      await page.getByRole("button", { name: "Save and run" }).tap();
      await expect(page.locator(".draft-notice")).toBeVisible();
      await settleTransitions(page);

      const nav = await navTop(page);
      const pills = page.locator(".mobile-pill");
      await expect(pills).toHaveCount(2);
      for (const pill of await pills.all()) {
        expect
          .soft((await rectOf(pill)).bottom, "pill ends above the nav")
          .toBeLessThanOrEqual(nav);
      }

      // Whether some scroll position shows a step row whole, between the notice and the action bar.
      const wholeRow = await page.locator(".mobile-body").evaluate((body) => {
        let scroller = body as HTMLElement;
        while (!/auto|scroll/.test(getComputedStyle(scroller).overflowY)) {
          scroller = scroller.parentElement as HTMLElement;
        }
        const rect = (selector: string) =>
          (document.querySelector(selector) as HTMLElement).getBoundingClientRect();
        const rows = [...body.querySelectorAll(".spine-row__select")];
        for (let top = 0; ; top += 4) {
          scroller.scrollTop = top;
          const area = scroller.getBoundingClientRect();
          const from = Math.max(area.top, rect(".draft-notice").bottom);
          const to = Math.min(area.bottom, rect(".mobile-actions").top);
          const whole = rows.some((row) => {
            const r = row.getBoundingClientRect();
            return r.height > 0 && r.top >= from && r.bottom <= to;
          });
          if (whole) return true;
          if (top >= scroller.scrollHeight - scroller.clientHeight) return false;
        }
      });
      expect.soft(wholeRow, "a whole step row can be scrolled into view").toBe(true);
    },
  );

  test("AC3: scrolled to the end the last item clears the pills and the pills clear the nav (and the guard can fail)", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "clear" });
    const pipelineId = await seedPipeline(page, true);
    await openPipeline(page, pipelineId);

    const measure = async () => {
      const body = page.locator(".mobile-body");
      // Scrolled to the end twice: late content may lengthen the list after the first scroll.
      for (let pass = 0; pass < 2; pass++) {
        await body.evaluate((el) => {
          el.scrollTop = el.scrollHeight;
        });
        await settleTransitions(page);
      }
      const lastItem = page.locator(".mobile-body button:visible").last();
      const last = await rectOf(lastItem);
      const bar = await rectOf(page.locator(".mobile-actions"));
      const nav = await navTop(page);
      return { last, bar, nav };
    };
    const assertClear = async () => {
      const { last, bar, nav } = await measure();
      expect(last.bottom, "last item ends above the action bar").toBeLessThanOrEqual(bar.top - 8);
      expect(bar.bottom, "the action bar ends above the navigation").toBeLessThanOrEqual(nav);
    };
    expect(
      await page.locator(".mobile-body").evaluate((el) => el.scrollHeight - el.clientHeight),
      "the seeded pipeline scrolls",
    ).toBeGreaterThan(100);
    await assertClear();
    const { last, bar, nav } = await measure();
    writeFileSync(
      evidencePath("HEL-1582", "clearance-375x812.json"),
      JSON.stringify(
        { lastItemBottom: last.bottom, barTop: bar.top, barBottom: bar.bottom, navTop: nav },
        null,
        2,
      ),
    );
    await page.screenshot({
      path: evidencePath("HEL-1582", "steps-scrolled-end-375x812-dark.png"),
    });

    // The body ends where the bar begins, so a taller bar (the HEL-1631 slot filled) keeps the clearance.
    await page.evaluate(() => {
      const slot = document.querySelector('[data-slot="draft-status"]') as HTMLElement;
      slot.textContent = "Draft · unsaved changes";
      slot.style.padding = "12px";
    });
    await assertClear();

    // Mutation: the bar laid over the body again, with no room kept for it, puts the last item under the pills.
    await page.addStyleTag({
      content:
        ".mobile-actions { position: absolute !important; right: 0; bottom: 0; } .mobile-body { padding-bottom: 0 !important; }",
    });
    await expect(assertClear()).rejects.toThrow("last item ends above the action bar");
  });
});
