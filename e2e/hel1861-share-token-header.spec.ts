import fs from "node:fs";
import path from "node:path";

import { expect, test, type APIRequestContext } from "@playwright/test";

import { registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-1861 -- the anonymous share viewer opened at `/dashboards/:id/panels?token=<value>` sends the share token in the
// `X-Share-Token` header (name read from the seam fixture the backend spec reads) on EVERY /api/ call and never as a
// `token=` query parameter, while the page URL keeps its `?token=` (the share-link format is unchanged).
// Throwaway users are recorded by registerUser and deleted by exact id in the run's global teardown.

const CSRF = { "X-Helio-Requested-With": "1" };

const HEADER_NAME: string = JSON.parse(
  fs.readFileSync(
    path.resolve(__dirname, "../shared-test-fixtures/share-token-header/header.json"),
    "utf8",
  ),
).headerName;

async function post<T>(
  request: APIRequestContext,
  url: string,
  data: unknown,
  status: number,
): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(status);
  return (await res.json()) as T;
}

test("share viewer sends the share token in a header on every /api/ call and never in a URL", async ({
  page,
}) => {
  test.setTimeout(180_000);
  await registerUser(page.request, {
    prefix: "hel1861",
    label: "viewer",
    displayName: "HEL-1861",
    logEmail: false,
  });
  const source = await post<{ id: string }>(
    page.request,
    "/api/data-sources",
    {
      name: "HEL-1861 orders",
      type: "static",
      columns: [
        { name: "region", type: "string" },
        { name: "amount", type: "integer" },
      ],
      rows: [
        ["east", 500],
        ["west", 575],
      ],
    },
    201,
  );
  const pipeline = await post<{ id: string }>(
    page.request,
    "/api/pipelines",
    { name: "HEL-1861 pipeline", roots: [{ sourceId: source.id }] },
    201,
  );
  const table = await post<{ id: string }>(
    page.request,
    `/api/pipelines/${pipeline.id}/outputs`,
    { kind: "table", name: "Orders table", config: {} },
    201,
  );
  await post(page.request, `/api/pipelines/${pipeline.id}/run`, {}, 200);
  const dash = await post<{ id: string }>(
    page.request,
    "/api/dashboards",
    { name: "HEL-1861 board" },
    201,
  );
  await post(
    page.request,
    "/api/panels",
    { dashboardId: dash.id, title: "Orders", type: "output", config: { outputId: table.id } },
    201,
  );
  const share = await post<{ token: string }>(
    page.request,
    `/api/dashboards/${dash.id}/share-tokens`,
    {},
    201,
  );

  // From here on the page is an anonymous viewer: only the share token authorizes it.
  await page.context().clearCookies();
  const calls: { url: string; header: string | undefined }[] = [];
  page.on("request", (r) => {
    const url = new URL(r.url());
    if (url.pathname.startsWith("/api/")) {
      calls.push({ url: r.url(), header: r.headers()[HEADER_NAME.toLowerCase()] });
    }
  });

  await page.goto(`/dashboards/${dash.id}/panels?token=${share.token}`);
  await expect(page.getByText("east")).toBeVisible({ timeout: 30_000 });
  // Give the secondary reads (output meta, filters, history, provenance) time to go out.
  await page.waitForLoadState("networkidle");

  const dashboardCalls = calls.filter((c) => c.url.includes(`/api/dashboards/${dash.id}/`));
  expect(dashboardCalls.length, JSON.stringify(calls.map((c) => c.url))).toBeGreaterThan(1);
  for (const c of calls) {
    expect(c.url, "an /api/ URL carries the token").not.toContain("token=");
  }
  for (const c of dashboardCalls) {
    expect(c.header, `no ${HEADER_NAME} on ${c.url}`).toBe(share.token);
  }
  expect(page.url()).toContain(`token=${share.token}`);
  await page.screenshot({ path: evidencePath("HEL-1861", "share-viewer-header.png") });
});
