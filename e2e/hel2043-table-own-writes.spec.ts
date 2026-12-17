import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { CARD, applyInLauncher } from "./support/hel2043-open-over";
import type { WorldIds } from "./support/hel2043-matrix-rows";
import {
  VIEWPORTS,
  clientNavigate,
  openProposalConversation,
} from "./support/hel2043-proposal-card";

// HEL-2043 (cycle 9 follow-up): a table's own writes are part of what it knows the server holds. Driven over a real apply, for the
// filter. (a) an own write in flight while an UNRELATED apply lands keeps the reader's typing; (b) an apply that brings back the
// value the table was mounted with, after the reader saved another, replaces what the reader sees. Opt-in with the refresh grid.
const FULL = Boolean(process.env.HELIO_REFRESH_MATRIX);
type World = WorldIds & { output1: string; pipeline: string };

async function open(
  page: Page,
  request: APIRequestContext,
  label: string,
  edit: (w: World) => unknown,
) {
  let world!: World;
  const made = await openProposalConversation(page, request, {
    kind: "patch",
    label,
    theme: "light",
    ...VIEWPORTS[1],
    prepare: async (_r, w) => {
      world = w as unknown as World;
      return [edit(world)];
    },
  });
  await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toBeVisible();
  await clientNavigate(page, `/dashboards/${made.dashboardId}`);
  return world;
}
const panel = (page: Page) =>
  page
    .locator(".react-grid-item")
    .filter({ has: page.getByRole("heading", { name: "Orders" }) })
    .first();
async function quick(page: Page) {
  const toggle = panel(page).getByRole("button", { name: /^Filters/ });
  if ((await toggle.getAttribute("aria-expanded")) === "false") await toggle.click();
  return panel(page).getByRole("textbox", { name: "Quick filter across all columns" });
}
// Ctrl+J is swallowed while a text field has focus: leave it first, as a reader reaching for the shortcut would.
const apply = async (page: Page) => {
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
  await applyInLauncher(page);
};
const filterOf = async (request: APIRequestContext, id: string) =>
  ((await (await request.get(`/api/outputs/${id}`)).json()) as { config: Record<string, unknown> })
    .config.columnFilters ?? null;

test("table | a filter write in flight when an unrelated apply lands keeps the reader's typing, and the server ends on it", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, "opt-in with the full refresh grid: HELIO_REFRESH_MATRIX=1");
  const world = await open(page, request, "own-inflight", (w) => ({
    target: { kind: "pipeline", id: w.pipeline },
    op: "update",
    patch: { name: "ZED pipe" },
  }));
  await expect(panel(page).locator('th[title="amount"]')).toBeVisible();
  let release: () => void = () => undefined;
  const gate = new Promise<void>((resolve) => (release = resolve));
  await page.route(/\/api\/outputs\/[^/]+$/, async (route) => {
    const body = route.request().postData() ?? "";
    if (route.request().method() === "PATCH" && body.includes("west")) await gate;
    await route.continue();
  });
  const input = await quick(page);
  await input.fill("we");
  await expect.poll(() => filterOf(request, world.output1)).toMatchObject({ quick: "we" });
  await input.fill("west");
  await page.waitForTimeout(600);
  await apply(page);
  await page.waitForTimeout(2500);
  await expect(await quick(page)).toHaveValue("west");
  release();
  await expect.poll(() => filterOf(request, world.output1)).toMatchObject({ quick: "west" });
  await page.waitForTimeout(3000);
  await expect(await quick(page)).toHaveValue("west");
});

test("table | an apply that clears the filter replaces the one the reader saved after mounting without it", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, "opt-in with the full refresh grid: HELIO_REFRESH_MATRIX=1");
  const world = await open(page, request, "own-clear", (w) => ({
    target: { kind: "output", id: w.output1 },
    op: "update",
    patch: { config: { columnFilters: null } },
  }));
  await expect(panel(page).locator('th[title="amount"]')).toBeVisible();
  const input = await quick(page);
  await input.fill("west");
  await expect.poll(() => filterOf(request, world.output1)).toMatchObject({ quick: "west" });
  await apply(page);
  await expect(await quick(page)).toHaveValue("", { timeout: 15_000 });
  await expect(panel(page).locator("tbody tr")).toHaveCount(3);
  await expect.poll(() => filterOf(request, world.output1)).toBeNull();
});
