import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { clickRowMenuItem, spineRows } from "./support/pipelineSpine";
import {
  CSRF,
  AUTH,
  DRAFT_TEXT,
  SAVED_OUTPUT,
  seed,
  recordApi,
  forbidden,
  outputCards,
  outputNames,
  openPipeline,
  closeStepSheet,
  openDraft,
  outputSheet,
  sheetReady,
  saveAndRun,
  NEW,
  ACTIONS,
} from "./support/hel1733-draft-outputs-shapes";
import { createOnStepOne } from "./support/hel1733-draft-outputs-shapes-drafts";

// HEL-1733: Output create, edit and delete, shapes and the aggregate tail are DRAFT entries while a pipeline draft is
// open. Each of the eight actions, with a draft already open: is enabled; sends no Output/step write and no request that
// names a client id (`draft-...`); shows the change in the spine's Outputs section; and Save & run then sends ONE
// `draft/save` whose body carries it. After a reload the saved Outputs equal what the draft showed. Desktop runs in
// light, the 375px phone in dark; one desktop-dark and one phone-light smoke cover the other pairs. Every wait is a
// readiness signal (an aria-current row, a loaded row count, the sheet's populated field picker).
// Part of HEL-1733 split by HEL-1778 (hel1733-draft-outputs-shapes.spec.ts): the drafts part; shared code in support/hel1733-draft-outputs-shapes.ts.

const KEPT_DRAFT_PREFIX = "helio.pipelineDraft.";
const PIPELINES_LIST = /\/pipelines$/;

/** Opens the pipeline through the list (so Back/Forward return to it) and waits for step 1's saved count. */
async function openFromList(page: Page, pipelineId: string): Promise<void> {
  await page.goto("/pipelines");
  await page.locator(`a[href="/pipelines/${pipelineId}"]`).first().click();
  await expect(page.getByRole("button", { name: /^Step 1: Filter rows, 14 rows/ })).toBeVisible();
  await expect(outputCards(page).first()).toHaveText(SAVED_OUTPUT);
}

test.describe("HEL-1733 draft Outputs: kept drafts, stale base, undo, the draft-aware sheet, a shape with an Output (live)", () => {
  test.use({ viewport: { width: 1280, height: 800 }, actionTimeout: 15_000 });
  test.setTimeout(120_000);

  test("a draft with a created Output survives Back and Forward and shows it again", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "kept", isolate: true });
    const { pipelineId } = await seed(page);
    await openFromList(page, pipelineId);
    await openDraft(page, "desktop");
    await createOnStepOne(page, NEW);
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT, NEW]);

    await page.goBack();
    await expect(page).toHaveURL(PIPELINES_LIST);
    await page.goForward();
    await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT, NEW]);
    await expect(page.getByRole("alert").filter({ hasText: "changed since" })).toHaveCount(0);
  });

  test("[guard] a draft kept in the v2 format (no Outputs in it) restores, and is NOT stale", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "v2" });
    const { pipelineId } = await seed(page);
    await openPipeline(page, pipelineId, "light");
    await openDraft(page, "desktop");
    const key = KEPT_DRAFT_PREFIX + pipelineId;
    await expect
      .poll(() => page.evaluate((k) => window.sessionStorage.getItem(k), key))
      .not.toBeNull();
    // Rewrite the kept copy exactly as the previous build stored it: version 2, no `outputEdits`, no `outputsBase`.
    await page.evaluate((k) => {
      const kept = JSON.parse(window.sessionStorage.getItem(k) ?? "{}") as {
        overlay: { ops: unknown; configs: unknown; enabled: unknown };
        base: string;
      };
      window.sessionStorage.setItem(
        k,
        JSON.stringify({
          overlay: {
            version: 2,
            ops: kept.overlay.ops,
            configs: kept.overlay.configs,
            enabled: kept.overlay.enabled,
          },
          base: kept.base,
        }),
      );
    }, key);
    await page.goto("/pipelines");
    await page.goto(`/pipelines/${pipelineId}`);
    await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
    await expect(outputCards(page).first()).toHaveText(SAVED_OUTPUT);
    await expect(page.getByRole("alert").filter({ hasText: "changed since" })).toHaveCount(0);
  });

  test("a stale base keeps an Output edit: Reload re-applies it and Save & run sends it", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "stale", isolate: true });
    const { pipelineId, stepIds, outputId } = await seed(page);
    await openFromList(page, pipelineId);
    await openDraft(page, "desktop");
    await ACTIONS[3].run(page, "desktop");
    await expect.poll(() => outputNames(page)).toEqual(["hel1733 renamed"]);
    await page.goBack();
    await expect(page).toHaveURL(PIPELINES_LIST);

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
    await expect.poll(() => outputNames(page)).toEqual(["hel1733 renamed"]);
    const recording = recordApi(page);
    await page.getByRole("button", { name: "Save and run" }).click();
    await page.waitForTimeout(800);
    expect(recording.stop().some((r) => r.includes("/draft/save"))).toBe(false);

    await notice.getByRole("button", { name: "Reload the saved pipeline" }).click();
    await expect(notice).toHaveCount(0);
    await expect.poll(() => outputNames(page)).toEqual(["hel1733 renamed"]);
    const body = await saveAndRun(page);
    expect(body.outputs[0]).toMatchObject({ id: outputId, name: "hel1733 renamed" });
  });

  test("Undo after saving a created Output and an edit of it restores the prior Outputs", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "undo" });
    const { pipelineId } = await seed(page);
    const read = async () => {
      const res = await page.request.get(`/api/pipelines/${pipelineId}?definition=true`);
      return (await res.json()) as { fingerprint: string };
    };
    const original = await read();
    await openPipeline(page, pipelineId, "light");
    await openDraft(page, "desktop");
    await createOnStepOne(page, NEW);
    await page.getByRole("button", { name: `Open ${NEW} output` }).click();
    const s = outputSheet(page);
    await sheetReady(page);
    await s.getByLabel("Name").fill("hel1733 edited new");
    await s.getByRole("button", { name: "Save", exact: true }).click();
    await expect(s).toBeHidden();
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT, "hel1733 edited new"]);

    const body = await saveAndRun(page);
    expect(body.outputs.filter((o) => o.clientId !== undefined)).toHaveLength(1);
    await expect(page.getByLabel("Notifications").getByText("Saved.")).toBeVisible();
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT, "hel1733 edited new"]);

    await page.getByRole("button", { name: "Undo" }).click();
    await expect(page.getByLabel("Notifications").getByText("Undone.")).toBeVisible();
    expect((await read()).fingerprint).toBe(original.fingerprint);
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT]);
  });

  test("the sheet on a draft-new step lists the draft's columns from the server projection and names no draft id in any request", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "sheet" });
    const { pipelineId } = await seed(page);
    await openPipeline(page, pipelineId, "light");
    await openDraft(page, "desktop");
    await clickRowMenuItem(page, 0, "Insert step after");
    const option = page.locator("#step-palette-option-limit");
    await expect(option).toBeVisible();
    await option.click();
    await expect(option).toBeHidden();
    await expect(spineRows(page).nth(1).locator(".spine-row__count")).toHaveText(/\d/);

    const recording = recordApi(page);
    await clickRowMenuItem(page, 1, "Add output");
    const s = outputSheet(page);
    await sheetReady(page);
    await s.getByRole("combobox", { name: "Group by field" }).click();
    await expect(page.getByRole("option", { name: "status" }).first()).toBeVisible();
    await expect(page.getByRole("option", { name: "duration_s" }).first()).toBeVisible();
    await page.keyboard.press("Escape");
    await s.getByRole("button", { name: "Cancel" }).click();
    await expect(s).toBeHidden();
    const log = recording.stop();
    expect(
      log.filter((r) => /draft-[0-9a-z]/.test(r.replace(/\/draft-preview/g, ""))),
      "no request names a draft id",
    ).toEqual([]);
    expect(log.filter((r) => r.includes("/analyze-proposal"))).not.toHaveLength(0);
    expect(forbidden(log)).toEqual([]);
  });

  test("(stubbed /expand) a shape with an Output is one draft entry: the step and the Output are saved together", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "shapeout" });
    const { pipelineId } = await seed(page);
    await page.route("**/api/pipeline-shapes/passthrough/expand", (route) =>
      route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({
          steps: [{ clientId: "step-0", kind: "select", config: { fields: ["date", "status"] } }],
          outputs: [{ nodeStepId: "step-0", kind: "table", name: "Shape output", config: {} }],
        }),
      }),
    );
    await openPipeline(page, pipelineId, "light");
    await openDraft(page, "desktop");
    await closeStepSheet(page);
    await ACTIONS[6].run(page, "desktop");
    await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT, "Shape output"]);
    const body = await saveAndRun(page);
    expect(body.steps.filter((st) => st.clientId !== undefined)).toHaveLength(1);
    const created = body.outputs.filter((o) => o.clientId !== undefined);
    expect(created).toHaveLength(1);
    expect(created[0].nodeStepClientId).toBeTruthy();
  });
});
