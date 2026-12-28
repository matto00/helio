import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setTheme, THEMES } from "./support/hel2034-spacing";
import {
  VIEWPORTS,
  createSheetsConnector,
  fillSheetsForm,
  openSheetsForm,
  registerSheetsOwner,
  stubGoogle,
} from "./support/hel514Sheets";

// HEL-2225: the Add source forms for REST, Google Sheets and BigQuery show a create answer's `rowCapNotice` as a warning that
// stays until dismissed. LIMIT: CI cannot reach Google, and the backend's egress guard refuses a local REST fixture, so no real
// over-cap read is possible here. Each test answers the create with a `rowCapNotice` and shows that the running app renders what
// it receives. That the backend sends the field is covered by CreateSourceEnvelopeSpec and the response schema.
//
// The server never sends `fetchError` and `rowCapNotice` together (CreateSourceEnvelope.scala), so a faked answer carries no
// `fetchError`; with one, the Sheets form would take its "created, not yet read" branch instead.
const AUTH = { prefix: "hel2225", displayName: "HEL-2225", domain: "example.test" } as const;
const CSRF = { [CSRF_HEADER]: "1" };
const NOTICE =
  "This source holds 2,500 rows, but a run reads at most 1,000. The rows past the limit are not read.";

const isCreate = (r: { method(): string; url(): string }) =>
  r.method() === "POST" && new URL(r.url()).pathname === "/api/sources";

/** The real backend creates the row; the answer the page sees drops `fetchError` and carries the notice. Returns the created id. */
async function answerWithNotice(page: Page): Promise<{ id: () => string | null }> {
  let createdId: string | null = null;
  await page.route("**/api/sources", async (route) => {
    if (!isCreate(route.request())) return route.fallback();
    const real = await route.fetch();
    const body = (await real.json()) as { source: { id: string }; fetchError?: unknown };
    createdId = body.source.id;
    delete body.fetchError;
    await route.fulfill({ status: real.status(), json: { ...body, rowCapNotice: NOTICE } });
  });
  return { id: () => createdId };
}

async function expectNotice(page: Page): Promise<void> {
  const toasts = page.getByLabel("Notifications");
  await expect(toasts.getByText(NOTICE, { exact: true })).toBeVisible();
  await expect(toasts.getByText(/created\./)).toBeVisible();
}

/** Fakes infer and the whole create answer (no real row), then drives the BigQuery form to Create. Opens /sources itself. */
async function createFakedBigQuery(page: Page): Promise<void> {
  await page.route("**/api/sources/infer", (route) =>
    route.fulfill({ json: { fields: [{ name: "id", dataType: "integer", nullable: false }] } }),
  );
  await page.route("**/api/sources", async (route) => {
    if (!isCreate(route.request())) return route.fallback();
    await route.fulfill({
      status: 201,
      json: {
        source: {
          id: "00000000-0000-4000-8000-000000002225",
          name: "hel2225 bigquery",
          type: "bigquery",
          createdAt: "2026-01-01T00:00:00Z",
          updatedAt: "2026-01-01T00:00:00Z",
          inferredSchema: [],
          // The page selects the new source and its detail reads the config, so the fake carries the stored shape.
          config: { projectId: "my-project", dataset: "d", table: "t" },
        },
        rowCapNotice: NOTICE,
      },
    });
  });
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  await page.getByRole("radio", { name: "Google BigQuery" }).click();
  await page.getByLabel("Source name").fill("hel2225 bigquery");
  await page.getByLabel("Project ID").fill("my-project");
  await page
    .getByLabel("Service account key (JSON)")
    .fill('{"type":"service_account","client_email":"x@p.iam.gserviceaccount.com"}');
  await page.getByLabel("Dataset").fill("d");
  await page.getByLabel("Table").fill("t");
  await page.getByRole("button", { name: "Infer schema" }).click();
  await page.getByRole("button", { name: "Create source" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
}

async function deleteById(request: APIRequestContext, id: string | null): Promise<void> {
  if (id) await request.delete(`/api/data-sources/${id}`, { headers: CSRF });
}

test.describe("HEL-2225 Add source forms show the row cap notice", () => {
  test("REST: the notice is shown after the modal closes", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "rest", waitForShell: true });
    const connectorName = `hel2225-conn-${Date.now()}`;
    const made = await request.post("/api/connectors", {
      headers: CSRF,
      data: {
        name: connectorName,
        kind: "rest_api",
        baseUrl: "https://hel2225-guard.invalid",
        credential: "",
        config: { authType: "none" },
      },
    });
    expect(made.status()).toBe(201);
    const connectorId = ((await made.json()) as { id: string }).id;
    const created = await answerWithNotice(page);
    try {
      await page.route("**/api/sources/infer", (route) =>
        route.fulfill({
          json: {
            fields: [{ name: "id", displayName: "id", dataType: "integer", nullable: false }],
          },
        }),
      );
      await page.goto("/sources");
      await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
      await page.getByRole("combobox", { name: "Connector" }).click();
      await page.getByRole("option", { name: new RegExp(connectorName) }).click();
      await page.getByLabel("Source name").fill("hel2225 rest");
      await page.getByLabel("Endpoint path").fill("/v1/items");
      await page.getByRole("button", { name: /preview schema/i }).click();
      await page.getByRole("button", { name: /create source/i }).click();
      await expect(page.getByRole("dialog")).toHaveCount(0);
      await expectNotice(page);
    } finally {
      await deleteById(request, created.id());
      await request.delete(`/api/connectors/${connectorId}`, { headers: CSRF });
    }
  });

  test("Google Sheets: the notice is shown after the modal closes", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "sheets", isolate: true });
    const connectorId = await createSheetsConnector(request);
    await stubGoogle(page, { on: true });
    const created = await answerWithNotice(page);
    try {
      await openSheetsForm(page, "light");
      await expect(page.getByText("Google Sheets is connected.")).toBeVisible();
      await fillSheetsForm(page, "hel2225 sheets");
      await page.getByRole("button", { name: "Create source" }).click();
      await expect(page.getByRole("dialog")).toHaveCount(0);
      await expectNotice(page);
    } finally {
      await deleteById(request, created.id());
      await request.delete(`/api/connectors/${connectorId}`, { headers: CSRF });
    }
  });

  // BigQuery cannot be created without reaching Google, so the whole create answer is faked: no real row exists to delete.
  test("BigQuery: the notice is shown after the modal closes", async ({ page, request }) => {
    test.setTimeout(120_000);
    // HEL-2252 set-up: the BigQuery tile is on for the owner tier only on the e2e backend (as the Sheets one, so the same helper).
    await registerSheetsOwner(page, request, { ...AUTH, label: "bigquery", isolate: true });
    await createFakedBigQuery(page);
    await expectNotice(page);
  });

  // The warning toast in both themes at desktop and phone width: it fits, and the phone toast clears the bottom nav.
  // HEL2225_SHOT=1 also saves a screenshot per state under the gitignored e2e-evidence/HEL-2225.
  for (const vp of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`the notice toast fits and clears the nav: ${vp.name}, ${theme}`, async ({
        page,
        request,
      }) => {
        test.setTimeout(120_000);
        await registerSheetsOwner(page, request, {
          ...AUTH,
          label: `layout-${vp.name}-${theme}`,
          isolate: true,
        });
        await page.setViewportSize(vp.size);
        await page.goto("/sources");
        await setTheme(page, theme);
        await createFakedBigQuery(page);
        await expectNotice(page);
        const toast = page.getByLabel("Notifications").getByText(NOTICE, { exact: true });
        const box = await toast.boundingBox();
        expect(box, "the notice has a box").not.toBeNull();
        expect(box!.x).toBeGreaterThanOrEqual(0);
        expect(box!.x + box!.width).toBeLessThanOrEqual(vp.size.width);
        const nav = page.getByRole("navigation", { name: "Primary" });
        if (await nav.isVisible()) {
          const navBox = await nav.boundingBox();
          expect(box!.y + box!.height, "the toast ends above the bottom nav").toBeLessThanOrEqual(
            navBox!.y,
          );
        }
        if (process.env.HEL2225_SHOT) {
          await page.screenshot({ path: evidencePath("HEL-2225", `${vp.name}-${theme}.png`) });
        }
      });
    }
  }
});
