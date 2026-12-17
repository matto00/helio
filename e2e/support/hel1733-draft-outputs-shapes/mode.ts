import { expect, test } from "@playwright/test";
import { attachApiRequestCounter, type ApiRequestCounter } from "../apiRequestCounter";
import { registerAndLogin } from "../auth";
import { evidencePath } from "../evidencePath";
import { spineRows } from "../pipelineSpine";
import {
  AUTH,
  DRAFT_TEXT,
  SAVED_OUTPUT,
  type Theme,
  type Viewport,
  forbidden,
  recordApi,
  seed,
} from "./base";
import { type Action, saveAndRun } from "./save";
import { closeStepSheet, openDraft, openPipeline, outputNames } from "./ui";
import { ACTIONS } from "./actions";

export function describeMode(viewport: Viewport, theme: Theme, actions: Action[]) {
  test.describe(`HEL-1733 draft Outputs and shapes: ${viewport}, ${theme} (live)`, () => {
    test.use({
      viewport: viewport === "phone" ? { width: 375, height: 812 } : { width: 1280, height: 800 },
      actionTimeout: 15_000,
    });
    test.setTimeout(120_000);

    let counter: ApiRequestCounter;
    test.beforeEach(({ page }) => {
      counter = attachApiRequestCounter(page);
    });
    test.afterEach(async () => {
      await counter.settle();
      expect(counter.report().count429, `rate-limited: ${counter.describe()}`).toBe(0);
    });

    for (const action of actions) {
      test(`${action.name}: a draft entry, saved atomically`, async ({ page, request }) => {
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `${viewport}-${action.name.replace(/\W+/g, "")}`,
        });
        const seeded = await seed(page);
        await openPipeline(page, seeded.pipelineId, theme);
        await openDraft(page, viewport);

        const recording = recordApi(page);
        await action.run(page, viewport);
        await closeStepSheet(page);
        await expect.poll(() => outputNames(page), { timeout: 10_000 }).toEqual(action.expected);
        await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
        await page.screenshot({
          path: evidencePath(
            "HEL-1733",
            `${viewport}-${theme}-${action.name.replace(/\W+/g, "-")}-draft.png`,
          ),
        });
        await page.waitForTimeout(800);
        expect(
          forbidden(recording.stop()),
          "no Output/step write, no client id on the wire",
        ).toEqual([]);

        const body = await saveAndRun(page, action.cascade);
        action.verifyBody(body, seeded);
        await expect(page.getByLabel("Notifications").getByText("Saved.")).toBeVisible();
        await expect(page.getByText(DRAFT_TEXT)).toHaveCount(0);
        await page.reload();
        // The reloaded page has settled once step 1 shows its saved count; the Outputs list is then final.
        await expect(spineRows(page).first()).toBeVisible();
        await expect(page.getByText(DRAFT_TEXT)).toHaveCount(0);
        await expect.poll(() => outputNames(page)).toEqual(action.expected);
        await action.verifyStored?.(page, seeded);
        if (action.cascade) {
          const panels = await page.request.get(`/api/dashboards/${seeded.dashboardId}/panels`);
          expect(((await panels.json()) as { items: unknown[] }).items).toHaveLength(0);
        }
      });
    }

    if (viewport === "desktop" && theme === "light") {
      test("Discard drops a created Output with no request", async ({ page, request }) => {
        await registerAndLogin(page, request, { ...AUTH, label: "discard" });
        const seeded = await seed(page);
        await openPipeline(page, seeded.pipelineId, theme);
        await openDraft(page, viewport);
        await ACTIONS[0].run(page, viewport);
        await expect.poll(() => outputNames(page)).toEqual(ACTIONS[0].expected);
        const recording = recordApi(page);
        await page.getByRole("button", { name: "Discard draft" }).click();
        await expect(page.getByText(DRAFT_TEXT)).toHaveCount(0);
        await expect.poll(() => outputNames(page)).toEqual([SAVED_OUTPUT]);
        await page.waitForTimeout(1200);
        expect(recording.stop()).toEqual([]);
      });
    }
  });
}
