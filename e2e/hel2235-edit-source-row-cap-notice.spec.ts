import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setTheme, THEMES } from "./support/hel2034-spacing";
import {
  CSRF,
  VIEWPORTS,
  createSheetsConnector,
  registerSheetsOwner,
} from "./support/hel514Sheets";

// HEL-2235: saving Edit settings on a REST or Google Sheets source shows the answer's `rowCapNotice` as a warning toast that stays
// until dismissed, although the form closes. LIMIT: CI cannot reach Google, and the backend's egress guard refuses a local REST
// fixture, so no real over-cap read is possible here. The PATCH goes to the REAL backend (the edit is saved); the answer the page sees
// drops `fetchError` and carries `rowCapNotice`. That the backend sends the field on an edit is covered by SourceConfigEditReinferSpec.
// Sheets needs the googleSheets flag on for the owner tier (scripts/e2e-backend.sh, as hel2216-feature-flag-sheets-tile documents).
const AUTH = { prefix: "hel2235", displayName: "HEL-2235", domain: "example.test" } as const;
const NOTICE =
  "This source held 2500 rows when its schema was inferred, more than the 1000-row run cap. " +
  "Pipeline runs over this source will be truncated to 1000 rows.";

async function createSource(
  request: APIRequestContext,
  config: Record<string, unknown>,
): Promise<string> {
  const res = await request.post("/api/sources", {
    headers: CSRF,
    data: { name: `hel2235-source-${Date.now()}`, type: "rest_api", config },
  });
  expect(res.status(), await res.text()).toBe(201);
  return ((await res.json()) as { source: { id: string } }).source.id;
}

async function createRestConnector(request: APIRequestContext): Promise<string> {
  const res = await request.post("/api/connectors", {
    headers: CSRF,
    data: {
      name: `hel2235-conn-${Date.now()}`,
      kind: "rest_api",
      baseUrl: "https://hel2235-guard.invalid",
      credential: "",
      config: { authType: "none" },
    },
  });
  expect(res.status()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

async function answerEditWithNotice(page: Page, sourceId: string): Promise<void> {
  await page.route(`**/api/data-sources/${sourceId}`, async (route) => {
    if (route.request().method() !== "PATCH") return route.fallback();
    const real = await route.fetch();
    expect(real.status()).toBe(200);
    const body = (await real.json()) as { fetchError?: unknown };
    delete body.fetchError;
    await route.fulfill({ status: real.status(), json: { ...body, rowCapNotice: NOTICE } });
  });
}

/** Changes one request control on the open source page, confirms the re-read, and waits for the form to close. */
async function saveEdit(page: Page, label: string, value: string): Promise<void> {
  await page.getByRole("button", { name: "Edit settings" }).click();
  await page.getByRole("textbox", { name: label }).fill(value);
  await page.getByRole("button", { name: "Save settings" }).click();
  await page.getByRole("button", { name: "Save and re-read" }).click();
  await expect(page.getByRole("button", { name: "Save settings" })).toHaveCount(0);
}

async function expectNotice(page: Page): Promise<void> {
  const toast = page.getByLabel("Notifications").getByText(NOTICE, { exact: true });
  await expect(toast).toBeVisible();
  // A warning is announced through the viewport's polite live region, as the Add source one is.
  await expect(
    page.locator('[role="status"][aria-live="polite"]').getByText(NOTICE, { exact: true }),
  ).toHaveCount(1);
}

async function editRestSource(
  page: Page,
  request: APIRequestContext,
  beforeSave: (sourceId: string) => Promise<void>,
): Promise<void> {
  const connectorId = await createRestConnector(request);
  let sourceId: string | null = null;
  try {
    sourceId = await createSource(request, { connectorId, endpoint: "/v1/items" });
    await answerEditWithNotice(page, sourceId);
    await beforeSave(sourceId);
    await saveEdit(page, "Endpoint path", "/v2/items");
    await expectNotice(page);
  } finally {
    if (sourceId) await request.delete(`/api/data-sources/${sourceId}`, { headers: CSRF });
    await request.delete(`/api/connectors/${connectorId}`, { headers: CSRF });
  }
}

test.describe("HEL-2235 Edit settings shows the row cap notice", () => {
  test("REST: the notice is shown after the form closes", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "rest", waitForShell: true });
    await editRestSource(page, request, async (sourceId) => {
      await page.goto(`/sources/${sourceId}`);
    });
  });

  test("Google Sheets: the notice is shown after the form closes", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "sheets", isolate: true });
    const connectorId = await createSheetsConnector(request);
    let sourceId: string | null = null;
    try {
      sourceId = await createSource(request, {
        connectorId,
        parameters: { spreadsheetId: "1AbC_def-123", tab: "Sheet1", range: "A1:D10" },
      });
      await answerEditWithNotice(page, sourceId);
      await page.goto(`/sources/${sourceId}`);
      await saveEdit(page, "Range", "B2:E20");
      await expectNotice(page);
    } finally {
      if (sourceId) await request.delete(`/api/data-sources/${sourceId}`, { headers: CSRF });
      await request.delete(`/api/connectors/${connectorId}`, { headers: CSRF });
    }
  });

  // Both themes at desktop and phone width: the toast fits, and the phone toast clears the bottom nav.
  // HEL2235_SHOT=1 also saves a screenshot per state under the gitignored e2e-evidence/HEL-2235.
  for (const vp of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`the notice toast fits and clears the nav: ${vp.name}, ${theme}`, async ({
        page,
        request,
      }) => {
        test.setTimeout(120_000);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `layout-${vp.name}-${theme}`,
          waitForShell: true,
        });
        await page.setViewportSize(vp.size);
        await editRestSource(page, request, async (sourceId) => {
          await page.goto(`/sources/${sourceId}`);
          await setTheme(page, theme);
          await page.goto(`/sources/${sourceId}`);
        });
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
        if (process.env.HEL2235_SHOT) {
          await page.screenshot({ path: evidencePath("HEL-2235", `${vp.name}-${theme}.png`) });
        }
      });
    }
  }
});
