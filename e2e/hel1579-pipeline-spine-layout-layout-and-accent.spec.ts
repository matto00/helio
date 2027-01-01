import { expect, test } from "@playwright/test";

import { auditAccent } from "./support/accentAudit";
import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
  type ApiRequestCounter,
} from "./support/apiRequestCounter";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { cells } from "./support/nightly";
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
    expect(r.maxWindowWithBackground, counter.describe()).toBeLessThanOrEqual(
      MAX_WINDOW_WITH_BACKGROUND,
    );
  });

  test("1280x800: spine, editor and at least 8 preview rows fit without page scroll", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "fit", isolate: true });
    const { pipelineId } = await seedPipeline(page);
    await page.goto(`/pipelines/${pipelineId}`);

    const spine = page.getByLabel("Steps and outputs");
    await expect(spine.getByRole("button", { name: /^Step 1:/ })).toBeVisible();
    await expect(page.getByRole("region", { name: /^Rows after step/ })).toBeVisible();
    await expect(page.locator(".step-preview__body tbody tr").first()).toBeVisible();

    const viewport = page.viewportSize()!;
    const metrics = await page.evaluate(() => ({
      scrollHeight: document.documentElement.scrollHeight,
      innerHeight: window.innerHeight,
    }));
    expect(metrics.scrollHeight).toBeLessThanOrEqual(metrics.innerHeight);

    for (const locator of [spine, page.getByRole("region", { name: /^Step 1 / })]) {
      const box = (await locator.boundingBox())!;
      expect(box.y + box.height).toBeLessThanOrEqual(viewport.height);
    }
    const rows = page.locator(".step-preview__body tbody tr");
    expect(await rows.count()).toBeGreaterThanOrEqual(8);
    for (let i = 0; i < 8; i++) {
      const box = (await rows.nth(i).boundingBox())!;
      expect(box.y + box.height, `preview row ${i} inside the viewport`).toBeLessThanOrEqual(
        viewport.height,
      );
    }
    await page.screenshot({ path: evidencePath("HEL-1579", "spine-1280x800-dark.png") });
  });

  test("1440x900 (HEL-1585 check for this page): the document does not scroll", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "fit1440", isolate: true });
    const { pipelineId } = await seedPipeline(page);
    await page.goto(`/pipelines/${pipelineId}`);
    await expect(page.getByRole("region", { name: /^Rows after step/ })).toBeVisible();
    const metrics = await page.evaluate(() => ({
      scrollHeight: document.documentElement.scrollHeight,
      innerHeight: window.innerHeight,
      scrollY: window.scrollY,
    }));
    expect(metrics.scrollHeight).toBeLessThanOrEqual(metrics.innerHeight);
    expect(metrics.scrollY).toBe(0);
    await page.screenshot({ path: evidencePath("HEL-1579", "spine-1440x900-dark.png") });
  });

  // One test (one fresh user, one seed, one page load) per theme/accent pair: all four in one test drove a
  // single user past the per-user rate limit (HEL-1620). Each still audits every spine row and the tab focus.
  for (const theme of ["dark", "light"] as const) {
    for (const accent of ["#ec4899", "#3b82f6"]) {
      test(`accent audit [${theme} ${accent}]: only Run, the selected step and focus use the accent (every kind)`, async ({
        page,
        request,
      }) => {
        test.setTimeout(120_000);
        await registerAndLogin(page, request, { ...AUTH, label: `accent-${theme}` });
        const { pipelineId } = await seedPipeline(page, true, true);
        await page.evaluate(
          ([t, a]) => {
            window.localStorage.setItem("helio-theme", t);
            window.localStorage.setItem("helio-accent", a);
          },
          [theme, accent],
        );
        await page.goto(`/pipelines/${pipelineId}`);
        await expect(page.getByRole("region", { name: /^Rows after step/ })).toBeVisible();
        const rows = page.locator(".spine-row__select");
        const count = await rows.count();
        expect(count).toBeGreaterThanOrEqual(10);
        const leaks: string[] = [];
        for (let i = 0; i < count; i++) {
          await rows.nth(i).click();
          await expect(rows.nth(i)).toHaveAttribute("aria-current", "true");
          await page.waitForTimeout(150);
          const hits = await auditAccent(page, accent);
          const name = await rows.nth(i).getAttribute("aria-label");
          for (const h of hits)
            leaks.push(`[${theme} ${accent}] ${name}: ${h.selector} ${h.property} ${h.value}`);
        }
        // The keyboard-focused control's ring is allowed; everything else on the page is not.
        await page.keyboard.press("Tab");
        for (const h of await auditAccent(page, accent))
          leaks.push(`[${theme} ${accent}] (tab focus): ${h.selector} ${h.property} ${h.value}`);
        expect(leaks, leaks.join("\n")).toEqual([]);
      });
    }
  }

  // One test (one fresh user) per theme: both themes on one user took 8 loads and exceeded the per-user budget (HEL-1620).
  // One theme for the header's geometry; the accent audit above reads colours and keeps both.
  // sweep: the other theme runs nightly
  for (const theme of cells(["light"], ["dark"])) {
    test(
      `820/900/1100px [${theme}]: the header keeps one row and the page does not scroll (screenshots)`,
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        // Register + seed + several viewport/theme reloads: about 10s locally, over 30s on a loaded CI runner.
        test.setTimeout(120_000);
        await registerAndLogin(page, request, { ...AUTH, label: `narrow-${theme}` });
        const { pipelineId } = await seedPipeline(page);
        // A PAUSED schedule: its state must stay visible at every width (never dropped from the header).
        const put = await page.request.put(`/api/pipelines/${pipelineId}/schedule`, {
          data: { kind: "interval", expression: "15m", timezone: "UTC", enabled: false },
          headers: CSRF,
        });
        expect(put.status()).toBeLessThan(300);
        for (const width of [820, 900, 1100, 1280]) {
          await page.setViewportSize({ width, height: 900 });
          await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
          await page.goto(`/pipelines/${pipelineId}`);
          await expect(page.getByRole("region", { name: /^Rows after step/ })).toBeVisible();
          // Narrow desktop stays usable: each filter control is wide enough to show its value, and the page name
          // (which the command bar no longer shows) keeps at least about 8 characters.
          const row = page.locator(".pipeline-detail-page__filter-condition-row");
          await expect(row).toBeVisible();
          const fieldBox = (await row.locator("> *").nth(0).boundingBox())!;
          const valueBox = (await row.locator("input").last().boundingBox())!;
          expect(fieldBox.width).toBeGreaterThanOrEqual(120);
          expect(valueBox.width).toBeGreaterThanOrEqual(120);
          const nameText = await page.locator(".spine-header__name").evaluate((el) => ({
            visible: el.clientWidth,
            full: el.scrollWidth,
            text: el.textContent ?? "",
          }));
          expect(
            nameText.visible,
            `name "${nameText.text}" must stay readable`,
          ).toBeGreaterThanOrEqual(Math.min(nameText.full, 110));
          const chip = page.getByRole("button", { name: "Edit schedule" });
          await expect(chip).toBeVisible();
          await expect(chip).toContainText("Paused");
          await expect(chip).toHaveAttribute("title", /paused/);
          const chipBox = (await chip.boundingBox())!;
          expect(
            chipBox.x + chipBox.width,
            "schedule chip inside the viewport",
          ).toBeLessThanOrEqual(width);
          // No header item may overlap the next (the pipeline name once ran under the status chip at 820px).
          await waitForWebFonts(page.locator(".spine-header"));
          const boxes = await page.evaluate(() =>
            Array.from(
              document.querySelectorAll<HTMLElement>(
                ".spine-header__name, .spine-header__run-status, .spine-header__chip, .spine-header .ui-status-chip, .spine-header__meta, .spine-header__btn, .spine-header .popover__trigger",
              ),
            )
              .filter((el) => el.getClientRects().length > 0 && el.offsetWidth > 0)
              .map((el) => ({
                cls: el.className.toString().split(" ")[0],
                ...el.getBoundingClientRect().toJSON(),
              }))
              .sort((a, b) => a.x - b.x),
          );
          for (let i = 1; i < boxes.length; i++) {
            const prev = boxes[i - 1];
            expect(
              prev.right,
              `${width}px ${theme}: "${prev.cls}" (right ${prev.right}) overlaps "${boxes[i].cls}" (left ${boxes[i].x})`,
            ).toBeLessThanOrEqual(boxes[i].x + 0.5);
          }
          const header = page.locator(".spine-header");
          const box = (await header.boundingBox())!;
          // One row: the controls never wrap below the name (a wrapped header would be taller than one control row).
          expect(box.height).toBeLessThan(60);
          const metrics = await page.evaluate(() => ({
            sh: document.documentElement.scrollHeight,
            ih: window.innerHeight,
            sw: document.documentElement.scrollWidth,
            iw: window.innerWidth,
          }));
          expect(metrics.sh).toBeLessThanOrEqual(metrics.ih);
          expect(metrics.sw).toBeLessThanOrEqual(metrics.iw);
          await page.screenshot({
            path: evidencePath("HEL-1579", `spine-${width}x900-${theme}.png`),
          });
        }
      },
    );
  }
});
