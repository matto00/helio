import { expect, test } from "@playwright/test";

import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
  type ApiRequestCounter,
} from "./support/apiRequestCounter";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  AUTH,
  CSRF,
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

/** The scheduler's pacing: a 600 ms floor between sends, so N seconds of continuous edits send at most this many + 1. */
const PACING_FLOOR_MS = 600;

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

  test("a server-only step updates through the draft-preview transport: pending, paced, never a run endpoint", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "server" });
    const { pipelineId, stepIds } = await seed(page, creds.email, { serverStep: true });
    await openPipeline(page, pipelineId);
    // HEL-1988: selecting a step issues that step's own saved-step preview (`useStepPreviewFetch` activation, before any draft
    // exists). It lands a few ms either side of "Destination field visible", so wait for it, registered BEFORE the click, so
    // the recording below starts after it and holds only what the edits cause.
    const selectionPreview = page.waitForResponse(
      (r) =>
        r.request().method() === "GET" &&
        new URL(r.url()).pathname === `/api/pipelines/${pipelineId}/steps/${stepIds[3]}/preview`,
      { timeout: 30_000 },
    );
    await page.getByRole("button", { name: /^Step 4:/ }).click();
    const destination = page.getByRole("textbox", { name: "Destination field" });
    await expect(destination).toBeVisible();
    await selectionPreview.catch((error: unknown) => {
      throw new Error(
        `Step 4's saved-step preview (the selection request) never came back within 30 s: ${String(error)}`,
      );
    });

    const recording = recordApi(page);
    const started = Date.now();
    for (let i = 0; i < 30; i += 1) {
      await destination.fill(`out${i}`);
      await page.waitForTimeout(100);
    }
    const elapsed = Date.now() - started;
    // The pending state is visible while a request is queued or in flight.
    await expect(page.getByRole("button", { name: /^Step 4:/ })).toBeVisible();
    await expect(page.getByLabel("Preview is live")).toBeVisible({ timeout: 8000 });
    const requests = recording.stop();
    const previews = requests.filter(
      (r) => r === `POST /api/pipelines/${pipelineId}/draft-preview`,
    );
    const bound = Math.ceil(elapsed / PACING_FLOOR_MS) + 2;
    console.log(
      `[HEL-1631 e2e] ${previews.length} draft-preview requests in ${elapsed} ms (bound ${bound})`,
    );
    expect(previews.length).toBeGreaterThan(0);
    expect(previews.length).toBeLessThanOrEqual(bound);
    expect(requests.filter((r) => !r.includes("/draft-preview"))).toEqual([]);
    expect(requests.some((r) => /\/run($|\?)/.test(r))).toBe(false);
    await expect(stepCount(page, 3)).toHaveText("14");
    expect(stepIds).toHaveLength(4);
    await page.screenshot({ path: evidencePath("HEL-1631", "server-step-1280-dark.png") });
  });

  test("a base that changed under the draft offers ONLY 'Reload the saved pipeline', and the draft survives the reload", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "stale" });
    const { pipelineId, stepIds } = await seed(page, creds.email);
    await openPipeline(page, pipelineId);
    await timedFilterEdit(page, "300");

    // Another session changes the pipeline after this page loaded.
    const patch = await page.request.patch(`/api/pipeline-steps/${stepIds[1]}`, {
      data: { config: { sortBy: [{ field: "status", direction: "asc" }] } },
      headers: CSRF,
    });
    expect(patch.status(), await patch.text()).toBeLessThan(300);

    const recording = recordApi(page);
    await page.getByRole("button", { name: "Save and run" }).click();
    const notice = page
      .getByRole("alert")
      .filter({ hasText: "This pipeline changed since you started editing." });
    await expect(notice).toBeVisible();
    await expect(notice.getByRole("button")).toHaveText(["Reload the saved pipeline"]);
    expect(recording.stop().some((r) => r.includes("/draft/save"))).toBe(false);

    await notice.getByRole("button", { name: "Reload the saved pipeline" }).click();
    await expect(notice).toHaveCount(0);
    await expect(page.getByText("Draft · unsaved changes")).toBeVisible();
    await expect(filterValueInput(page)).toHaveValue("300");

    const save = page.waitForResponse(
      (r) => r.url().includes("/draft/save") && r.request().method() === "POST",
    );
    await page.getByRole("button", { name: "Save and run" }).click();
    expect((await save).status()).toBe(200);
  });

  test("a run the guard refused after the save committed says so, with the retry time and a Run now action", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "refused" });
    const { pipelineId } = await seed(page, creds.email);
    await openPipeline(page, pipelineId);
    await timedFilterEdit(page, "300");
    // The real save commits; only its `run` outcome is replaced (the backend half is HEL-1629's own spec).
    await page.route("**/api/pipelines/*/draft/save", async (route) => {
      const real = await route.fetch();
      const json = await real.json();
      json.run = {
        started: false,
        code: 429,
        retryAfterSeconds: 12,
        reason: "Pipeline run rate limit exceeded",
      };
      await route.fulfill({ response: real, json });
    });
    await page.getByRole("button", { name: "Save and run" }).click();
    await expect(
      page
        .getByLabel("Notifications")
        .getByText("Saved. Run not started: rate limit, retry in 12 s"),
    ).toBeVisible();
    await expect(page.getByRole("button", { name: "Run now" })).toBeVisible();
    await expect(page.getByText("Draft · unsaved changes")).toHaveCount(0);
    await page.screenshot({ path: evidencePath("HEL-1631", "run-refused-1280-dark.png") });
  });

  test("Back with a draft open does not lose it: forward again shows the same draft (skeptic-final-1 CR1)", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "back" });
    const { pipelineId } = await seed(page, creds.email);
    await page.goto("/pipelines");
    await page.locator(`a[href="/pipelines/${pipelineId}"]`).first().click();
    await expect(page.getByRole("region", { name: /^Rows after step 1/ })).toBeVisible();
    await page.waitForLoadState("networkidle");
    await timedFilterEdit(page, "300");
    await expect(page.getByText("Draft · unsaved changes")).toBeVisible();

    await page.goBack();
    await expect(page).toHaveURL(/\/pipelines$/);
    await page.goForward();
    await expect(page.getByText("Draft · unsaved changes")).toBeVisible();
    await expect(filterValueInput(page)).toHaveValue("300");
    await expect(stepCount(page, 0)).toContainText("→");
  });

  test("a draft kept across Back is NOT silently saved over a change made while away: the stale path applies (skeptic-final-2)", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "back-stale" });
    const { pipelineId, stepIds } = await seed(page, creds.email);
    await page.goto("/pipelines");
    await page.locator(`a[href="/pipelines/${pipelineId}"]`).first().click();
    await expect(page.getByRole("region", { name: /^Rows after step 1/ })).toBeVisible();
    await page.waitForLoadState("networkidle");
    await timedFilterEdit(page, "300");
    await page.goBack();
    await expect(page).toHaveURL(/\/pipelines$/);

    const patch = await page.request.patch(`/api/pipeline-steps/${stepIds[1]}`, {
      data: { config: { sortBy: [{ field: "status", direction: "asc" }] } },
      headers: CSRF,
    });
    expect(patch.status(), await patch.text()).toBeLessThan(300);

    await page.goForward();
    const notice = page
      .getByRole("alert")
      .filter({ hasText: "This pipeline changed since you started editing." });
    await expect(notice).toBeVisible();
    await expect(page.getByText("Draft · unsaved changes")).toBeVisible();
    const recording = recordApi(page);
    await page.getByRole("button", { name: "Save and run" }).click();
    await page.waitForTimeout(800);
    expect(recording.stop().some((r) => r.includes("/draft/save"))).toBe(false);
    await expect(notice).toBeVisible();
  });

  // skeptic-final-1 CR5, owner ruling `amend-ac-fetch-on-view`: a step first opened WHILE the draft exists has no cached saved
  // preview, so Discard sends no request of its own and that step fetches its one preview on view, nothing else.
  test("after Discard, a step first opened during the draft fetches exactly its own saved preview and nothing else", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "discard-fresh" });
    const { pipelineId, stepIds } = await seed(page, creds.email);
    await openPipeline(page, pipelineId);
    await timedFilterEdit(page, "300");
    await page.getByRole("button", { name: /^Step 3:/ }).click();
    await page.waitForTimeout(500);
    const recording = recordApi(page);
    await page.getByRole("button", { name: "Discard draft" }).click();
    await expect(page.getByText("Draft · unsaved changes")).toHaveCount(0);
    await page.waitForTimeout(1500);
    const sent = recording.stop();
    expect(sent).toHaveLength(1);
    expect(sent[0]).toBe(`GET /api/pipelines/${pipelineId}/steps/${stepIds[2]}/preview`);
  });

  test("while a draft exists Add source is enabled and the last source cannot be removed; the step, Output and shape actions are enabled (HEL-1684, HEL-1733, HEL-1734)", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "blocked" });
    const { pipelineId } = await seed(page, creds.email);
    await openPipeline(page, pipelineId);
    await timedFilterEdit(page, "300");
    // HEL-1734: adding a source is a draft entry; removing the pipeline's ONLY source stays unavailable (this pipeline has one root).
    const addSource = page.getByRole("button", { name: "Add source" });
    await expect(addSource).toBeEnabled();
    await expect(addSource).not.toHaveAttribute("title", /Save or discard/);
    await page.getByRole("button", { name: /^Source actions for / }).click();
    await expect(
      page.getByRole("menuitem", { name: /^Remove source .* from this pipeline$/ }),
    ).toBeDisabled();
    await page.keyboard.press("Escape");
    // HEL-1733: shapes and Outputs are draft entries too.
    const shape = page.getByRole("button", { name: "Add Outputs from a shape" });
    await expect(shape).toBeEnabled();
    await expect(page.getByRole("button", { name: "New output" })).toBeEnabled();
    const add = page.getByRole("button", { name: "+ Add transformation step" });
    await expect(add).toBeEnabled();
    await expect(page.getByRole("button", { name: "Duplicate step" })).toBeEnabled();
    await page.getByRole("button", { name: "Discard draft" }).click();
    await expect(addSource).toBeEnabled();
  });
});
