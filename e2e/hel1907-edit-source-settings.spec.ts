import { expect, test, type APIRequestContext } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";

// HEL-1907: the source detail panel's "Edit settings" reaches the REAL backend and changes exactly the touched keys of the stored
// config. The egress guard is NOT weakened: the connector's host is unresolvable, so every fetch is denied; create and a data-shaping
// edit answer `fetchError`, but the row (create) and the edit (PATCH) are saved first, so `data_sources.config` is the ground truth.
// Nothing is mocked.
const CSRF_HEADER = "X-Helio-Requested-With";
const AUTH = { prefix: "hel1907", displayName: "HEL-1907", waitForShell: true } as const;

async function createConnector(request: APIRequestContext, name: string): Promise<string> {
  const res = await request.post("/api/connectors", {
    data: {
      name,
      kind: "rest_api",
      baseUrl: "https://hel1907-guard.invalid",
      credential: "",
      config: { authType: "none" },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status(), await res.text()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

async function createSource(request: APIRequestContext, connectorId: string): Promise<string> {
  const res = await request.post("/api/sources", {
    data: {
      name: `hel1907-src-${Date.now()}`,
      type: "rest_api",
      config: {
        connectorId,
        endpoint: "/v1/items",
        headers: { "X-Team": "growth" },
        pagination: { style: "link" },
        rowCap: 2000,
        rateLimit: { maxRetries: 2 },
      },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status(), await res.text()).toBe(201);
  return ((await res.json()) as { source: { id: string } }).source.id;
}

/** `userId` is the backend-registered user (`currentUserId`), the anchor db.cjs checks against the connected database. */
function storedConfig(id: string, userId: string): Record<string, unknown> {
  expect(id).toMatch(/^[0-9a-f-]{36}$/);
  const lines = psql(`SELECT config::text FROM data_sources WHERE id = '${id}'`, {
    label: "hel1907 stored row",
    anchorUserId: userId,
  });
  expect(lines).toHaveLength(1);
  return JSON.parse(lines[0]) as Record<string, unknown>;
}

test.describe("HEL-1907 edit source settings, live", () => {
  test("a tuning edit sends only the touched key; an endpoint edit confirms first; untouched keys survive", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "edit" });
    const userId = await currentUserId(request);
    const connectorId = await createConnector(request, `hel1907-conn-${Date.now()}`);
    const sourceId = await createSource(request, connectorId);
    try {
      await page.goto(`/sources/${sourceId}`);
      await page.getByRole("button", { name: "Edit settings" }).click();
      await expect(page.getByRole("textbox", { name: "Row cap" })).toHaveValue("2000");

      // Untouched save: no request.
      let patches = 0;
      await page.route("**/api/data-sources/*", (route) => {
        if (route.request().method() === "PATCH") patches += 1;
        return route.continue();
      });
      await page.getByRole("button", { name: "Save settings" }).click();
      await expect(page.getByRole("region", { name: "Edit settings" })).toBeHidden();
      expect(patches).toBe(0);

      // Tuning-only edit: the PATCH body holds exactly the row cap, with no confirmation.
      await page.getByRole("button", { name: "Edit settings" }).click();
      await page.getByRole("textbox", { name: "Row cap" }).fill("3000");
      const tuning = page.waitForRequest(
        (r) => r.method() === "PATCH" && r.url().includes(`/api/data-sources/${sourceId}`),
      );
      await page.getByRole("button", { name: "Save settings" }).click();
      expect((await tuning).postDataJSON() as unknown).toStrictEqual({ config: { rowCap: 3000 } });
      await expect(page.getByRole("region", { name: "Edit settings" })).toBeHidden();
      expect(storedConfig(sourceId, userId)).toMatchObject({
        endpoint: "/v1/items",
        headers: { "X-Team": "growth" },
        pagination: { style: "link" },
        rateLimit: { maxRetries: 2 },
        rowCap: 3000,
      });

      // Data-shaping edit: confirm first, then only the endpoint is sent; the unreachable host is reported as fetchError.
      await page.getByRole("button", { name: "Edit settings" }).click();
      await page.getByRole("textbox", { name: "Endpoint path" }).fill("/v2/items");
      await page.getByRole("button", { name: "Save settings" }).click();
      await expect(page.getByText(/re-detects its column types/)).toBeVisible();
      const shaping = page.waitForRequest(
        (r) => r.method() === "PATCH" && r.url().includes(`/api/data-sources/${sourceId}`),
      );
      await page.getByRole("button", { name: "Save and re-read" }).click();
      expect((await shaping).postDataJSON() as unknown).toStrictEqual({
        config: { endpoint: "/v2/items" },
      });
      await expect(page.getByText(/Saved, but the source could not be read/)).toBeVisible();
      expect(storedConfig(sourceId, userId)).toMatchObject({
        endpoint: "/v2/items",
        headers: { "X-Team": "growth" },
        pagination: { style: "link" },
        rowCap: 3000,
      });

      // A cleared optional control is sent as null and removes the stored key.
      await page.getByRole("button", { name: "Close" }).click();
      await page.getByRole("button", { name: "Edit settings" }).click();
      await page.getByRole("textbox", { name: "Row cap" }).fill("");
      await page.getByRole("button", { name: "Save settings" }).click();
      await expect(page.getByRole("region", { name: "Edit settings" })).toBeHidden();
      expect(storedConfig(sourceId, userId)).not.toHaveProperty("rowCap");
    } finally {
      await request.delete(`/api/data-sources/${sourceId}`, { headers: { [CSRF_HEADER]: "1" } });
      await request.delete(`/api/connectors/${connectorId}`, { headers: { [CSRF_HEADER]: "1" } });
    }
  });
});
