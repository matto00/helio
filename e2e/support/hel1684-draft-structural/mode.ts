import { expect, test } from "@playwright/test";
import { type ApiRequestCounter, attachApiRequestCounter } from "../apiRequestCounter";
import { registerAndLogin } from "../auth";
import { evidencePath } from "../evidencePath";
import { spineRows } from "../pipelineSpine";
import { AUTH, type Theme, type Viewport, recordApi, seed, stepWrites } from "./base";
import { type Action } from "./actions";
import { DRAFT_TEXT, closeSheet, openDraft, openPipeline, titles } from "./ui";
import { rowCount, saveAndRun } from "./save";

export function describeMode(
  viewport: Viewport,
  theme: Theme,
  actions: Action[],
  discard: boolean,
) {
  test.describe(`HEL-1684 draft structure actions: ${viewport}, ${theme} (live)`, () => {
    test.use({
      viewport: viewport === "phone" ? { width: 375, height: 812 } : { width: 1280, height: 800 },
    });
    test.setTimeout(120_000);
    // A disabled control fails its click after this, not after the whole test timeout.
    test.use({ actionTimeout: 15_000 });

    let counter: ApiRequestCounter;
    test.beforeEach(({ page }) => {
      counter = attachApiRequestCounter(page);
    });
    test.afterEach(async () => {
      await counter.settle();
      expect(counter.report().count429, `rate-limited: ${counter.describe()}`).toBe(0);
    });

    for (const action of actions) {
      test(`${action.name}: a draft entry, saved atomically with the structure the draft showed`, async ({
        page,
        request,
      }) => {
        const creds = await registerAndLogin(page, request, {
          ...AUTH,
          label: `${viewport}-${action.name.replace(/\W+/g, "")}`,
        });
        const { pipelineId, stepIds } = await seed(page, creds.email);
        await openPipeline(page, pipelineId, theme);
        await openDraft(page, viewport);

        const recording = recordApi(page);
        await action.run(page, viewport);
        await closeSheet(page);
        await expect.poll(() => titles(page), { timeout: 10_000 }).toEqual(action.expected);
        await expect(rowCount(page)).toHaveCount(action.expected.length);
        if (action.newRow !== undefined) {
          await expect(spineRows(page).nth(action.newRow).locator(".spine-row__count")).toHaveText(
            /\d/,
          );
        }
        await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
        const summaries = await spineRows(page).locator(".spine-row__summary").allTextContents();
        await page.screenshot({
          path: evidencePath(
            "HEL-1684",
            `${viewport}-${theme}-${action.name.replace(/\W+/g, "-")}-draft.png`,
          ),
        });
        await page.waitForTimeout(800);
        expect(stepWrites(recording.stop()), "no step write, no client id on the wire").toEqual([]);

        const body = await saveAndRun(page);
        const clientIds = body.steps.filter((s) => s.clientId !== undefined);
        expect(clientIds, JSON.stringify(body.steps)).toHaveLength(action.addsStep ? 1 : 0);
        expect(body.steps.filter((s) => s.clientId !== undefined && s.id !== undefined)).toEqual(
          [],
        );
        expect(body.steps).toHaveLength(action.expected.length);
        action.verifyBody?.(body.steps, stepIds);
        await expect(page.getByLabel("Notifications").getByText("Saved.")).toBeVisible();
        await expect(page.getByText(DRAFT_TEXT)).toHaveCount(0);

        // Reload the saved pipeline. Not openPipeline: after this save the first row no longer reads "14 rows".
        await page.goto(`/pipelines/${pipelineId}`);
        await expect(spineRows(page).first()).toBeVisible();
        await expect.poll(() => titles(page)).toEqual(action.expected);
        await expect
          .poll(() => spineRows(page).locator(".spine-row__summary").allTextContents())
          .toEqual(summaries);
      });

      if (discard && !action.desktopOnly) {
        test(`${action.name}: Discard restores the saved pipeline with no request`, async ({
          page,
          request,
        }) => {
          const creds = await registerAndLogin(page, request, {
            ...AUTH,
            label: `${viewport}-d-${action.name.replace(/\W+/g, "")}`,
          });
          const { pipelineId } = await seed(page, creds.email);
          await openPipeline(page, pipelineId, theme);
          // Step 1's saved rows must be on the page before the first edit. An answer that lands while the draft is open is not
          // held, so Discard would make the page read those rows again; this test does not cover that case (HEL-2326).
          await expect(
            page.getByRole("region", { name: "Rows after step 1" }).locator(".step-preview__count"),
          ).toHaveText("14 rows");
          const saved = await titles(page);
          await openDraft(page, viewport);
          await action.run(page, viewport);
          await closeSheet(page);
          await expect.poll(() => titles(page)).toEqual(action.expected);

          const recording = recordApi(page);
          await page.getByRole("button", { name: "Discard draft" }).click();
          await expect(page.getByText(DRAFT_TEXT)).toHaveCount(0);
          await expect.poll(() => titles(page)).toEqual(saved);
          await page.waitForTimeout(1200);
          expect(recording.stop()).toEqual([]);
        });
      }
    }
  });
}
