import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";

// HEL-1899 D5: the add-source REST form's paging reaches the REAL backend and is stored exactly as
// configured. The egress guard is NOT weakened: the Connector's host is unresolvable, so create's fetch
// is denied and answers `fetchError`, but `createRestWithConfig` inserts the row first, so the stored
// `data_sources.config` is still the ground truth. Only `POST /api/sources/infer` is fulfilled here (it
// is the one UI step that must succeed before create is reachable); `POST /api/sources` is never mocked.
const CSRF_HEADER = "X-Helio-Requested-With";
const AUTH = { prefix: "hel1899", displayName: "HEL-1899", waitForShell: true } as const;

async function createConnector(request: APIRequestContext, name: string): Promise<string> {
  const res = await request.post("/api/connectors", {
    data: {
      name,
      kind: "rest_api",
      baseUrl: "https://hel1899-guard.invalid",
      credential: "",
      config: { authType: "none" },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status(), await res.text()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

async function chooseStyle(page: Page, label: string) {
  await page.getByRole("combobox", { name: "Pagination style" }).click();
  await page.getByRole("option", { name: label, exact: true }).click();
}

/** Drives the real form, returns the infer and create request bodies and the created source id. */
async function addSource(
  page: Page,
  connectorName: string,
  sourceName: string,
  configure: (page: Page) => Promise<void>,
) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("combobox", { name: "Connector" }).click();
  await page.getByRole("option", { name: new RegExp(connectorName) }).click();
  await page.getByLabel("Source name").fill(sourceName);
  await page.getByLabel("Endpoint path").fill("/v1/items");
  await configure(page);

  let inferBody: Record<string, unknown> = {};
  await page.route("**/api/sources/infer", async (route) => {
    inferBody = route.request().postDataJSON() as Record<string, unknown>;
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        fields: [{ name: "id", displayName: "id", dataType: "integer", nullable: false }],
      }),
    });
  });
  await page.getByRole("button", { name: /preview schema/i }).click();
  const createButton = page.getByRole("button", { name: /create source/i });
  await expect(createButton).toBeVisible();

  const createRequest = page.waitForRequest(
    (r) => r.method() === "POST" && new URL(r.url()).pathname === "/api/sources",
  );
  const createResponse = page.waitForResponse(
    (r) => r.request().method() === "POST" && new URL(r.url()).pathname === "/api/sources",
  );
  await createButton.click();
  const createBody = (await createRequest).postDataJSON() as { config: Record<string, unknown> };
  const response = await createResponse;
  expect(response.status()).toBe(201);
  const id = ((await response.json()) as { source: { id: string } }).source.id;
  return { inferBody, createBody, id };
}

/** `userId` is the backend-registered user (`currentUserId`), the anchor db.cjs checks against the connected database. */
function storedConfig(id: string, userId: string): Record<string, unknown> {
  expect(id).toMatch(/^[0-9a-f-]{36}$/);
  const lines = psql(`SELECT config::text FROM data_sources WHERE id = '${id}'`, {
    label: "hel1899 stored row",
    anchorUserId: userId,
  });
  expect(lines).toHaveLength(1);
  return JSON.parse(lines[0]) as Record<string, unknown>;
}

test.describe("HEL-1899 REST form pagination, live", () => {
  test("a configured style reaches infer, create and the stored row exactly; no key when unset", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "paging" });
    const userId = await currentUserId(request);
    const connectorName = `hel1899-conn-${Date.now()}`;
    const connectorId = await createConnector(request, connectorName);
    const sourceIds: string[] = [];
    try {
      const paged = await addSource(page, connectorName, "hel1899 paged", async (p) => {
        await chooseStyle(p, "Cursor");
        await p.getByLabel("Cursor path").fill("meta.next");
        await p.getByLabel("Cursor parameter").fill(" after ");
      });
      sourceIds.push(paged.id);
      const expected = { style: "cursor", cursorPath: "meta.next", cursorParam: "after" };
      expect(paged.inferBody.pagination).toStrictEqual(expected);
      expect(paged.createBody.config.pagination).toStrictEqual(expected);
      expect(storedConfig(paged.id, userId).pagination).toStrictEqual(expected);

      const unpaged = await addSource(page, connectorName, "hel1899 unpaged", async (p) => {
        await chooseStyle(p, "Offset and limit");
        await p.getByLabel("Limit", { exact: true }).fill("50");
        await chooseStyle(p, "None");
      });
      sourceIds.push(unpaged.id);
      expect(unpaged.inferBody).not.toHaveProperty("pagination");
      expect(unpaged.createBody.config).not.toHaveProperty("pagination");
      expect(storedConfig(unpaged.id, userId)).not.toHaveProperty("pagination");
    } finally {
      for (const id of sourceIds) {
        await request.delete(`/api/data-sources/${id}`, { headers: { [CSRF_HEADER]: "1" } });
      }
      await request.delete(`/api/connectors/${connectorId}`, { headers: { [CSRF_HEADER]: "1" } });
    }
  });
});
