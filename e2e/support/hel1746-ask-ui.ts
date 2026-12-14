import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";

import { type AskIds } from "./askFixtures";
import { currentUserId, registerUser } from "./auth";
import { setUserTierForTest } from "./historySeed";
import { loginThenIsolate } from "./isolateLivePage";

export const CSRF = { "X-Helio-Requested-With": "1" };
export const QUESTION = "How do revenue and cost compare?";
const DEV_PORT = process.env.DEV_PORT ?? "5173";

export const VIEWPORTS = [
  { name: "desktop", width: 1280, height: 800 },
  { name: "phone", width: 390, height: 844 },
] as const;
export type Viewport = (typeof VIEWPORTS)[number];

export async function api<T>(
  request: APIRequestContext,
  method: "post" | "get",
  url: string,
  data: unknown,
  status: number,
): Promise<T> {
  const res =
    method === "post"
      ? await request.post(url, { data, headers: CSRF })
      : await request.get(url, { headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(status);
  return (await res.json()) as T;
}

interface World extends AskIds {
  dashboardId: string;
  panelIds: string[];
  filterStepId: string;
}

/** A source, a pipeline with a filter step and two Outputs (a table and a metric), both placed on a new dashboard. */
export async function seedWorld(request: APIRequestContext, label: string): Promise<World> {
  const source = await api<{ id: string }>(
    request,
    "post",
    "/api/data-sources",
    {
      name: `HEL-1746 orders ${label}`,
      type: "static",
      columns: [
        { name: "region", type: "string" },
        { name: "amount", type: "integer" },
      ],
      rows: [
        ["east", 500],
        ["west", 575],
        ["north", 640],
      ],
    },
    201,
  );
  const pipeline = await api<{ id: string; roots: Array<{ id: string }> }>(
    request,
    "post",
    "/api/pipelines",
    { name: `HEL-1746 pipeline ${label}`, roots: [{ sourceId: source.id }] },
    201,
  );
  const filter = await api<{ id: string }>(
    request,
    "post",
    `/api/pipelines/${pipeline.id}/steps`,
    {
      type: "filter",
      config: { combinator: "and", conditions: [{ field: "amount", operator: ">=", value: "1" }] },
    },
    201,
  );
  const table = await api<{ id: string }>(
    request,
    "post",
    `/api/pipelines/${pipeline.id}/outputs`,
    { kind: "table", name: "Orders table", config: {} },
    201,
  );
  const metric = await api<{ id: string }>(
    request,
    "post",
    `/api/pipelines/${pipeline.id}/outputs`,
    {
      kind: "metric",
      name: "Total amount",
      config: { fieldMapping: { value: "amount" }, aggregation: { value: "amount", agg: "sum" } },
    },
    201,
  );
  await api(request, "post", `/api/pipelines/${pipeline.id}/run`, {}, 200);
  const dashboard = await api<{ id: string }>(
    request,
    "post",
    "/api/dashboards",
    { name: `HEL-1746 board ${label}` },
    201,
  );
  const panelIds: string[] = [];
  for (const [title, id] of [
    ["Orders", table.id],
    ["Total", metric.id],
  ] as const) {
    const created = await api<{ id: string }>(
      request,
      "post",
      "/api/panels",
      { dashboardId: dashboard.id, title, type: "output", config: { outputId: id } },
      201,
    );
    panelIds.push(created.id);
  }
  const detail = await api<{ roots: Array<{ id: string }> }>(
    request,
    "get",
    `/api/pipelines/${pipeline.id}`,
    undefined,
    200,
  );
  console.log(
    `[HEL-1746 e2e] created source ${source.id} pipeline ${pipeline.id} outputs ${table.id} ${metric.id} dashboard ${dashboard.id}`,
  );
  return {
    output1: table.id,
    output2: metric.id,
    pipeline: pipeline.id,
    root: detail.roots[0].id,
    dashboardId: dashboard.id,
    /** The dashboard's panel ids in creation order: the Orders table panel, then the Total metric panel. */
    panelIds,
    filterStepId: filter.id,
  };
}

/** A throwaway user (plain address), beta by exact id, logged in on `page` and left idle on about:blank. */
export async function newUser(
  page: Page,
  request: APIRequestContext,
  label: string,
  tier: "beta" | "free",
): Promise<{ id: string }> {
  const credentials = await registerUser(request, {
    prefix: "hel1746",
    label,
    displayName: "HEL-1746",
    logEmail: false,
  });
  const id = await currentUserId(request);
  if (tier === "beta")
    console.log(`[HEL-1746 e2e] user ${id}; tier set for ${setUserTierForTest(id, "beta")}`);
  else console.log(`[HEL-1746 e2e] user ${id} left on the free tier`);
  await loginThenIsolate(page, credentials);
  return { id };
}

export function assertLanePort(page: Page) {
  const origin = new URL(page.url()).origin;
  expect(origin, "the page must be on this lane's dev server").toBe(`http://localhost:${DEV_PORT}`);
}

/** The title of the panel the ask is opened from (the seeded table panel). */
export const ASK_PANEL_TITLE = "Orders";

/** HEL-2053: the drawer is titled `Ask about "<panel title>"`. */
export const drawer = (page: Page) =>
  page.getByRole("dialog", { name: `Ask about "${ASK_PANEL_TITLE}"` });
export const askField = (scope: Page | Locator) =>
  scope.getByRole("textbox", { name: "Your question" });

/**
 * HEL-2031 -- the ask opener: the panel's actions menu on desktop (keyboard only: Enter on the trigger, arrow to the
 * item), the detail-modal header button on a phone (tap the stack card, then the button). Returns the control focus must
 * return to when the ask closes: the panel's menu trigger on desktop, the modal's button on a phone.
 */
export async function openAskByKeyboard(page: Page, viewport: Viewport): Promise<Locator> {
  if (viewport.name === "desktop") {
    const trigger = page.getByRole("button", { name: `${ASK_PANEL_TITLE} panel actions` });
    await expect(trigger).toBeVisible({ timeout: 15_000 });
    await trigger.focus();
    await page.keyboard.press("Enter");
    const item = page.getByRole("menuitem", { name: "Ask about this panel" });
    await expect(item).toBeVisible();
    // The menu opens on its first item; arrow down to Ask, as a keyboard user does.
    for (
      let i = 0;
      i < 8 && !(await item.evaluate((el) => el === document.activeElement));
      i += 1
    ) {
      await page.keyboard.press("ArrowDown");
    }
    await expect(item).toBeFocused();
    await page.keyboard.press("Enter");
    return trigger;
  }
  await page.locator(".mobile-panel-stack__item", { hasText: ASK_PANEL_TITLE }).first().click();
  const button = page.getByRole("button", { name: "Ask about this panel" });
  await expect(button).toBeVisible({ timeout: 15_000 });
  await button.focus();
  await page.keyboard.press("Enter");
  return button;
}

export async function openDashboard(page: Page, dashboardId: string) {
  await page.goto(`/dashboards/${dashboardId}`);
  assertLanePort(page);
  await expect(page.locator("article.panel-grid-card").filter({ hasText: "Orders" })).toBeVisible({
    timeout: 30_000,
  });
}
