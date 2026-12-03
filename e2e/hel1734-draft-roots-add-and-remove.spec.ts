import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  AUTH,
  type Viewport,
  type Theme,
  seed,
  recordApi,
  sourceCards,
  draftCards,
  openPipeline,
  openDraft,
  addSource,
  removeSource,
  type Body,
  saveAndRun,
  storedRoots,
  forbidden,
} from "./support/hel1734-draft-roots";

// HEL-1734: adding and removing a source (a root) are DRAFT entries while a pipeline draft is open. Each action, with a draft already
// open: is enabled; sends no `/roots` write; shows the change in the spine's Sources section (a drafted source reads "New · not
// saved"); and Save & run sends ONE `draft/save` whose body carries `roots`. Discard drops them, a kept draft restores them after a
// reload, and a stale base keeps them through "Reload the saved pipeline". Desktop runs in light, the 375px phone in dark.

const VARIANTS: { viewport: Viewport; theme: Theme; size: { width: number; height: number } }[] = [
  { viewport: "desktop", theme: "light", size: { width: 1280, height: 800 } },
  { viewport: "phone", theme: "dark", size: { width: 375, height: 812 } },
];

test.describe("HEL-1734 draft roots (live)", () => {
  test.setTimeout(180_000);

  for (const v of VARIANTS) {
    test(`${v.viewport} ${v.theme}: add a source in a draft, see it, and Save & run sends it in ONE draft/save`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize(v.size);
      await registerAndLogin(page, request, { ...AUTH, label: `add-${v.viewport}` });
      const seeded = await seed(page);
      await openPipeline(page, seeded.pipelineId, v.theme);
      await openDraft(page, v.viewport);

      const recording = recordApi(page);
      await addSource(page, v.viewport, seeded.names.c);
      await expect(sourceCards(page)).toHaveCount(3);
      await expect(draftCards(page)).toHaveCount(1);
      await expect(draftCards(page).first()).toContainText(seeded.names.c);
      await expect(draftCards(page).first()).toContainText("New · not saved");
      await page.screenshot({
        path: evidencePath("HEL-1734", `add-source-${v.viewport}-${v.theme}.png`),
      });

      const body = await saveAndRun(page);
      expect(forbidden(recording.stop())).toEqual([]);
      expect(body.roots).toHaveLength(3);
      expect(body.roots?.slice(0, 2)).toEqual([
        { id: seeded.rootIds[0] },
        { id: seeded.rootIds[1] },
      ]);
      expect(body.roots?.[2]).toMatchObject({ sourceId: seeded.sourceIds.c });
      expect(body.roots?.[2].clientId).toMatch(/^draft-/);
      await expect(page.getByLabel("Notifications").getByText("Saved.")).toBeVisible();
      await expect(draftCards(page)).toHaveCount(0);
      await expect(sourceCards(page)).toHaveCount(3);
      expect(await storedRoots(page, seeded.pipelineId)).toEqual([
        seeded.names.a,
        seeded.names.b,
        seeded.names.c,
      ]);
    });

    test(`${v.viewport} ${v.theme}: remove a source in a draft, confirm the cascade, and Save & run removes it`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize(v.size);
      await registerAndLogin(page, request, { ...AUTH, label: `remove-${v.viewport}` });
      const seeded = await seed(page);
      await openPipeline(page, seeded.pipelineId, v.theme);
      await openDraft(page, v.viewport);

      const recording = recordApi(page);
      await removeSource(page, seeded.names.b);
      await expect(sourceCards(page)).toHaveCount(1);
      await page.screenshot({
        path: evidencePath("HEL-1734", `remove-source-${v.viewport}-${v.theme}.png`),
      });

      const first = page.waitForResponse(
        (r) => r.url().includes("/draft/save") && r.request().method() === "POST",
      );
      await page.getByRole("button", { name: "Save and run" }).click();
      expect((await first).status()).toBe(422);
      const dialog = page.getByRole("dialog", { name: "Confirm removals" });
      await expect(dialog).toBeVisible();
      await expect(dialog.getByText(`Source: ${seeded.names.b}`)).toBeVisible();
      const saved = page.waitForResponse(
        (r) =>
          r.url().includes("/draft/save") && r.request().method() === "POST" && r.status() < 300,
      );
      await dialog.getByRole("button", { name: "Remove and save" }).click();
      const body = JSON.parse((await saved).request().postData() ?? "{}") as Body;
      expect(forbidden(recording.stop())).toEqual([]);
      expect(body.roots).toEqual([{ id: seeded.rootIds[0] }]);
      expect(body.confirmCascade?.rootIds).toEqual([seeded.rootIds[1]]);
      await expect(page.getByLabel("Notifications").getByText("Saved.")).toBeVisible();
      expect(await storedRoots(page, seeded.pipelineId)).toEqual([seeded.names.a]);
      // The last source stays: its remove item is disabled.
      await page.getByRole("button", { name: `Source actions for ${seeded.names.a}` }).click();
      await expect(
        page.getByRole("menuitem", { name: `Remove source ${seeded.names.a} from this pipeline` }),
      ).toBeDisabled();
    });
  }
});
