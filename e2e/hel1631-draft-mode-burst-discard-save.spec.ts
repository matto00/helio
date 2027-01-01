import { expect, test } from "@playwright/test";

import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
  type ApiRequestCounter,
} from "./support/apiRequestCounter";
import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { startBreakdown } from "./support/hel1691Breakdown";
import {
  AUTH,
  filterValueInput,
  openPipeline,
  recordApi,
  seed,
  stepCount,
  timedFilterEdit,
} from "./support/hel1631-draft-mode";

// HEL-1631: the pipeline page's draft mode, proven against the running app. Editing a step makes a client-only draft; a
// client-evaluable edit recomputes counts and rows in the browser with NO request at all; a server-only step goes through the
// paced draft-preview transport and never a run endpoint; Discard is exact and silent; Save & run is one atomic request with a
// run, and Undo restores the saved definition. Every "no request" claim below is checked against a log of EVERY /api request the
// page makes in the window (any method), not against one route.

// HEL-1691: the burst test is measured against the production build (React's development runtime alone is ~60% of an edit's cost
// on a CI runner); the `@prod-build` tag below is the whole opt-in (playwright.config.ts, `prod-build` project).
const BURST_TITLE =
  "a burst of client-evaluable edits sends no request of any kind and updates counts and rows within 50 ms each (the first edit within 100 ms)";

test.describe("HEL-1631 draft mode (live)", () => {
  test.use({ viewport: { width: 1280, height: 800 } });
  test.setTimeout(120_000);

  let counter: ApiRequestCounter;
  test.beforeEach(({ page }) => {
    counter = attachApiRequestCounter(page);
  });
  test.afterEach(async ({ page: _page }, info) => {
    await counter.settle();
    const r = counter.report();
    console.log(`[HEL-1631 e2e] ${info.title}: ${counter.describe()}`);
    expect(r.count429, `rate-limited (429) responses: ${counter.describe()}`).toBe(0);
    expect(
      r.maxWindow,
      `worst 60s /api window exceeds ${MAX_WINDOW_TARGET}: ${counter.describe()}`,
    ).toBeLessThanOrEqual(MAX_WINDOW_TARGET);
    expect(r.maxWindowWithBackground, counter.describe()).toBeLessThanOrEqual(
      MAX_WINDOW_WITH_BACKGROUND,
    );
  });

  test(BURST_TITLE, { tag: "@prod-build" }, async ({ page, request }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "burst" });
    const { pipelineId } = await seed(page, creds.email);
    await openPipeline(page, pipelineId);
    await expect(stepCount(page, 0)).toHaveText("14");

    const recording = recordApi(page);
    const latencies: number[] = [];
    // HEL-1691: per-edit CPU-vs-wall breakdown, logged before the first `expect` so a failure carries it.
    const breakdown = await startBreakdown(page);
    for (let k = 1; k <= 10; k += 1) {
      latencies.push(await breakdown.measure(k, () => timedFilterEdit(page, String(260 + 7 * k))));
    }
    breakdown.log();
    // Let any debounced request that a regression would send (a 400 ms PATCH, a 500 ms preview) fire inside the window.
    await page.waitForTimeout(1500);
    const requests = recording.stop();

    expect(requests, `requests during the burst: ${requests.join(", ")}`).toEqual([]);
    expect(
      latencies.every((ms) => ms >= 0),
      `every edit updated the count: ${latencies}`,
    ).toBe(true);
    console.log(
      `[HEL-1631 e2e] per-edit latency ms: ${latencies.map((n) => n.toFixed(1)).join(", ")}`,
    );
    // The first edit runs cold JS (lazy V8 compile, ~20-25 ms at 4x CPU, see design.md); owner ruling `relax-cold-first-edit`.
    expect(latencies[0], `first edit: ${latencies}`).toBeLessThan(100);
    expect(Math.max(...latencies.slice(1)), `edits 2-10: ${latencies}`).toBeLessThan(50);

    await expect(stepCount(page, 0)).toHaveText("14 → 4");
    await expect(page.getByText("Draft · unsaved changes")).toBeVisible();
    const table = page.getByRole("region", { name: /^Rows after step 1/ });
    await expect(table.getByText("4 rows")).toBeVisible();
    await expect(table.getByLabel("Preview is live")).toBeVisible();
    await page.screenshot({ path: evidencePath("HEL-1631", "burst-1280-dark.png") });
  });

  test("Discard restores the saved pipeline exactly, with zero requests", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "discard" });
    const { pipelineId } = await seed(page, creds.email, { disableSort: true });
    const read = async () => {
      const res = await page.request.get(`/api/pipelines/${pipelineId}?definition=true`);
      expect(res.status()).toBe(200);
      return (await res.json()) as { fingerprint: string; definition: unknown };
    };
    const before = await read();
    await openPipeline(page, pipelineId);

    const snapshot = async () => ({
      titles: await page.locator(".spine-row__title").allTextContents(),
      summaries: await page.locator(".spine-row__summary").allTextContents(),
      off: await page.locator(".spine-row--disabled").count(),
      counts: await page.locator(".spine-row__count").allTextContents(),
      value: await filterValueInput(page).inputValue(),
    });
    // Show every step's saved preview once before the draft, so Discard has nothing left to fetch whichever step it lands on.
    for (const n of [3, 2, 1]) {
      await page.getByRole("button", { name: new RegExp(`^Step ${n}:`) }).click();
      await page.waitForTimeout(1500);
    }
    const saved = await snapshot();

    await timedFilterEdit(page, "300");
    await page.getByRole("button", { name: "Disable step" }).click();
    await page.getByRole("button", { name: /^Step 3:/ }).click();
    // HEL-1711: wait for Step 3's card so Remove step cannot hit the previously focused step.
    const focused = page.getByRole("region", { name: /^Step 3 / });
    await expect(focused).toBeVisible();
    await focused.getByRole("button", { name: "Remove step" }).click();
    await expect(page.locator(".spine-row")).toHaveCount(2);

    const recording = recordApi(page);
    await page.getByRole("button", { name: "Discard draft" }).click();
    await expect(page.getByText("Draft · unsaved changes")).toHaveCount(0);
    await page.waitForTimeout(1500);
    expect(recording.stop()).toEqual([]);

    await page.getByRole("button", { name: /^Step 1:/ }).click();
    await expect(filterValueInput(page)).toBeVisible();
    expect(await snapshot()).toEqual(saved);
    const after = await read();
    expect(after.fingerprint).toBe(before.fingerprint);
    expect(after.definition).toEqual(before.definition);
    await expect(page.getByRole("button", { name: "Run pipeline" })).toBeVisible();
  });

  test("Save & run is ONE draft save with a run and ONE journal row; Undo restores the saved definition; a disabled step stays disabled", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "save" });
    const { pipelineId, stepIds } = await seed(page, creds.email, { disableSort: true });
    // The anchor is the id the BACKEND reports for this session; the email subquery below only runs after the guard
    // has proved this connection is the backend's database.
    const userId = await currentUserId(request);
    const journalRows = () =>
      Number(
        psql(
          `select count(*) from patch_set_applications where owner_id = (select id from users where email = '${creds.email}')`,
          { label: "hel1631 journal rows", anchorUserId: userId },
        )[0],
      );
    const definition = async () => {
      const res = await page.request.get(`/api/pipelines/${pipelineId}?definition=true`);
      return (await res.json()) as {
        fingerprint: string;
        definition: { steps: { id: string; enabled?: boolean; config: unknown }[] };
      };
    };
    const original = await definition();
    const journalBefore = journalRows();
    await openPipeline(page, pipelineId);

    await timedFilterEdit(page, "300");
    const recording = recordApi(page);
    let release: () => void = () => {};
    const gate = new Promise<void>((resolve) => (release = resolve));
    await page.route("**/api/pipelines/*/draft/save", async (route) => {
      await gate;
      await route.continue();
    });
    const saved = page.waitForResponse(
      (r) => r.url().includes("/draft/save") && r.request().method() === "POST",
    );
    await page.getByRole("button", { name: "Save and run" }).click();

    // While the request is open the header already shows the run, and Save & run / Discard are disabled.
    await expect(page.getByLabel("Run status: queued")).toBeVisible();
    await expect(page.getByRole("button", { name: "Save and run" })).toBeDisabled();
    await expect(page.getByRole("button", { name: "Discard draft" })).toBeDisabled();
    release();
    const response = await saved;
    expect(response.status()).toBe(200);
    const body = (await response.json()) as {
      saved: { applicationId: string };
      run: { started: boolean };
    };
    expect(body.run.started).toBe(true);

    await expect(page.getByLabel("Notifications").getByText("Saved.")).toBeVisible();
    await expect(page.getByText("Draft · unsaved changes")).toHaveCount(0);
    await page.waitForTimeout(1500);
    const requests = recording.stop();
    expect(
      requests.filter((r) => r === `POST /api/pipelines/${pipelineId}/draft/save`),
    ).toHaveLength(1);
    expect(requests.some((r) => r.startsWith("PATCH ") || r.startsWith("DELETE "))).toBe(false);
    expect(requests.filter((r) => r.includes("?definition=true"))).toHaveLength(1);
    console.log(`[HEL-1631 e2e] Save & run requests: ${requests.join(" | ")}`);

    // The finished run's persisted counts are shown, and the save wrote exactly one journal row.
    await expect(stepCount(page, 0)).toHaveText("8");
    expect(journalRows()).toBe(journalBefore + 1);
    const saved1 = await definition();
    expect(saved1.definition.steps.find((s) => s.id === stepIds[1])?.enabled).toBe(false);
    expect(saved1.fingerprint).not.toBe(original.fingerprint);

    await page.getByRole("button", { name: "Undo" }).click();
    await expect(page.getByLabel("Notifications").getByText("Undone.")).toBeVisible();
    expect((await definition()).fingerprint).toBe(original.fingerprint);
    await expect(filterValueInput(page)).toHaveValue("260");
  });
});

test.describe("HEL-1631 draft mode on a phone (live)", () => {
  test.use({ viewport: { width: 375, height: 812 } });
  test.setTimeout(120_000);

  test("375px: the draft status fills the action bar's slot and the pills become Discard and Save & run", async ({
    page,
    request,
  }) => {
    const counter = attachApiRequestCounter(page);
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "phone" });
    const { pipelineId } = await seed(page, creds.email);
    await page.goto(`/pipelines/${pipelineId}`);
    await page.getByRole("button", { name: /^Step 1:/ }).click();
    const sheet = page.getByRole("dialog", { name: "Step editor" });
    await expect(sheet).toBeVisible();

    const recording = recordApi(page);
    await sheet.locator(".pipeline-detail-page__filter-condition-row input").last().fill("300");
    await page.waitForTimeout(1200);
    expect(recording.stop()).toEqual([]);

    await sheet.getByRole("button", { name: "Close" }).first().click();
    const slot = page.locator('[data-slot="draft-status"]');
    await expect(slot).toHaveText("Draft · unsaved changes");
    await expect(page.getByRole("button", { name: "Discard draft" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Save and run" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Run pipeline" })).toHaveCount(0);

    // The list still clears the action bar.
    const bar = (await page.locator(".mobile-actions").boundingBox())!;
    const lastRow = (await page.locator(".spine-row").last().boundingBox())!;
    expect(lastRow.y + lastRow.height).toBeLessThanOrEqual(bar.y + 1);
    await page.screenshot({ path: evidencePath("HEL-1631", "phone-375-draft-dark.png") });
    await counter.settle();
    expect(counter.report().count429).toBe(0);
  });
});
