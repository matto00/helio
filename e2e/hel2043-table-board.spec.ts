import { expect, test, type APIRequestContext, type Locator, type Page } from "@playwright/test";

import { CSRF_HEADER } from "./support/auth";
import { CARD, applyInLauncher } from "./support/hel2043-open-over";
import type { WorldIds } from "./support/hel2043-matrix-rows";
import {
  VIEWPORTS,
  clientNavigate,
  openProposalConversation,
} from "./support/hel2043-proposal-card";

// HEL-2043 (evaluation-8 CR1/CR2/CR4): an applied table config (sort, filter, pins) must show on an open table without the page
// writing it back, and an open Home must follow an apply. Default run: the pins-written-back cell and one Home cell; the rest is
// opt-in with the grid (HELIO_REFRESH_MATRIX=1).
const FULL = Boolean(process.env.HELIO_REFRESH_MATRIX);
const SKIP_REASON = "opt-in with the full refresh grid: HELIO_REFRESH_MATRIX=1";
const H = { [CSRF_HEADER]: "1" };
type Json = Record<string, unknown>;
type World = WorldIds & { output1: string; pipeline: string };

const TABLE_CASES: Record<string, { before: Json; after: Json }> = {
  sort: { before: {}, after: { columnSort: { key: "amount", direction: "desc" } } },
  filter: { before: {}, after: { columnFilters: { quick: "west" } } },
  pins: {
    before: { columnOrder: ["region", "amount"], pinnedColumns: ["region"] },
    after: { columnOrder: ["amount", "region"], pinnedColumns: ["amount", "region"] },
  },
};

async function savedConfig(request: APIRequestContext, id: string): Promise<Json> {
  const res = await request.get(`/api/outputs/${id}`);
  return ((await res.json()) as { config: Json }).config;
}

/** The Output PATCHes the page itself sends (the apply goes to /api/assistant-conversations, never here). */
function watchOutputWrites(page: Page): string[] {
  const sent: string[] = [];
  page.on("request", (r) => {
    if (r.method() === "PATCH" && /\/api\/outputs\//.test(new URL(r.url()).pathname))
      sent.push(r.postData() ?? "");
  });
  return sent;
}

async function openTable(
  page: Page,
  request: APIRequestContext,
  tag: string,
  name: keyof typeof TABLE_CASES,
  size: { width: number; height: number } = VIEWPORTS[1],
) {
  let world!: World;
  const c = TABLE_CASES[name];
  const made = await openProposalConversation(page, request, {
    kind: "patch",
    label: `table-${tag}`,
    theme: "light",
    ...size,
    prepare: async (r, w) => {
      world = w as unknown as World;
      if (Object.keys(c.before).length) {
        const res = await r.patch(`/api/outputs/${world.output1}`, {
          headers: H,
          data: { config: c.before },
        });
        expect(res.status()).toBeLessThan(300);
      }
      return [
        { target: { kind: "output", id: world.output1 }, op: "update", patch: { config: c.after } },
      ];
    },
  });
  await expect(page.locator(CARD).getByRole("button", { name: "Apply" })).toBeVisible();
  await clientNavigate(page, `/dashboards/${made.dashboardId}`);
  return { board: made.dashboardId, world };
}

const ordersPanel = (page: Page): Locator =>
  page.locator(".react-grid-item, .mobile-panel-stack__item").filter({ hasText: "Orders" }).first();
const header = (scope: Locator, key: string): Locator =>
  scope.locator(`th[title="${key}"]`).first();

test("table | applied pins arrive over the open table and the page writes nothing back (server keeps both pins)", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  const { world } = await openTable(page, request, "pins", "pins");
  await expect(header(ordersPanel(page), "amount")).toBeVisible();
  const sent = watchOutputWrites(page);
  await applyInLauncher(page);
  await expect(ordersPanel(page).getByRole("button", { name: "Unpin column amount" })).toBeVisible({
    timeout: 15_000,
  });
  await page.waitForTimeout(3000);
  expect(sent).toEqual([]);
  expect((await savedConfig(request, world.output1)).pinnedColumns).toEqual(["amount", "region"]);
});

for (const name of ["sort", "filter"] as const) {
  test(`table | an applied ${name} shows on the open board card`, async ({ page, request }) => {
    test.setTimeout(150_000);
    test.skip(!FULL, SKIP_REASON);
    const { world } = await openTable(page, request, name, name);
    await expect(header(ordersPanel(page), "amount")).toBeVisible();
    const sent = watchOutputWrites(page);
    await applyInLauncher(page);
    await expectApplied(ordersPanel(page), name);
    await page.waitForTimeout(2000);
    expect(sent).toEqual([]);
    expect(await savedConfig(request, world.output1)).toMatchObject(TABLE_CASES[name].after);
  });

  test(`table | an applied ${name} shows in the fullscreen view open while it lands`, async ({
    page,
    request,
  }) => {
    test.setTimeout(150_000);
    test.skip(!FULL, SKIP_REASON);
    await openTable(page, request, `${name}-fs`, name);
    await page.getByRole("button", { name: "Fullscreen Orders" }).click();
    const dialog = page.getByRole("dialog");
    await expect(header(dialog, "amount")).toBeVisible();
    await applyInLauncher(page);
    await expectApplied(dialog, name);
  });

  test(`table | an applied ${name} shows on the phone layout`, async ({ page, request }) => {
    test.setTimeout(150_000);
    test.skip(!FULL, SKIP_REASON);
    await openTable(page, request, `${name}-phone`, name, VIEWPORTS[0]);
    await expect(header(ordersPanel(page), "amount")).toBeVisible();
    await applyInLauncher(page);
    await expectApplied(ordersPanel(page), name);
  });
}

async function expectApplied(scope: Locator, name: string) {
  if (name === "sort")
    await expect(header(scope, "amount")).toHaveAttribute("aria-sort", "descending", {
      timeout: 15_000,
    });
  else
    await expect
      .poll(async () => (await scope.locator("tbody tr td").allInnerTexts()).join("|"), {
        timeout: 15_000,
      })
      .not.toContain("east");
}

test("home | an open Home shows a pipeline renamed by an apply, without leaving and returning", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  let world!: World;
  let was = "";
  await openProposalConversation(page, request, {
    kind: "patch",
    label: "home-pipeline",
    theme: "light",
    ...VIEWPORTS[1],
    prepare: async (r, w) => {
      world = w as unknown as World;
      await r.post(`/api/pipelines/${world.pipeline}/run`, { headers: H, data: {} });
      was = ((await (await r.get(`/api/pipelines/${world.pipeline}`)).json()) as { name: string })
        .name;
      return [
        {
          target: { kind: "pipeline", id: world.pipeline },
          op: "update",
          patch: { name: "ZED pipe" },
        },
      ];
    },
  });
  await clientNavigate(page, "/home");
  await expect(page.locator(".home-page")).toContainText(was, { timeout: 30_000 });
  await applyInLauncher(page);
  await expect(page.locator(".home-page")).toContainText("ZED pipe", { timeout: 15_000 });
  await expect(page.locator(".home-page")).not.toContainText(was);
});

test("home | an open Home shows a renamed key-number panel after an apply", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  let world!: World;
  await openProposalConversation(page, request, {
    kind: "patch",
    label: "home-more",
    theme: "light",
    ...VIEWPORTS[1],
    prepare: async (r, w) => {
      world = w as unknown as World;
      return world.panelIds.map((id, i) => ({
        target: { kind: "panel", id },
        op: "update",
        patch: { title: `ZED panel ${i}` },
      }));
    },
  });
  await clientNavigate(page, "/home");
  await expect(page.locator(".home-page")).toBeVisible();
  await page.waitForTimeout(3000);
  const before = await page.locator(".home-page").innerText();
  await applyInLauncher(page);
  await expect
    .poll(async () => (await page.locator(".home-page").innerText()) !== before, {
      timeout: 15_000,
    })
    .toBe(true);
  await expect(page.locator(".home-page")).toContainText("ZED panel");
});

// Home, driven per field (opt-in). A key number shows its panel's title (the server refuses a blank title, so an Output's NAME reaches
// Home only for a panel without one) and its Output's unit; deleting the Output removes the key number.
type HomeWorld = World & { output2: string };
async function openHomeWith(
  page: Page,
  request: APIRequestContext,
  label: string,
  edits: (w: HomeWorld) => unknown[],
) {
  const seen = { pipelineName: "" };
  let world!: HomeWorld;
  await openProposalConversation(page, request, {
    kind: "patch",
    label,
    theme: "light",
    ...VIEWPORTS[1],
    prepare: async (r, w) => {
      world = w as unknown as HomeWorld;
      await r.post(`/api/pipelines/${world.pipeline}/run`, { headers: H, data: {} });
      seen.pipelineName = (
        (await (await r.get(`/api/pipelines/${world.pipeline}`)).json()) as { name: string }
      ).name;
      return edits(world);
    },
  });
  await clientNavigate(page, "/home");
  await expect(page.locator(".home-page")).toContainText("Key numbers", { timeout: 30_000 });
  return seen;
}
const home = (page: Page) => page.locator(".home-page");
const update = (kind: string, id: string, patch: unknown) => ({
  target: { kind, id },
  op: "update",
  patch,
});

test("home | an open Home shows an Output's new unit after an apply", async ({ page, request }) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  await openHomeWith(page, request, "home-output-update", (w) => [
    update("output", w.output2, {
      config: {
        fieldMapping: { value: "amount" },
        aggregation: { value: "amount", agg: "sum" },
        unit: "ZEDS",
      },
    }),
  ]);
  expect(await home(page).innerText()).not.toContain("ZEDS");
  await applyInLauncher(page);
  await expect(home(page)).toContainText("ZEDS", { timeout: 15_000 });
});

test("home | an open Home drops a key number whose Output an apply deleted", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  await openHomeWith(page, request, "home-output-delete", (w) => [
    { target: { kind: "output", id: w.output2 }, op: "delete" },
  ]);
  await applyInLauncher(page);
  await expect(home(page)).not.toContainText("Key numbers", { timeout: 15_000 });
});

test("home | an open Home drops a pipeline an apply deleted", async ({ page, request }) => {
  test.setTimeout(150_000);
  test.skip(!FULL, SKIP_REASON);
  const seen = await openHomeWith(page, request, "home-pipeline-delete", (w) => [
    { target: { kind: "pipeline", id: w.pipeline }, op: "delete" },
  ]);
  await expect(home(page)).toContainText(seen.pipelineName);
  await applyInLauncher(page);
  await expect(home(page)).not.toContainText(seen.pipelineName, { timeout: 15_000 });
});
