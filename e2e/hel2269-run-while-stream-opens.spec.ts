import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
} from "./support/apiRequestCounter";
import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { resetRateWindow } from "./support/rateWindowReset";
import { clearRunRateWindow, writeSourceRow } from "./support/runRecords";

// HEL-2269 / HEL-2276 -- run events are not replayed. These tests HOLD the page's run stream (`POST /api/run-events`) until
// a run has ended, so the run can only be found in the record the stream starts with. jsdom cannot show this: it needs the
// real stream, record and rows.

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

/** `fn` over `items`, `size` at a time; the results are in the items' order. */
async function inGroups<T, R>(items: T[], size: number, fn: (item: T) => Promise<R>): Promise<R[]> {
  const results: R[] = [];
  // sweep: request batching, not viewport sizes
  for (let from = 0; from < items.length; from += size) {
    results.push(...(await Promise.all(items.slice(from, from + size).map(fn))));
  }
  return results;
}

/** Holds every run stream asked for from now on until `release()` is called. */
async function holdRunEvents(page: Page) {
  let release: () => void = () => undefined;
  let seen: () => void = () => undefined;
  const released = new Promise<void>((resolve) => (release = resolve));
  const requested = new Promise<void>((resolve) => (seen = resolve));
  await page.route("**/api/run-events", async (route) => {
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
  await held.requested;

  await runWithNewRow(request, seeded);
  await expect(cell(page, "North")).toHaveCount(0);
  held.release();

  await expect(cell(page, "North")).toBeVisible({ timeout: 15_000 });
});

// Over HTTP/1.1 (this dev server) a browser holds about six connections per host. With one stream per pipeline, seven or
// more left none for the cards; the page now holds one stream for all of them and reads after runs in joint requests.
test(
  "twenty pipelines on one dashboard: a run still reaches its card",
  { tag: "@browser" },
  async ({ page, request }) => {
    const count = 20;
    await page.setViewportSize({ width: 1440, height: 1600 });
    await registerAndLogin(page, request, {
      prefix: "hel2269",
      label: "twenty",
      displayName: "HEL-2269",
      isolate: true,
    });
    const source = await post<{ id: string }>(page.request, "/api/data-sources", {
      name: "HEL-2269 shared source",
      type: "static",
      columns: [{ name: "region", type: "string", required: true }],
      rows: [["East"]],
    });
    const seeded = await inGroups(
      Array.from({ length: count }, (_, i) => i),
      4,
      async (i) => {
        const pipeline = await post<{ id: string }>(page.request, "/api/pipelines", {
          name: `HEL-2269 pipeline ${i}`,
          roots: [{ sourceId: source.id }],
        });
        const output = await post<{ id: string }>(
          page.request,
          `/api/pipelines/${pipeline.id}/outputs`,
          { kind: "table", name: `HEL-2269 table ${i}`, config: {} },
        );
        return {
          pipelineId: pipeline.id,
          panel: { title: `HEL-2269 card ${i}`, type: "output", outputId: output.id },
        };
      },
    );
    const pipelines = seeded.map((s) => s.pipelineId);
    const panels = seeded.map((s) => s.panel);
    const { dashboard: dash } = await post<{ dashboard: { id: string } }>(
      page.request,
      "/api/dashboards/apply-proposal",
      { dashboardName: "HEL-2269 twenty", panels },
    );
    // One user may start 10 runs a minute and have 3 under way: the run window is emptied before each ten, and the
    // runs go out three at a time, each group ending before the next.
    const runAll = async () => {
      for (let from = 0; from < pipelines.length; from += 10) {
        await clearRunRateWindow(page.request);
        await inGroups(pipelines.slice(from, from + 10), 3, (id) =>
          post(page.request, `/api/pipelines/${id}/run`, {}),
        );
      }
    };
    await runAll();
    // Seeding, the page and the runs share one user's window of 120 requests a minute: each starts in an empty one.
    await resetRateWindow(page);

    let watched = 0;
    page.on("response", (r) => {
      if (r.url().endsWith("/api/run-events"))
        watched = (r.request().postDataJSON() as { pipelineIds: string[] }).pipelineIds.length;
    });
    await page.goto(`/dashboards/${dash.id}`);
    const cards = Array.from({ length: count }, (_, i) =>
      page.locator(".panel-grid-card", {
        has: page.getByRole("heading", { name: `HEL-2269 card ${i}`, exact: true }),
      }),
    );
    for (const card of cards) {
      await expect(card.getByRole("cell", { name: "East", exact: true })).toBeVisible({
        timeout: 15_000,
      });
    }
    // One stream for all twenty, asked for once their cards are there.
    await expect.poll(() => watched, { timeout: 15_000 }).toBe(count);

    await resetRateWindow(page);
    const counter = attachApiRequestCounter(page);
    await writeSourceRow(page.request, source.id, "North");
    await runAll();

    for (const card of cards) {
      await expect(card.getByRole("cell", { name: "North", exact: true })).toBeVisible();
    }
    await counter.settle();
    console.log(`[HEL-2269 api] ${counter.describe()}`);
    expect(counter.report().count429).toBe(0);
    expect(counter.report().maxWindow, counter.describe()).toBeLessThanOrEqual(MAX_WINDOW_TARGET);
    expect(counter.report().maxWindowWithBackground).toBeLessThanOrEqual(
      MAX_WINDOW_WITH_BACKGROUND,
    );
  },
);

test("return: a run that ends before the stream reopens reaches the dashboard", async ({
  page,
  request,
}) => {
  const seeded = await seed(page, request, "return");
  const opened = page.waitForResponse((r) => r.url().endsWith("/run-events"));
  await page.goto(`/dashboards/${seeded.dashboardId}`);
  await expect(cell(page, "East")).toBeVisible();
  await opened;
  // The stream outlives a leave shorter than its settle time, so wait for it to be closed before going back.
  const closed = page.waitForEvent("requestfailed", (r) => r.url().endsWith("/api/run-events"));
  await spaNavigate(page, "/sources");
  await expect(cell(page, "East")).toHaveCount(0);
  await closed;

  const held = await holdRunEvents(page);
  await spaNavigate(page, `/dashboards/${seeded.dashboardId}`);
  await expect(cell(page, "East")).toBeVisible();
  await held.requested;

  await runWithNewRow(request, seeded);
  await expect(cell(page, "North")).toHaveCount(0);
  held.release();

  await expect(cell(page, "North")).toBeVisible({ timeout: 15_000 });
});
