import { expect, test } from "@playwright/test";

import { currentUserId } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { setTheme, THEMES } from "./support/hel2034-spacing";
import {
  AUTH as SHEETS_AUTH,
  CSRF,
  createSheetsConnector,
  registerSheetsOwner,
} from "./support/hel514Sheets";

// HEL-2227: editing a Google Sheets source's Range in the Edit settings form reaches the REAL backend, which rebuilds the stored request
// from the parameters. Nothing is mocked except what the hel514 specs stub (no Google grant exists, so the re-read reports a fetchError
// after the edit is saved); `data_sources.config` is the ground truth. Needs the googleSheets flag on for the owner tier and the lane DB
// exported (DATABASE_URL), as hel2216-feature-flag-sheets-tile.spec.ts documents.
const AUTH = {
  ...SHEETS_AUTH,
  prefix: "hel2227",
  displayName: "HEL-2227",
  isolate: true,
} as const;

function storedEndpoint(id: string, userId: string): string {
  expect(id).toMatch(/^[0-9a-f-]{36}$/);
  const lines = psql(`SELECT config->>'endpoint' FROM data_sources WHERE id = '${id}'`, {
    label: "hel2227 stored endpoint",
    anchorUserId: userId,
  });
  expect(lines).toHaveLength(1);
  return lines[0];
}

test.describe("HEL-2227 Sheets source Edit settings, live", () => {
  test("editing the Range stores the endpoint derived for the new range", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "range" });
    const userId = await currentUserId(request);
    const connectorId = await createSheetsConnector(request);
    const created = await request.post("/api/sources", {
      headers: CSRF,
      data: {
        name: `hel2227-sheet-${Date.now()}`,
        type: "rest_api",
        config: {
          connectorId,
          parameters: { spreadsheetId: "1AbC_def-123", tab: "Sheet1", range: "A1:D10" },
        },
      },
    });
    expect(created.status(), await created.text()).toBe(201);
    const sourceId = ((await created.json()) as { source: { id: string } }).source.id;
    try {
      expect(storedEndpoint(sourceId, userId)).toBe(
        "/spreadsheets/1AbC_def-123/values/'Sheet1'!A1:D10",
      );
      await page.goto(`/sources/${sourceId}`);
      await page.getByRole("button", { name: "Edit settings" }).click();
      await expect(page.getByRole("textbox", { name: "Range" })).toHaveValue("A1:D10");
      await expect(page.getByRole("textbox", { name: "Endpoint path" })).toHaveCount(0);
      // HEL2227_SHOT=1: the form in both themes (gitignored e2e-evidence/HEL-2227).
      if (process.env.HEL2227_SHOT) {
        for (const theme of THEMES) {
          await setTheme(page, theme);
          await page.goto(`/sources/${sourceId}`);
          await page.getByRole("button", { name: "Edit settings" }).click();
          await expect(page.getByRole("textbox", { name: "Range" })).toBeVisible();
          await page.screenshot({ path: evidencePath("HEL-2227", `sheets-edit-${theme}.png`) });
        }
      }
      await page.getByRole("textbox", { name: "Range" }).fill("B2:E20");
      await page.getByRole("button", { name: "Save settings" }).click();
      await page.getByRole("button", { name: "Save and re-read" }).click();
      await expect
        .poll(() => storedEndpoint(sourceId, userId), { timeout: 15_000 })
        .toBe("/spreadsheets/1AbC_def-123/values/'Sheet1'!B2:E20");
    } finally {
      await request.delete(`/api/data-sources/${sourceId}`, { headers: CSRF });
      await request.delete(`/api/connectors/${connectorId}`, { headers: CSRF });
    }
  });
});
