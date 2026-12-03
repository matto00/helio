import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  AUTH,
  DRAFT_TEXT,
  post,
  seed,
  recordApi,
  sourceCards,
  draftCards,
  openPipeline,
  openDraft,
  addSource,
  removeSource,
  saveAndRun,
  storedRoots,
  forbidden,
} from "./support/hel1734-draft-roots";

// HEL-1734: adding and removing a source (a root) are DRAFT entries while a pipeline draft is open. Each action, with a draft already
// open: is enabled; sends no `/roots` write; shows the change in the spine's Sources section (a drafted source reads "New · not
// saved"); and Save & run sends ONE `draft/save` whose body carries `roots`. Discard drops them, a kept draft restores them after a
// reload, and a stale base keeps them through "Reload the saved pipeline". Desktop runs in light, the 375px phone in dark.

test.describe("HEL-1734 draft roots (live)", () => {
  test.setTimeout(180_000);

  test("Discard drops a drafted source and a drafted removal: no root request is made", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 800 });
    await registerAndLogin(page, request, { ...AUTH, label: "discard" });
    const seeded = await seed(page);
    await openPipeline(page, seeded.pipelineId, "dark");
    await openDraft(page, "desktop");
    const recording = recordApi(page);
    await addSource(page, "desktop", seeded.names.c);
    await removeSource(page, seeded.names.b);
    await expect(sourceCards(page)).toHaveCount(2);
    await expect(draftCards(page)).toHaveCount(1);
    await page.getByRole("button", { name: "Discard draft" }).click();
    await expect(sourceCards(page)).toHaveCount(2);
    await expect(draftCards(page)).toHaveCount(0);
    await expect(sourceCards(page).nth(1)).toContainText(seeded.names.b);
    expect(forbidden(recording.stop())).toEqual([]);
    expect(await storedRoots(page, seeded.pipelineId)).toEqual([seeded.names.a, seeded.names.b]);
  });

  test("a kept draft restores a drafted add and a drafted removal after a reload, and saves them", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 800 });
    await registerAndLogin(page, request, { ...AUTH, label: "kept" });
    const seeded = await seed(page);
    await openPipeline(page, seeded.pipelineId, "light");
    await openDraft(page, "desktop");
    await addSource(page, "desktop", seeded.names.c);
    await removeSource(page, seeded.names.b);
    await expect(sourceCards(page)).toHaveCount(2);

    await page.reload();
    await expect(page.getByText(DRAFT_TEXT).first()).toBeVisible();
    await expect(sourceCards(page)).toHaveCount(2);
    await expect(draftCards(page)).toHaveCount(1);
    await expect(draftCards(page).first()).toContainText(seeded.names.c);
    await expect(page.getByRole("alert").filter({ hasText: "changed since" })).toHaveCount(0);
    await expect(page.locator(".spine-source-card", { hasText: seeded.names.b })).toHaveCount(0);

    const first = page.waitForResponse(
      (r) => r.url().includes("/draft/save") && r.request().method() === "POST",
    );
    await page.getByRole("button", { name: "Save and run" }).click();
    expect((await first).status()).toBe(422);
    const saved = page.waitForResponse(
      (r) => r.url().includes("/draft/save") && r.request().method() === "POST" && r.status() < 300,
    );
    await page
      .getByRole("dialog", { name: "Confirm removals" })
      .getByRole("button", { name: "Remove and save" })
      .click();
    await saved;
    expect(await storedRoots(page, seeded.pipelineId)).toEqual([seeded.names.a, seeded.names.c]);
  });

  test("a stale base (another writer added a source) keeps the drafted source through Reload, then saves", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 800 });
    await registerAndLogin(page, request, { ...AUTH, label: "stale" });
    const seeded = await seed(page);
    await openPipeline(page, seeded.pipelineId, "light");
    await openDraft(page, "desktop");
    await addSource(page, "desktop", seeded.names.c);

    await post(page, `/api/pipelines/${seeded.pipelineId}/roots`, { sourceId: seeded.sourceIds.d });

    await page.getByRole("button", { name: "Save and run" }).click();
    const notice = page
      .getByRole("alert")
      .filter({ hasText: "This pipeline changed since you started editing." });
    await expect(notice).toBeVisible();
    await notice.getByRole("button", { name: "Reload the saved pipeline" }).click();
    await expect(notice).toHaveCount(0);
    // The saved roots now include d; the draft's own added source follows them.
    await expect(sourceCards(page)).toHaveCount(4);
    await expect(draftCards(page)).toHaveCount(1);
    await expect(draftCards(page).first()).toContainText(seeded.names.c);

    const body = await saveAndRun(page);
    expect(body.roots).toHaveLength(4);
    expect(await storedRoots(page, seeded.pipelineId)).toEqual([
      seeded.names.a,
      seeded.names.b,
      seeded.names.d,
      seeded.names.c,
    ]);
  });

  // The visual record: a drafted source and a drafted removal side by side, in every theme and width.
  for (const size of [
    { viewport: "desktop" as const, width: 1280, height: 800 },
    { viewport: "phone" as const, width: 375, height: 812 },
  ]) {
    for (const theme of ["light", "dark"] as const) {
      test(`${size.viewport} ${theme}: the drafted source card and the drafted removal read as draft changes (screenshots)`, async ({
        page,
        request,
      }) => {
        await page.setViewportSize({ width: size.width, height: size.height });
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `shots-${size.viewport}-${theme}`,
        });
        const seeded = await seed(page);
        await openPipeline(page, seeded.pipelineId, theme);
        await openDraft(page, size.viewport);
        await addSource(page, size.viewport, seeded.names.c);
        await expect(draftCards(page)).toHaveCount(1);
        await page.screenshot({
          path: evidencePath("HEL-1734", `shots-added-${size.viewport}-${theme}.png`),
        });
        await removeSource(page, seeded.names.b);
        await expect(sourceCards(page)).toHaveCount(2);
        await page.screenshot({
          path: evidencePath("HEL-1734", `shots-added-and-removed-${size.viewport}-${theme}.png`),
        });
      });
    }
  }
});
