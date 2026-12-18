import { expect, test } from "@playwright/test";

import { dragFirstCardDown } from "./support/hel1575-dashboard-tabs";
import { clientNavigate } from "./support/hel2043-proposal-card";
import { CARD, applyInLauncher, openOver, shows } from "./support/hel2043-open-over";
import { PIPELINE_PAGE_ROWS, ROWS } from "./support/hel2043-matrix-rows";
import { STEP_ROWS } from "./support/hel2043-matrix-steps";

// HEL-2043 (evaluation-5) -- the assistant opens with Ctrl+J ON TOP of a live page, so an apply or an Undo lands while that page
// holds its own state: a layout change not saved yet, a pipeline draft, its own copy of the steps. Column "applied from the
// assistant, over the open page" of refresh-matrix.md. Opt-in like the matrix: HELIO_REFRESH_MATRIX=1 runs every row; the
// default run keeps the cells that prove the two defects of evaluation-5 (the open pipeline page, the unsaved layout).

const FULL = Boolean(process.env.HELIO_REFRESH_MATRIX);
const SKIP_REASON =
  "full refresh grid is opt-in: HELIO_REFRESH_MATRIX=1 (the default run keeps the cells that prove evaluation-5, see refresh-matrix.md)";
const DEFAULT_ROWS = new Set(["step-update", "step-create", "step-delete"]);
const APPLY = /\/proposals\/[^/]+\/apply$/;
const UNDO = { name: "Undo", exact: true } as const;

for (const row of [...ROWS, ...PIPELINE_PAGE_ROWS, ...STEP_ROWS]) {
  test(`${row.id} | applied from the assistant, over the open page`, async ({ page, request }) => {
    test.setTimeout(120_000);
    test.skip(!FULL && !DEFAULT_ROWS.has(row.id), SKIP_REASON);
    const { prep } = await openOver(page, request, row, "over");
    await shows(page, prep.undone ?? { present: prep.applied.absent });
    await applyInLauncher(page);
    await shows(page, prep.applied);
    if (prep.undone === null) {
      // HEL-2176: no Undo is offered for a set the server cannot undo.
      await expect(page.getByRole("button", UNDO)).toHaveCount(0);
      return;
    }
    await page.getByRole("button", UNDO).click();
    await shows(page, prep.undone);
  });
}

test("step-update | answered late, with the pipeline page open", async ({ page, request }) => {
  test.setTimeout(120_000);
  const row = STEP_ROWS[0];
  const { prep } = await openOver(page, request, row, "latepage");
  await page.route(APPLY, async (route) => {
    await new Promise((resolve) => setTimeout(resolve, 3000));
    await route.continue();
  });
  const answered = page.waitForResponse(APPLY);
  await page.keyboard.press("Control+j");
  await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await page.keyboard.press("Escape");
  await answered;
  await shows(page, prep.applied);
});

test("step-update | a draft is open when it lands: the draft stays, the stale notice shows", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const { prep } = await openOver(page, request, STEP_ROWS[0], "draft");
  await expect(page.getByText("n ≥ 11", { exact: true }).first()).toBeVisible();
  await page.locator("main").getByRole("button", { name: "ANY (OR)" }).first().click();
  await applyInLauncher(page);
  await expect(page.getByText("This pipeline changed since you started editing.")).toBeVisible();
  // The draft is kept (not replaced by the applied steps) until the reader reloads; reloading keeps it as a diff over the new base.
  await expect(page.getByText(prep.applied.present?.[0] ?? "", { exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Reload the saved pipeline" }).click();
  await expect(page.getByText("This pipeline changed since you started editing.")).toHaveCount(0);
});

// Cycle 7: Discard is a second way out of the stale-draft state, and it must land on the saved pipeline, never the old steps.
for (const surface of ["desktop", "phone"] as const) {
  test(`step-update | a draft is open when it lands, then Discard (${surface}): the page shows the applied step`, async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    test.skip(surface === "phone" && !FULL, SKIP_REASON);
    const { prep } = await openOver(page, request, STEP_ROWS[0], `discard-${surface}`);
    await expect(page.getByText("n ≥ 11", { exact: true }).first()).toBeVisible();
    await page.locator("main").getByRole("button", { name: "ANY (OR)" }).first().click();
    if (surface === "phone") await page.setViewportSize({ width: 390, height: 800 });
    await applyInLauncher(page);
    await expect(page.getByText("This pipeline changed since you started editing.")).toBeVisible();
    // On the phone the "Applied" toast sits over the Discard pill, so the click is dispatched to the button itself.
    const discard = page.getByRole("button", { name: "Discard draft" });
    if (surface === "phone") await discard.dispatchEvent("click");
    else await discard.click();
    await shows(page, prep.applied);
    await expect(page.getByText("This pipeline changed since you started editing.")).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Discard draft" })).toHaveCount(0);
  });
}

test("layout | a drag that is not saved survives an apply from the assistant, and is saved", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  const row = ROWS.find((r) => r.id === "panel-update")!;
  const { prep, world } = await openOver(page, request, row, "drag");
  const ys = async () => {
    const list = await (await request.get("/api/dashboards")).json();
    const d = list.items.find((x: { id: string }) => x.id === world.dashboardId);
    return JSON.stringify(d.layout);
  };
  const before = await ys();
  await expect(page.getByText("Orders", { exact: true }).first()).toBeVisible();
  await dragFirstCardDown(page);
  await applyInLauncher(page);
  await shows(page, prep.applied);
  await expect(page.getByText("Unsaved changes")).toBeVisible();
  await page.getByRole("button", { name: "Save now" }).click();
  await expect(page.getByText("Unsaved changes")).toHaveCount(0);
  await expect.poll(ys, { timeout: 15_000 }).not.toBe(before);
});

test("layout | a drag that is not saved, then a panel is created by the assistant: saved or told, never lost", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  const row = ROWS.find((r) => r.id === "panel-create")!;
  const { prep, world } = await openOver(page, request, row, "dragcreate");
  const first = async () => {
    const list = await (await request.get("/api/dashboards")).json();
    const d = list.items.find((x: { id: string }) => x.id === world.dashboardId);
    return d.layout.lg.find((i: { panelId: string }) => i.panelId === world.panelId)?.y as number;
  };
  const before = await first();
  await expect(page.getByText("Orders", { exact: true }).first()).toBeVisible();
  await dragFirstCardDown(page);
  await applyInLauncher(page);
  await shows(page, prep.applied);
  await page.getByRole("button", { name: "Save now" }).click();
  const told = page.getByText("was not saved", { exact: false });
  await expect
    .poll(async () => (await first()) !== before || (await told.count()) > 0, { timeout: 15_000 })
    .toBe(true);
});

test("panel-update | a title staged on the open page is still shown, and saved, after the assistant renames the panel", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  const row = ROWS.find((r) => r.id === "panel-update")!;
  const { prep, world } = await openOver(page, request, row, "staged");
  const typed = "Staged by the reader";
  await page.getByRole("button", { name: "Orders panel actions" }).click();
  await page.getByRole("menuitem", { name: "Rename" }).click();
  await page.getByLabel("Panel title").fill(typed);
  await page.getByLabel("Panel title").press("Enter");
  await expect(page.getByRole("heading", { name: typed }).first()).toBeVisible();
  await applyInLauncher(page);
  // The refetch after the apply must not hide the staged title: the screen shows what the next flush writes.
  await expect(page.getByRole("heading", { name: typed }).first()).toBeVisible();
  await expect(page.getByText(prep.applied.present?.[0] ?? "", { exact: true })).toHaveCount(0);
  // HEL-2185: bare /dashboards now redirects back to the open dashboard without unmounting the grid, so it
  // no longer flushes staged edits. Leave the dashboard view for real so the unmount flush runs.
  await clientNavigate(page, "/home");
  await expect
    .poll(
      async () => {
        const list = await (
          await request.get(`/api/dashboards/${world.dashboardId}/panels`)
        ).json();
        return JSON.stringify((list.items ?? list).map((p: { title: string }) => p.title));
      },
      { timeout: 15_000 },
    )
    .toContain(typed);
});
