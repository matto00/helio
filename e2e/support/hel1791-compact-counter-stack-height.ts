import {
  expect,
  test,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
  type Locator,
  type Page,
} from "@playwright/test";

import { attachContextApiCounter, type ContextApiCounter } from "./apiRequestCounter";
import { currentUserId, registerUser } from "./auth";
import { LIVE_STACK_ITEMS } from "./panelGridReady";

export const CSRF = { "X-Helio-Requested-With": "1" };
const DEV_PORT = process.env.DEV_PORT ?? "5173";
const BASE_URL = `http://localhost:${DEV_PORT}`;
export const RUN = Date.now();
export const WIDTHS = [390, 768, 1100] as const;
export const THEMES = ["light", "dark"] as const;
const CAPTION = "Your net change this session";
export const COUNTER_TITLE = `HEL1791 counter ${RUN}`;

export interface Actor {
  context: BrowserContext;
  id: string;
  /** Every `/api` request this principal made, as the rate limiter charges them (HEL-1830). */
  counted: ContextApiCounter;
}

export async function newActor(browser: Browser, label: string): Promise<Actor> {
  const context = await browser.newContext({ baseURL: BASE_URL });
  // Attached before the first call on `context.request`, so the registration and every seeding call are counted.
  const counted = attachContextApiCounter(context);
  await registerUser(context.request, { prefix: "hel1791", label, displayName: "HEL1791" });
  return { context, id: await currentUserId(context.request), counted };
}

export async function postJson<T>(
  request: APIRequestContext,
  url: string,
  data: unknown,
): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

/** HEL-1830: the request-count log line (the AC's "each owner test's request count is logged") and its annotation.
 *  `max-60s` is the largest number of charged requests in any sliding 60 s span: an upper bound on any fixed-window
 *  count, to be read against the limiter's 120. Logged, never asserted: a geometry test must not fail on app polling. */
export async function logRequestCount(title: string, label: string, actor: Actor): Promise<void> {
  await actor.counted.settle();
  const line = `${title} principal=${label} ${actor.counted.line()}`;
  console.log(`REQUEST-COUNT ${line}`);
  test.info().annotations.push({ type: "request-count", description: line });
}

export interface Board {
  dashboardId: string;
  pipelineId: string;
  sourceIds: string[];
}

/** The seven-panel dashboard every geometry test opens, seeded as `api`'s principal, optionally shared as `editor`. */
export async function seedBoard(
  api: APIRequestContext,
  at: string,
  editors: Actor[],
): Promise<Board> {
  const counterSource = await postJson<{ id: string }>(api, "/api/data-sources", {
    name: `HEL1791 counts ${RUN}`,
    type: "static",
    columns: [
      { name: "occurred_at", type: "timestamp" },
      { name: "delta", type: "integer", required: true },
      { name: "value", type: "integer" },
    ],
    rows: [],
  });
  const noteSource = await postJson<{ id: string }>(api, "/api/data-sources", {
    name: `HEL1791 notes ${RUN}`,
    type: "static",
    columns: [
      { name: "note", type: "string", required: true },
      { name: "qty", type: "integer" },
    ],
    rows: [],
  });
  const chartSource = await postJson<{ id: string }>(api, "/api/data-sources", {
    name: `HEL1791 chart ${RUN}`,
    type: "static",
    columns: [
      { name: "region", type: "string", required: true },
      { name: "revenue", type: "integer", required: true },
    ],
    rows: [
      ["East", 100],
      ["West", 150],
    ],
  });
  const pipeline = await postJson<{ id: string }>(api, "/api/pipelines", {
    name: `HEL1791 pipeline ${RUN}`,
    roots: [{ sourceId: chartSource.id }],
  });
  const board: Board = {
    dashboardId: "",
    pipelineId: pipeline.id,
    sourceIds: [counterSource.id, noteSource.id, chartSource.id],
  };
  const output = await postJson<{ id: string }>(api, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: `HEL1791 output ${RUN}`,
    config: { chartType: "bar", fieldMapping: { xAxis: "region", yAxis: "revenue" } },
  });
  await postJson(api, `/api/pipelines/${pipeline.id}/run`, {});
  board.dashboardId = (
    await postJson<{ id: string }>(api, "/api/dashboards", { name: `HEL1791 ${RUN}` })
  ).id;
  const { dashboardId } = board;
  const panel = (title: string, type: string, config: unknown) =>
    postJson(api, "/api/panels", { dashboardId, title, type, config });
  await panel("Output panel", "output", { outputId: output.id });
  await panel("Text panel", "text", { content: "Ticker text" });
  await panel("Markdown panel", "markdown", { content: "# Heading\nBody text body text" });
  await panel("Image panel", "image", { imageUrl: "/favicon.svg", imageFit: "cover" });
  await panel("Divider panel", "divider", { orientation: "horizontal" });
  await panel("Multi-field form", "form", {
    dataSourceId: noteSource.id,
    fields: [
      { sourceField: "note", control: "text", label: "Note" },
      { sourceField: "qty", control: "number", label: "Quantity" },
    ],
    submit: { writeMode: "append" },
  });
  await panel(COUNTER_TITLE, "form", {
    dataSourceId: counterSource.id,
    fields: [{ sourceField: "delta", control: "counter", label: "Widgets", step: 5 }],
    submit: { writeMode: "append", resetOnSuccess: false },
  });
  for (const editor of editors)
    await postJson(api, `/api/dashboards/${dashboardId}/permissions`, {
      granteeId: editor.id,
      role: "editor",
    });
  // HEL-1830: the page must open the board in the state a settled one is in, so the pipeline's run is finished first
  // (its polls are charged to the principal and counted, never a fixed sleep).
  await expect
    .poll(
      async () => {
        const res = await api.get(`/api/pipelines/${pipeline.id}`);
        return ((await res.json()) as { lastRunStatus: string | null }).lastRunStatus;
      },
      { message: `${at}: seeded run finished`, intervals: [500, 500, 1000], timeout: 15_000 },
    )
    .toMatch(/^(succeeded|failed)$/);
  return board;
}

/** Deletes what `seedBoard` created, dashboard first, then the pipeline (and its Output), then the sources. */
export async function deleteBoard(api: APIRequestContext, board: Board): Promise<void> {
  const urls = [
    `/api/dashboards/${board.dashboardId}`,
    `/api/pipelines/${board.pipelineId}`,
    ...board.sourceIds.map((id) => `/api/data-sources/${id}`),
  ];
  for (const url of urls) {
    const res = await api.delete(url, { headers: CSRF });
    if (res.status() >= 300)
      console.warn(`HEL-1830 cleanup: DELETE ${url} answered ${res.status()}`);
  }
}
export async function openStack(
  page: Page,
  width: number,
  theme: string,
  target: { id: string; items: number },
): Promise<void> {
  await page.setViewportSize({ width, height: 900 });
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(`/dashboards/${target.id}`);
  await expect(page.locator(LIVE_STACK_ITEMS)).toHaveCount(target.items, { timeout: 20_000 });
  await expect(page.getByLabel("Loading panels")).toHaveCount(0);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
}

async function expectInside(target: Locator, card: Locator, what: string): Promise<void> {
  await expect(target, `${what} visible`).toBeVisible();
  const [t, c] = await Promise.all([target.boundingBox(), card.boundingBox()]);
  expect(t, `${what} box`).not.toBeNull();
  expect(c, `card box`).not.toBeNull();
  expect(t!.height, `${what} has height`).toBeGreaterThan(0);
  expect(t!.y, `${what} top inside card`).toBeGreaterThanOrEqual(c!.y - 0.5);
  expect(t!.y + t!.height, `${what} bottom inside card`).toBeLessThanOrEqual(
    c!.y + c!.height + 0.5,
  );
}

/** One geometry check of the compact counter card: the stack opened at `width` in `theme`, as `role`. Assertions and
 *  messages are the HEL-1791 / HEL-1804 originals, untouched by HEL-1830. */
export async function checkCounterCard(
  page: Page,
  role: "owner" | "editor",
  theme: string,
  width: number,
  target: { id: string; items: number },
): Promise<void> {
  const at = `${role} ${theme} ${width}px`;
  await openStack(page, width, theme, target);
  const card = page
    .locator(".mobile-panel-stack__item--form")
    .filter({ has: page.getByRole("spinbutton", { name: "Widgets" }) });
  await expect(card, `${at}: counter card`).toBeVisible();
  await expectInside(page.getByRole("spinbutton", { name: "Widgets" }), card, `${at} value`);
  await expectInside(page.getByRole("button", { name: /increase widgets/i }), card, `${at} +`);
  await expectInside(page.getByRole("button", { name: /decrease widgets/i }), card, `${at} -`);
  const caption = card.getByText(CAPTION);
  if (role === "editor") await expectInside(caption, card, `${at} caption`);
  else await expect(caption, `${at}: owner has no caption`).toHaveCount(0);

  // HEL-1804: the empty alert/status regions must not claim a flex gap slot. The blank band between the last
  // visible content and the bottom of the compact layout's border box is at most its own padding-bottom.
  await expect(
    card.locator(".form-panel-view__alert"),
    `${at}: alert region mounted`,
  ).toHaveAttribute("role", "alert");
  await expect(
    card.locator(".form-panel-view__status"),
    `${at}: status region mounted`,
  ).toHaveAttribute("role", "status");
  const blank = await card.locator(".form-panel-view__compact-counter").evaluate((el) => {
    const box = el.getBoundingClientRect();
    const row =
      el.querySelector(".counter-control__caption") ?? el.querySelector(".counter-control");
    return {
      below: box.bottom - (row as HTMLElement).getBoundingClientRect().bottom,
      padding: parseFloat(getComputedStyle(el).paddingBottom),
    };
  });
  expect(
    blank.below,
    `${at}: blank space below the last content (${blank.below}px) is only the layout padding (${blank.padding}px)`,
  ).toBeLessThanOrEqual(blank.padding + 1);

  const scroll = await card.locator(".panel-content--form").evaluate((el) => ({
    scrollHeight: el.scrollHeight,
    clientHeight: el.clientHeight,
  }));
  expect(scroll.scrollHeight, `${at}: no inner scroll`).toBeLessThanOrEqual(
    scroll.clientHeight + 1,
  );
  // The whole card must be at least as tall as its own content, not a clipped sliver.
  const heights = await card.evaluate((el) => ({
    card: el.getBoundingClientRect().height,
    content: el.scrollHeight,
    client: el.clientHeight,
  }));
  expect(heights.content, `${at}: card content not clipped`).toBeLessThanOrEqual(
    heights.client + 1,
  );
}
