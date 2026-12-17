import { expect, test } from "@playwright/test";

import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  type ApiRequestCounter,
} from "./support/apiRequestCounter";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { waitForWebFonts } from "./support/webFonts";
import { AUTH, CSRF, seedPipeline } from "./support/hel1579-pipeline-spine-layout";

// HEL-1579 (design.md D11): the desktop pipeline page as a step spine, focused editor and preview table,
// proven against the running app. Seeds a 3-step pipeline over HTTP (user cleanup is the global teardown's,
// HEL-1301), runs it so the per-step counts are persisted, then checks the layout, selection, lanes and the
// accent discipline in both themes and two accent presets.

test.describe("HEL-1579 pipeline detail step spine (live)", () => {
  test.use({ viewport: { width: 1280, height: 800 } });

  // HEL-1620: the backend limits one session user to 120 /api requests per 60 s (RATE_LIMIT_REQUESTS_PER_WINDOW,
  // not raised and not waived for test users). Every test here is one user, so each is held to a worst
  // 60 s window of MAX_WINDOW_TARGET (a quarter of the limit as headroom) and zero 429s. A test that needs
  // more splits into several (one fresh user each) rather than reloading one user harder.
  let counter: ApiRequestCounter;
  test.beforeEach(({ page }) => {
    counter = attachApiRequestCounter(page);
  });
  // Playwright requires a destructured first argument (a bare `_` is rejected) and ESLint rejects `{}`, so a
  // fixture is named here only to satisfy both; it is unused.
  test.afterEach(async ({ page: _page }, info) => {
    await counter.settle();
    const r = counter.report();
    console.log(`[HEL-1620 e2e] ${info.title}: ${counter.describe()}`);
    const out = process.env.HEL1620_OUT;
    if (out) {
      const fs = await import("fs");
      fs.appendFileSync(
        out,
        JSON.stringify({ title: info.title, status: info.status, ...r }) + "\n",
      );
    }
    await counter.settle();
    expect(r.count429, `rate-limited (429) responses: ${counter.describe()}`).toBe(0);
    expect(
      r.maxWindow,
      `worst 60s /api window exceeds ${MAX_WINDOW_TARGET}: ${counter.describe()}`,
    ).toBeLessThanOrEqual(MAX_WINDOW_TARGET);
  });

  test("selecting a step updates the focused editor heading and the preview header", async ({
    page,
    request,
  }) => {
    // Register + seed + several viewport/theme reloads: about 10s locally, over 30s on a loaded CI runner.
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "select" });
    const { pipelineId } = await seedPipeline(page);
    await page.goto(`/pipelines/${pipelineId}`);
    await expect(page.getByRole("region", { name: "Step 1 Filter rows" })).toBeVisible();
    await expect(page.getByRole("region", { name: "Rows after step 1" })).toBeVisible();

    await page.getByRole("button", { name: /^Step 2: Sort rows/ }).click();
    await expect(page.getByRole("region", { name: "Step 2 Sort rows" })).toBeVisible();
    await expect(page.getByRole("region", { name: "Rows after step 2" })).toBeVisible();
    await expect(page).toHaveURL(/[?&]step=/);

    // The per-step counts persisted by the seed's run are shown on a fresh load (no in-session run).
    await page.reload();
    await expect(
      page.getByRole("button", { name: /^Step 3: Compute column, \d+ rows/ }),
    ).toBeVisible();
  });

  test("a branch renders as a labelled sub-spine and a lane row is selectable", async ({
    page,
    request,
  }) => {
    // Register + seed + several viewport/theme reloads: about 10s locally, over 30s on a loaded CI runner.
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "lanes" });
    const { pipelineId } = await seedPipeline(page, true);
    await page.goto(`/pipelines/${pipelineId}`);
    const lane = page.getByRole("group", { name: "Lane" });
    await expect(lane).toBeVisible();
    await expect(lane.getByText(/^Lane 1 · from 2 Sort rows/)).toBeVisible();
    // Indented: the lane's rows start to the right of the trunk rows.
    const trunk = (await page.getByRole("button", { name: /^Step 2: Sort rows/ }).boundingBox())!;
    const branch = (await lane.getByRole("button", { name: /^Step 1: Limit rows/ }).boundingBox())!;
    expect(branch.x).toBeGreaterThan(trunk.x);
    await lane.getByRole("button", { name: /^Step 1: Limit rows/ }).click();
    await expect(page.getByRole("region", { name: "Step 1 Limit rows" })).toBeVisible();
    await expect(page.getByRole("region", { name: "Rows after step 1" })).toBeVisible();
  });

  test("an edit made just before selecting another step stays in the draft (no edit is lost, no request)", async ({
    page,
    request,
  }) => {
    // Register + seed + several viewport/theme reloads: about 10s locally, over 30s on a loaded CI runner.
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "flush" });
    const { pipelineId, stepIds } = await seedPipeline(page);
    await page.goto(`/pipelines/${pipelineId}`);
    const patches: string[] = [];
    page.on("request", (req) => {
      if (req.url().includes(`/api/pipeline-steps/${stepIds[0]}`) && req.method() === "PATCH")
        patches.push(req.url());
    });
    await page.locator(".pipeline-detail-page__filter-condition-row input").last().fill("270");
    await page.getByRole("button", { name: /^Step 2: Sort rows/ }).click();
    await expect(page.getByText("Draft · unsaved changes")).toBeVisible();
    await page.getByRole("button", { name: /^Step 1: / }).click();
    await expect(
      page.locator(".pipeline-detail-page__filter-condition-row input").last(),
    ).toHaveValue("270");
    await page.waitForTimeout(1200);
    expect(patches).toEqual([]);
  });

  // One test (one fresh user) per theme, to stay inside the per-user rate budget (HEL-1620).
  for (const theme of ["dark", "light"] as const) {
    test(`evidence: the running page at 1440, 1280 and 820 wide [${theme}]`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerAndLogin(page, request, { ...AUTH, label: `evidence-${theme}` });
      const { pipelineId } = await seedPipeline(page, true);
      await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
      for (const [width, height] of [
        [1440, 900],
        [1280, 800],
        [820, 900],
      ] as const) {
        await page.setViewportSize({ width, height });
        await page.goto(`/pipelines/${pipelineId}`);
        await expect(page.getByRole("region", { name: /^Rows after step/ })).toBeVisible();
        await expect(page.locator(".step-preview__body tbody tr").first()).toBeVisible();
        const noScroll = await page.evaluate(
          () => document.documentElement.scrollHeight <= window.innerHeight,
        );
        expect(noScroll, `${width}x${height} ${theme}: the document must not scroll`).toBe(true);
        await page.screenshot({
          path: evidencePath("HEL-1579", `spine-${width}x${height}-${theme}.png`),
        });
      }
    });
  }

  // Every desktop width from 769 to 1100px, with the context list at its default (248px) and at its max (400px):
  // nothing in the header overflows or is clipped, Run and the actions menu stay inside the viewport, the editor's
  // action row stays inside the centre column and the document never scrolls. One page load per theme and list
  // width; the viewport is resized in a loop (8px steps plus 1100).
  test("sweep 769-1100px: header and editor actions fit, both themes, list at default and max width", async ({
    page,
    request,
  }) => {
    test.setTimeout(240_000);
    await registerAndLogin(page, request, { ...AUTH, label: "sweep" });
    const { pipelineId } = await seedPipeline(page, true);
    const put = await page.request.put(`/api/pipelines/${pipelineId}/schedule`, {
      data: { kind: "interval", expression: "15m", timezone: "UTC", enabled: false },
      headers: CSRF,
    });
    expect(put.status()).toBeLessThan(300);
    const widths = [...Array.from({ length: 42 }, (_, i) => 769 + i * 8), 1100];
    const sampled = new Set([769, 825, 897, 1100]);
    for (const listWidth of ["default", "max"] as const) {
      for (const theme of ["dark", "light"] as const) {
        await page.setViewportSize({ width: 1280, height: 900 });
        await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
        await page.goto(`/pipelines/${pipelineId}`);
        await expect(page.getByRole("region", { name: /^Rows after step/ })).toBeVisible();
        if (listWidth === "max") {
          const handle = page.getByRole("separator").first();
          await handle.focus();
          await page.keyboard.press("End");
        }
        await waitForWebFonts(page.locator(".pipeline-detail-page--spine"));
        if (listWidth === "default") {
          // HEL-1608: the committed 1280 invariant -- the spine track stays 270-340px with the list at default.
          const spine = await page.locator(".spine-body__spine").boundingBox();
          expect(spine!.width, `1280 ${theme}: spine track width`).toBeGreaterThanOrEqual(269.5);
          expect(spine!.width, `1280 ${theme}: spine track width`).toBeLessThanOrEqual(340.5);
        }
        for (const width of widths) {
          await page.setViewportSize({ width, height: 900 });
          await page.mouse.move(0, 0);
          const m = await page.evaluate(() => {
            const vw = window.innerWidth;
            const header = document.querySelector<HTMLElement>(".spine-header")!;
            const items = Array.from(
              header.querySelectorAll<HTMLElement>(
                ".spine-header__name, .ui-status-chip, .spine-header__run-status, .spine-header__meta, .spine-header__chip, .spine-header__btn, .popover__trigger",
              ),
            )
              .filter((el) => el.offsetWidth > 0)
              .map((el) => ({
                cls: el.className.toString().split(" ")[0],
                ...el.getBoundingClientRect().toJSON(),
              }))
              .sort((a, b) => a.x - b.x);
            const main = document.querySelector(".spine-body__main")!.getBoundingClientRect();
            const actions = Array.from(
              document.querySelectorAll<HTMLElement>(".step-focused__actions button"),
            ).map((el) => el.getBoundingClientRect().right);
            const doc = document.documentElement;
            return {
              vw,
              headerOverflow: header.scrollWidth - header.clientWidth,
              items,
              mainRight: main.right,
              actionRights: actions,
              docH: doc.scrollHeight - window.innerHeight,
              docW: doc.scrollWidth - vw,
            };
          });
          const at = `${width}px ${theme} list=${listWidth}`;
          expect(
            m.headerOverflow,
            `${at}: header scrollWidth must not exceed clientWidth (over by ${m.headerOverflow}px; items ${m.items.map((i) => `${i.cls}:${Math.round(i.width)}`).join(" ")})`,
          ).toBeLessThanOrEqual(0);
          for (let i = 0; i < m.items.length; i++) {
            expect(
              m.items[i].right,
              `${at}: "${m.items[i].cls}" right edge inside the viewport`,
            ).toBeLessThanOrEqual(m.vw);
            if (i > 0)
              expect(
                m.items[i - 1].right,
                `${at}: "${m.items[i - 1].cls}" overlaps "${m.items[i].cls}"`,
              ).toBeLessThanOrEqual(m.items[i].x + 0.5);
          }
          for (const r of m.actionRights)
            expect(
              r,
              `${at}: editor action inside the centre column (rights ${m.actionRights.map(Math.round)} vs main ${Math.round(m.mainRight)})`,
            ).toBeLessThanOrEqual(m.mainRight + 0.5);
          expect(m.docH, `${at}: document must not scroll vertically`).toBeLessThanOrEqual(0);
          expect(m.docW, `${at}: document must not scroll horizontally`).toBeLessThanOrEqual(0);
          // HEL-1608: every spine step title (trunk and lane rows) is readable: unoccluded at both ends of its
          // visible part, and either whole or at least 60px visible.
          const titles = await page.evaluate(() => {
            const col = document.querySelector<HTMLElement>(".spine-body__spine")!;
            const cr = col.getBoundingClientRect();
            const clientRight = cr.left + col.clientWidth;
            return Array.from(col.querySelectorAll<HTMLElement>(".spine-row__title")).map((el) => {
              const r = el.getBoundingClientRect();
              const left = Math.max(r.left, cr.left);
              const right = Math.min(r.right, clientRight);
              const visible = Math.max(0, right - left);
              const cy = r.top + r.height / 2;
              const hit = (x: number) => {
                const at = document.elementFromPoint(x, cy);
                return !!at && (at === el || el.contains(at));
              };
              return {
                label:
                  el.closest(".spine-row")?.querySelector("button")?.getAttribute("aria-label") ??
                  el.textContent ??
                  "",
                full:
                  el.scrollWidth <= el.clientWidth + 0.5 &&
                  r.left >= cr.left &&
                  r.right <= clientRight + 0.5,
                visible,
                unoccluded: visible > 8 && hit(left + 4) && hit(right - 4),
              };
            });
          });
          expect(titles.length, `${at}: spine step titles found`).toBeGreaterThanOrEqual(4);
          for (const ti of titles)
            expect(
              ti.unoccluded && (ti.full || ti.visible >= 60),
              `${at}: step title unreadable -- "${ti.label}" visible ${Math.round(ti.visible)}px, full=${ti.full}, unoccluded=${ti.unoccluded}`,
            ).toBe(true);
          if (sampled.has(width)) {
            await page.getByRole("button", { name: "Pipeline actions" }).click();
            const menu = page.getByRole("menu", { name: "Pipeline actions" });
            await expect(menu, `${at}: actions menu opens`).toBeVisible();
            const box = (await menu.boundingBox())!;
            expect(box.x, `${at}: menu inside the viewport`).toBeGreaterThanOrEqual(0);
            expect(box.x + box.width, `${at}: menu inside the viewport`).toBeLessThanOrEqual(width);
            await page.keyboard.press("Escape");
          }
        }
      }
    }
  });
});
