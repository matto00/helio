import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { attachApiRequestCounter, MAX_WINDOW_TARGET } from "./support/apiRequestCounter";
import { CSRF_HEADER, registerAndLogin } from "./support/auth";

// HEL-2269 -- run events are not replayed. These tests HOLD the `run-events` request until a run has ended, so the run can
// only be found in the run record. jsdom cannot show this: it needs the real stream, record and rows.

test.describe.configure({ mode: "parallel" });

async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

async function seed(page: Page, request: APIRequestContext, label: string) {
  await registerAndLogin(page, request, {
    prefix: "hel2269",
    label,
    displayName: "HEL-2269",
    isolate: true,
  });
  const dash = await post<{ id: string }>(request, "/api/dashboards", { name: "HEL-2269 board" });
  const source = await post<{ id: string }>(request, "/api/data-sources", {
    name: "HEL-2269 source",
    type: "static",
    columns: [{ name: "region", type: "string", required: true }],
    rows: [["East"]],
  });
  const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
    name: "HEL-2269 pipeline",
    roots: [{ sourceId: source.id }],
  });
  const output = await post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: "HEL-2269 table",
    config: {},
  });
  await post(request, `/api/pipelines/${pipeline.id}/run`, {});
  const panel = await post<{ id: string }>(request, "/api/panels", {
    dashboardId: dash.id,
    title: "HEL-2269 panel",
    type: "output",
    config: { outputId: output.id },
  });
  await post(request, `/api/dashboards/${dash.id}/auto-layout`, {
    items: [{ panelId: panel.id, w: 6, h: 5 }],
  });
  return { dashboardId: dash.id, sourceId: source.id, pipelineId: pipeline.id };
}

/** Holds every `run-events` request made from now on until `release()` is called. */
async function holdRunEvents(page: Page) {
  let release: () => void = () => undefined;
  let seen: () => void = () => undefined;
  const released = new Promise<void>((resolve) => (release = resolve));
  const requested = new Promise<void>((resolve) => (seen = resolve));
  await page.route("**/api/pipelines/*/run-events", async (route) => {
    seen();
    await released;
    // The page may already have aborted a held request.
    await route.continue().catch(() => undefined);
  });
  return { requested, release };
}

const cell = (page: Page, name: string) => page.getByRole("cell", { name, exact: true });

/** New source data, then a whole run: it has ended when this returns. */
async function runWithNewRow(
  request: APIRequestContext,
  seeded: { sourceId: string; pipelineId: string },
) {
  await post(request, `/api/data-sources/${seeded.sourceId}/rows`, { rows: [["North"]] });
  await post(request, `/api/pipelines/${seeded.pipelineId}/run`, {});
}

async function spaNavigate(page: Page, path: string) {
  // History navigation keeps the page's module state (the shared streams) alive, unlike `goto`.
  await page.evaluate((p) => {
    window.history.pushState({}, "", p);
    window.dispatchEvent(new PopStateEvent("popstate"));
  }, path);
}

test("first connect: a run that ends before the stream opens reaches the open dashboard", async ({
  page,
  request,
}) => {
  const seeded = await seed(page, request, "first");
  const held = await holdRunEvents(page);
  await page.goto(`/dashboards/${seeded.dashboardId}`);
  await expect(cell(page, "East")).toBeVisible();
  // A read of the run record made before the stream is requested has been answered by now.
  await held.requested;

  await runWithNewRow(request, seeded);
  await expect(cell(page, "North")).toHaveCount(0);
  held.release();

  await expect(cell(page, "North")).toBeVisible({ timeout: 15_000 });
});

// Over HTTP/1.1 (this dev server) a browser holds about six connections per host, so six open streams leave none for
// the comparison reads. The streams must be read all the same, or no run reaches the dashboard.
test("six pipelines on one dashboard: a run still reaches its card", async ({ page, request }) => {
  await page.setViewportSize({ width: 1440, height: 1600 });
  // Seeding and the page's own traffic share one user's rate window (120 a minute), so both are counted and the
  // seeding is kept small: one shared source, one dashboard call, and only the watched pipeline is run.
  const counter = attachApiRequestCounter(page);
  await registerAndLogin(page, request, {
    prefix: "hel2269",
    label: "six",
    displayName: "HEL-2269",
    isolate: true,
  });
  const source = await post<{ id: string }>(page.request, "/api/data-sources", {
    name: "HEL-2269 shared source",
    type: "static",
    columns: [{ name: "region", type: "string", required: true }],
    rows: [["East"]],
  });
  const pipelines: string[] = [];
  const panels: { title: string; type: "output"; outputId: string }[] = [];
  for (let i = 0; i < 6; i++) {
    const pipeline = await post<{ id: string }>(page.request, "/api/pipelines", {
      name: `HEL-2269 pipeline ${i}`,
      roots: [{ sourceId: source.id }],
    });
    const output = await post<{ id: string }>(
      page.request,
      `/api/pipelines/${pipeline.id}/outputs`,
      { kind: "table", name: `HEL-2269 table ${i}`, config: {} },
    );
    pipelines.push(pipeline.id);
    panels.push({ title: `HEL-2269 card ${i}`, type: "output", outputId: output.id });
  }
  await post(page.request, `/api/pipelines/${pipelines[0]}/run`, {});
  const { dashboard: dash } = await post<{ dashboard: { id: string } }>(
    page.request,
    "/api/dashboards/apply-proposal",
    { dashboardName: "HEL-2269 six", panels },
  );

  // Distinct pipelines, so a stream that reconnects is not counted twice.
  const streams = new Set<string>();
  page.on("response", (r) => {
    if (r.url().endsWith("/run-events")) streams.add(r.url());
  });
  await page.goto(`/dashboards/${dash.id}`);
  // The streams are asked for only once their cards are there, so wait for the cards first. Opening all six then took
  // 4.9 s after the cards at 6x CPU throttling and 7.9 s at 12x (HEL-2299), past the 5 s default.
  await expect(page.locator(".panel-grid-card")).toHaveCount(6);
  await expect.poll(() => streams.size, { timeout: 15_000 }).toBe(6);
  const card = page.locator(".panel-grid-card", { hasText: "HEL-2269 card 0" });
  await expect(card.getByRole("cell", { name: "East", exact: true })).toBeVisible();

  await runWithNewRow(page.request, { sourceId: source.id, pipelineId: pipelines[0] });

  await expect(card.getByRole("cell", { name: "North", exact: true })).toBeVisible();
  await counter.settle();
  console.log(`[HEL-2269 api] ${counter.describe()}`);
  expect(counter.report().count429).toBe(0);
  expect(counter.report().maxWindow, counter.describe()).toBeLessThanOrEqual(MAX_WINDOW_TARGET);
});

test("return: a run that ends before the stream reopens reaches the dashboard", async ({
  page,
  request,
}) => {
  const seeded = await seed(page, request, "return");
  const opened = page.waitForResponse((r) => r.url().endsWith("/run-events"));
  await page.goto(`/dashboards/${seeded.dashboardId}`);
  await expect(cell(page, "East")).toBeVisible();
  await opened;
  await spaNavigate(page, "/sources");
  await expect(cell(page, "East")).toHaveCount(0);

  const held = await holdRunEvents(page);
  await spaNavigate(page, `/dashboards/${seeded.dashboardId}`);
  await expect(cell(page, "East")).toBeVisible();
  await held.requested;

  await runWithNewRow(request, seeded);
  await expect(cell(page, "North")).toHaveCount(0);
  held.release();

  await expect(cell(page, "North")).toBeVisible({ timeout: 15_000 });
});
