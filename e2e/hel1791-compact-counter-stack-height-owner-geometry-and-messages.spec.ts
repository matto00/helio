import { expect, test } from "@playwright/test";

import {
  CSRF,
  RUN,
  WIDTHS,
  THEMES,
  COUNTER_TITLE,
  newActor,
  postJson,
  logRequestCount,
  type Board,
  seedBoard,
  deleteBoard,
  openStack,
  checkCounterCard,
} from "./support/hel1791-compact-counter-stack-height";

// HEL-1791 -- a compact counter form card in the single-column panel stack (phone, 768 px, and 1100 px with the sidebar
// open) used to collapse to 30-42 px: `.panel-grid-card` is `container-type: size`, which needs a definite height, and
// the stack's intrinsic-height rule listed no `--form` selector, so the card, its `.crossfade` (flex 1, min-height 0)
// and `.panel-content--form` (overflow-y: auto) all shrank and the counter scrolled inside a 24 px body.
// Measured from rendered boxes (jsdom has no layout). No geometry assertion hardcodes a padding value: the phone-only
// card padding does not apply at 1100 px.

test.describe("HEL-1791 compact counter height in the panel stack", () => {
  test.setTimeout(90_000);

  // HEL-1830: each OWNER geometry test is its own principal on its own seeded board, one per (theme, width): the shared
  // owner spent 97-99 of its 120-per-60 s window on seeding plus both theme tests (`t1-count-unfixed-shared-owner.txt`),
  // and one owner test per theme still projected over 60 (seeding 17 + run wait + three page loads, about 60).
  for (const theme of THEMES) {
    for (const width of WIDTHS) {
      test(`owner: the compact counter card shows value, both buttons with no inner scroll, ${theme}, ${width}px`, async ({
        browser,
      }) => {
        const title = test.info().title;
        const own = await newActor(browser, `owner-${theme}-${width}`);
        const api = own.context.request;
        let ownBoard: Board | undefined;
        try {
          ownBoard = await seedBoard(api, `owner ${theme} ${width}px`, []);
          const page = await own.context.newPage();
          try {
            await checkCounterCard(page, "owner", theme, width, {
              id: ownBoard.dashboardId,
              items: 7,
            });
          } finally {
            await page.close();
          }
        } finally {
          await logRequestCount(title, `owner-${theme}-${width}`, own);
          if (ownBoard) await deleteBoard(api, ownBoard);
          await own.context.close();
        }
      });
    }
  }

  // HEL-1804: a message must still render in the SAME always-mounted region, in flow below the content.
  // HEL-1826: it runs as its OWN owner, on its own one-panel dashboard. The shared `owner` has already spent 115-119 of
  // its 120-per-60 s /api window on the geometry tests above (measured: `t1-probe-evidence.txt`), so on a slower runner
  // the click's `POST .../submit` was answered 429, the status stayed empty and the assertion below failed. The
  // assertions are unchanged; only the principal whose budget they spend is.
  test("owner: a status message and an alert message render in flow in the same live regions", async ({
    browser,
  }) => {
    const title = test.info().title;
    const own = await newActor(browser, "owner-live-regions");
    const api = own.context.request;
    const source = await postJson<{ id: string }>(api, "/api/data-sources", {
      name: `HEL1791 live regions ${RUN}`,
      type: "static",
      columns: [
        { name: "occurred_at", type: "timestamp" },
        { name: "delta", type: "integer", required: true },
        { name: "value", type: "integer" },
      ],
      rows: [],
    });
    const ownDashboard = await postJson<{ id: string }>(api, "/api/dashboards", {
      name: `HEL1791 live regions ${RUN}`,
    });
    await postJson(api, "/api/panels", {
      dashboardId: ownDashboard.id,
      title: COUNTER_TITLE,
      type: "form",
      config: {
        dataSourceId: source.id,
        fields: [{ sourceField: "delta", control: "counter", label: "Widgets", step: 5 }],
        submit: { writeMode: "append", resetOnSuccess: false },
      },
    });
    const page = await own.context.newPage();
    try {
      await openStack(page, 390, "light", { id: ownDashboard.id, items: 1 });
      const card = page
        .locator(".mobile-panel-stack__item--form")
        .filter({ has: page.getByRole("spinbutton", { name: "Widgets" }) });
      await expect(card).toBeVisible();
      const compact = card.locator(".form-panel-view__compact-counter");

      async function expectRegionInFlow(sel: string, role: "status" | "alert", text: RegExp) {
        const region = card.locator(sel);
        const handle = await region.elementHandle();
        expect(handle, `${role} region mounted before the step`).not.toBeNull();
        return {
          async verify(what: string) {
            await expect(region, `${what}: text`).toHaveText(text);
            await expect(region, `${what}: visible`).toBeVisible();
            await expect(region, `${what}: role`).toHaveAttribute("role", role);
            const r = await handle!.evaluate((el, parentSel) => {
              const box = el.getBoundingClientRect();
              const parent = (el.closest(parentSel) as HTMLElement).getBoundingClientRect();
              const content = (
                el.parentElement!.firstElementChild as HTMLElement
              ).getBoundingClientRect();
              return {
                connected: el.isConnected,
                position: getComputedStyle(el).position,
                top: box.top,
                bottom: box.bottom,
                height: box.height,
                contentBottom: content.bottom,
                parentTop: parent.top,
                parentBottom: parent.bottom,
              };
            }, ".form-panel-view__compact-counter");
            expect(r.connected, `${what}: same element still attached`).toBe(true);
            expect(r.position, `${what}: in flow`).toBe("static");
            expect(r.height, `${what}: has height`).toBeGreaterThan(0);
            expect(r.top, `${what}: below the content, no overlap`).toBeGreaterThanOrEqual(
              r.contentBottom - 0.5,
            );
            expect(r.bottom, `${what}: inside the layout`).toBeLessThanOrEqual(
              r.parentBottom + 0.5,
            );
          },
        };
      }

      await expect(compact).toBeVisible();
      const status = await expectRegionInFlow(
        ".form-panel-view__status",
        "status",
        /The row was added\./,
      );
      await page.getByRole("button", { name: /increase widgets/i }).click();
      await status.verify("status message");

      await page.route(/\/api\/panels\/[^/]+\/submit$/, async (route) => {
        // Answered here, so the server and its limiter never see it: not charged to the principal.
        own.counted.markFulfilled(route.request());
        await route.fulfill({
          status: 400,
          contentType: "application/json",
          body: JSON.stringify({ message: "HEL1804 rejected step" }),
        });
      });
      const alert = await expectRegionInFlow(
        ".form-panel-view__alert",
        "alert",
        /HEL1804 rejected step/,
      );
      await page.getByRole("button", { name: /increase widgets/i }).click();
      await alert.verify("alert message");
    } finally {
      await page.close();
      await logRequestCount(title, "owner-live-regions", own);
      await api.delete(`/api/dashboards/${ownDashboard.id}`, { headers: CSRF });
      await api.delete(`/api/data-sources/${source.id}`, { headers: CSRF });
      await own.context.close();
    }
  });
});
