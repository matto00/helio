import { expect, test, type APIRequestContext } from "@playwright/test";

import { CSRF_HEADER, registerAndLogin } from "./support/auth";

// HEL-2171: a staged title edit of a panel that is then deleted must not ride along in the next batch save. Before the fix the
// batch carried the dead id, the server answered 404 for the WHOLE batch, and the other panel's edit could never be saved.
// Real app, StrictMode on: rename A and B (staged, not yet saved), delete A through its own action, Save now. The batch must
// carry only B, answer 200, and B's new title must survive a reload. The page's panel-list reads send the pinned page limit.

test.setTimeout(120_000);

async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
  expect(res.status(), `${url}: ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

test("deleting an edited panel lets the other edited panel save", async ({ page, request }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await registerAndLogin(page, request, {
    prefix: "hel2171",
    displayName: "HEL-2171",
    isolate: true,
  });

  const dashboard = await post<{ id: string }>(page.request, "/api/dashboards", {
    name: "HEL-2171 board",
  });
  const panelIds: Record<string, string> = {};
  for (const title of ["Alpha", "Beta"]) {
    const panel = await post<{ id: string }>(page.request, "/api/panels", {
      dashboardId: dashboard.id,
      title,
      type: "markdown",
      config: { content: "note" },
    });
    panelIds[title] = panel.id;
  }

  const batches: { ids: string[]; status: number | null }[] = [];
  const listUrls: string[] = [];
  page.on("request", (r) => {
    if (r.method() === "GET" && /\/api\/dashboards\/[^/]+\/panels(\?|$)/.test(r.url())) {
      listUrls.push(r.url());
    }
  });
  page.on("response", async (res) => {
    if (res.url().endsWith("/api/panels/updateBatch")) {
      const body = res.request().postDataJSON() as { panels: { id: string }[] };
      batches.push({ ids: body.panels.map((p) => p.id), status: res.status() });
    }
  });

  await page.goto(`/dashboards/${dashboard.id}`);
  await expect(page.getByRole("button", { name: "Alpha panel actions" })).toBeVisible();

  const rename = async (from: string, to: string) => {
    await page.getByRole("button", { name: `${from} panel actions` }).click();
    await page.getByRole("menuitem", { name: "Rename" }).click();
    await page.getByLabel("Panel title").fill(to);
    await page.getByLabel("Panel title").press("Enter");
    await expect(page.getByRole("heading", { name: to }).first()).toBeVisible();
  };
  await rename("Alpha", "Alpha renamed");
  await rename("Beta", "Beta renamed");

  await page.getByRole("button", { name: "Alpha renamed panel actions" }).click();
  await page.getByRole("menuitem", { name: "Delete" }).click();
  await page.getByRole("button", { name: "Confirm" }).click();
  await expect(page.getByRole("heading", { name: "Alpha renamed" })).toHaveCount(0);

  await page.getByRole("button", { name: "Save now" }).click();
  await expect.poll(() => batches.length, { timeout: 15_000 }).toBeGreaterThan(0);

  expect(batches).toEqual([{ ids: [panelIds.Beta], status: 200 }]);
  expect(listUrls.length).toBeGreaterThan(0);
  for (const url of listUrls) expect(new URL(url).searchParams.get("limit")).toBe("200");

  await page.goto(`/dashboards/${dashboard.id}`);
  await expect(page.getByRole("heading", { name: "Beta renamed" }).first()).toBeVisible();
});

// Another client deletes the panel: the page does not know. The first save answers 404 (the toast still shows once, by design),
// the page reads the dashboard's panel list ONCE (StrictMode is on), drops the dead id, and the next save carries only B.
test("a panel deleted elsewhere: one recovery read, then the next save succeeds", async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await registerAndLogin(page, request, {
    prefix: "hel2171",
    displayName: "HEL-2171",
    isolate: true,
  });
  const dashboard = await post<{ id: string }>(page.request, "/api/dashboards", {
    name: "HEL-2171 other client",
  });
  const ids: Record<string, string> = {};
  for (const title of ["Alpha", "Beta"]) {
    const panel = await post<{ id: string }>(page.request, "/api/panels", {
      dashboardId: dashboard.id,
      title,
      type: "markdown",
      config: { content: "note" },
    });
    ids[title] = panel.id;
  }

  const events: string[] = [];
  const batches: { ids: string[]; status: number }[] = [];
  page.on("request", (r) => {
    if (r.method() === "GET" && /\/api\/dashboards\/[^/]+\/panels(\?|$)/.test(r.url())) {
      events.push("list");
    }
  });
  page.on("response", (res) => {
    if (res.url().endsWith("/api/panels/updateBatch")) {
      const body = res.request().postDataJSON() as { panels: { id: string }[] };
      batches.push({ ids: body.panels.map((p) => p.id), status: res.status() });
      events.push(`batch:${res.status()}`);
    }
  });

  await page.goto(`/dashboards/${dashboard.id}`);
  await expect(page.getByRole("button", { name: "Alpha panel actions" })).toBeVisible();
  for (const [from, to] of [
    ["Alpha", "Alpha renamed"],
    ["Beta", "Beta renamed"],
  ]) {
    await page.getByRole("button", { name: `${from} panel actions` }).click();
    await page.getByRole("menuitem", { name: "Rename" }).click();
    await page.getByLabel("Panel title").fill(to);
    await page.getByLabel("Panel title").press("Enter");
    await expect(page.getByRole("heading", { name: to }).first()).toBeVisible();
  }

  const gone = await page.request.delete(`/api/panels/${ids.Alpha}`, {
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(gone.status()).toBeLessThan(300);
  events.length = 0;

  await page.getByRole("button", { name: "Save now" }).click();
  await expect.poll(() => batches.length, { timeout: 15_000 }).toBe(1);
  expect(batches[0].status).toBe(404);
  await expect.poll(() => events.filter((e) => e === "list").length).toBe(1);

  await page.getByRole("button", { name: "Save now" }).click();
  await expect.poll(() => batches.length, { timeout: 15_000 }).toBe(2);
  expect(batches[1]).toEqual({ ids: [ids.Beta], status: 200 });
  // Exactly one recovery read between the failed save and the next one, and none after it.
  expect(events).toEqual(["batch:404", "list", "batch:200"]);

  await page.goto(`/dashboards/${dashboard.id}`);
  await expect(page.getByRole("heading", { name: "Beta renamed" }).first()).toBeVisible();
});
