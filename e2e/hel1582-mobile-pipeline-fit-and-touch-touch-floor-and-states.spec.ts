import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { settleTransitions } from "./support/settleTransitions";
import {
  assertFits,
  AUTH,
  openPipeline,
  seedPipeline,
  sheet,
  SIZES,
  sweepFloor,
} from "./support/hel1582Phone";

// HEL-1582: the phone pipeline detail page (header, Steps / Preview / Runs tabs, the step list, the step sheet and
// the floating run pills) proven against the running app at 375x812, 390x844 and 768x1024 in both themes.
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
  for (const size of SIZES) {
    test(`AC4: every interactive element of each tab and the open sheet clears the 44px touch floor at ${size.width}x${size.height}`, async ({
      page,
      request,
    }) => {
      test.setTimeout(240_000);
      await page.setViewportSize(size);
      await registerAndLogin(page, request, { ...AUTH, label: `touch${size.width}` });
      // A wide source, so the step preview shows its "N fields" disclosure rather than the chip row.
      const pipelineId = await seedPipeline(page, false, true, true);
      await openPipeline(page, pipelineId);

      const counts: Record<string, number> = {};
      const header = page.locator(".mobile-header");
      const tabs = page.locator(".mobile-tabs");
      const bar = page.locator(".mobile-actions");

      counts.steps =
        (await sweepFloor(page, header, "header")) +
        (await sweepFloor(page, tabs, "tabs")) +
        (await sweepFloor(page, page.locator(".mobile-body"), "steps")) +
        (await sweepFloor(page, bar, "pills"));

      await page.getByRole("tab", { name: "Preview" }).tap();
      await expect(page.getByRole("region", { name: /^Rows after step/ })).toBeVisible();
      counts.preview = await sweepFloor(page, page.locator(".mobile-body"), "preview");

      // The seed's own run succeeded (no log toggle), so the run history response carries a failed run too: the
      // list, its "Show log" toggle and the expanded log are the real components.
      await page.route("**/api/pipelines/*/run-history", async (route) => {
        const real = await route.fetch();
        const runs = (await real.json()) as unknown[];
        await route.fulfill({
          response: real,
          json: [
            {
              id: "hel1582-failed-run",
              pipelineId,
              status: "failed",
              startedAt: "2026-05-01T11:00:00Z",
              completedAt: "2026-05-01T11:00:05Z",
              rowCount: null,
              errorLog: "out of memory error",
              triggerSource: "scheduled",
              assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
            },
            ...runs,
          ],
        });
      });
      await page.getByRole("tab", { name: "Runs" }).tap();
      await expect(page.locator(".run-history-modal__row").first()).toBeVisible();
      await expect(page.getByRole("button", { name: "Show log" })).toBeVisible();
      counts.runs = await sweepFloor(page, page.locator(".mobile-body"), "runs");

      await page.getByRole("tab", { name: "Steps" }).tap();
      await page.locator(".spine-row__select").nth(0).tap();
      await expect(sheet(page)).toBeVisible();
      await settleTransitions(page);
      counts.sheet = await sweepFloor(page, sheet(page), "sheet");
      writeFileSync(
        evidencePath("HEL-1582", `touch-floor-${size.width}x${size.height}.json`),
        JSON.stringify(counts, null, 2),
      );
    });
  }

  for (const size of SIZES) {
    test(`AC4: the header of a never-run pipeline (and in rename mode) clears the 44px touch floor at ${size.width}x${size.height}`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await page.setViewportSize(size);
      await registerAndLogin(page, request, { ...AUTH, label: `header${size.width}` });
      const pipelineId = await seedPipeline(page, false, false);
      await openPipeline(page, pipelineId);
      const header = page.locator(".mobile-header");
      // No status label: the "Add schedule" chip starts the status line right under the back link.
      await expect(header.locator(".spine-header__status-label")).toHaveCount(0);
      const never = await sweepFloor(page, header, "never-run header");
      // Rename mode with the dirty Save / Cancel row between the name row and the status line.
      await page.getByRole("button", { name: "Pipeline actions" }).tap();
      await page.getByRole("menuitem", { name: "Rename" }).tap();
      await page.getByRole("textbox", { name: "Pipeline name" }).fill("hel1582-renamed");
      await expect(page.getByRole("button", { name: "Save pipeline" })).toBeVisible();
      const rename = await sweepFloor(page, header, "rename header");
      writeFileSync(
        evidencePath("HEL-1582", `header-never-run-${size.width}x${size.height}.json`),
        JSON.stringify({ never, rename }, null, 2),
      );
    });
  }

  test("AC1: a never-run pipeline fits at 375x812 too (the status line has no label)", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "fit-never" });
    const pipelineId = await seedPipeline(page, false, false);
    await openPipeline(page, pipelineId);
    writeFileSync(
      evidencePath("HEL-1582", "fit-never-run-375x812.json"),
      JSON.stringify(await assertFits(page), null, 2),
    );
  });

  test("AC1: the Output card still clears the action bar at 375x812 while a Run is queued and after it succeeds (the persisted last-run meta is not shown beside the in-session status)", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "fit-run" });
    const pipelineId = await seedPipeline(page);
    // The realistic wide case: a run recorded hours ago with a large row count, so the persisted meta text is as long
    // as it gets ("12,345 rows written · 3 hours ago") beside the in-session "Snapshot replaced: N rows".
    await page.route(new RegExp(`/api/pipelines/${pipelineId}$`), async (route) => {
      if (route.request().method() !== "GET") return route.continue();
      const response = await route.fetch();
      const body = (await response.json()) as Record<string, unknown>;
      body.lastRunAt = new Date(Date.now() - 3 * 3600_000).toISOString();
      body.lastRunRowCount = 12345;
      return route.fulfill({ response, json: body });
    });
    await openPipeline(page, pipelineId);
    const evidence: Record<string, unknown> = {};
    // Hold the run request so the in-session "Queued…" status is on screen while measuring.
    let release: () => void = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route(/\/api\/pipelines\/[^/]+\/run$/, async (route) => {
      await gate;
      await route.continue();
    });
    await page.getByRole("button", { name: "Run pipeline" }).tap();
    await expect(page.getByLabel("Run status: queued")).toBeVisible();
    evidence.queued = await assertFits(page);
    release();
    await expect(page.getByLabel(/^Run status: (succeeded|dry_run)$/)).toBeVisible({
      timeout: 30_000,
    });
    evidence.statusLine = await page.locator(".mobile-header__status").evaluate((el) => ({
      height: el.getBoundingClientRect().height,
      text: el.textContent,
    }));
    evidence.succeeded = await assertFits(page);
    // The cause of the third status line: the stale persisted meta is hidden while an in-session status shows.
    await expect(page.getByLabel("Last run metadata")).toHaveCount(0);
    writeFileSync(
      evidencePath("HEL-1582", "fit-in-session-run-375x812.json"),
      JSON.stringify(evidence, null, 2),
    );
  });

  test("AC1: a truncated last run with an 8-digit row count and a paused cron chip still fits at 375x812 on page open, with the Partial badge visible", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "fit-partial" });
    const pipelineId = await seedPipeline(page);
    await page.route(new RegExp(`/api/pipelines/${pipelineId}$`), async (route) => {
      if (route.request().method() !== "GET") return route.continue();
      const response = await route.fetch();
      const body = (await response.json()) as Record<string, unknown>;
      body.lastRunAt = new Date(Date.now() - 3 * 3600_000).toISOString();
      body.lastRunRowCount = 12_345_678;
      body.lastRunTruncated = true;
      return route.fulfill({ response, json: body });
    });
    await page.route(new RegExp(`/api/pipelines/${pipelineId}/schedule$`), async (route) => {
      if (route.request().method() !== "GET") return route.continue();
      return route.fulfill({
        json: {
          id: "sch-fit",
          pipelineId,
          kind: "cron",
          expression: "0 6 * * 1-5",
          enabled: false,
          timezone: "UTC",
          nextRunAt: null,
          lastRunAt: null,
          createdAt: new Date().toISOString(),
          updatedAt: new Date().toISOString(),
        },
      });
    });
    await openPipeline(page, pipelineId);
    await expect(page.getByRole("button", { name: "Edit schedule, paused" })).toBeVisible();
    const fit = await assertFits(page);
    const status = await page.locator(".mobile-header__status").evaluate((el) => ({
      height: el.getBoundingClientRect().height,
      text: el.textContent,
    }));
    await expect(
      page.locator(".mobile-header__status").getByRole("img", { name: /^Partial/ }),
    ).toBeVisible();
    writeFileSync(
      evidencePath("HEL-1582", "fit-partial-8digit-375x812.json"),
      JSON.stringify({ status, fit }, null, 2),
    );
  });

  test("a long step list never lets the page scroll away its header: the visually hidden headings stay inside the scroller", async ({
    page,
    request,
  }) => {
    test.setTimeout(240_000);
    await registerAndLogin(page, request, { ...AUTH, label: "scrollaway" });
    const pipelineId = await seedPipeline(page, true);
    await openPipeline(page, pipelineId);
    const root = page.locator(".pipeline-detail-page--mobile");
    const dims = await root.evaluate((el) => ({
      scrollHeight: el.scrollHeight,
      clientHeight: el.clientHeight,
    }));
    expect(dims.scrollHeight, "the overflow:hidden page is not taller than its box").toBe(
      dims.clientHeight,
    );
    const headerTop = () =>
      page.locator(".mobile-header").evaluate((el) => el.getBoundingClientRect().top);
    const before = await headerTop();
    // What a screen reader's cursor or find-in-page does on the hidden "Outputs" heading.
    const hidden = page.locator(".mobile-body .sr-only").first();
    await expect(hidden).toHaveCount(1);
    await hidden.evaluate((el) => el.scrollIntoView({ block: "nearest" }));
    expect(await headerTop()).toBe(before);
    expect(await root.evaluate((el) => el.scrollTop)).toBe(0);
  });
});
