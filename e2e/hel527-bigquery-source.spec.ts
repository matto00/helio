import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";

// HEL-527: the BigQuery tile shows its form, and a malformed service-account key is refused by the real backend
// with a 400 that does not echo what was pasted. LIMIT (HEL-2200): CI cannot reach Google, so no real BigQuery read
// is exercised here; the read path is covered by the backend stub specs and a real-project run is tracked separately.
const AUTH = { prefix: "hel527", displayName: "HEL-527", domain: "example.test" } as const;
const BAD_KEY = '{"marker":"hel527-do-not-echo","type":"not_a_service_account"}';

async function openBigQuery(page: Page): Promise<void> {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  await page.getByRole("radio", { name: "Google BigQuery" }).click();
}

test.describe("HEL-527 BigQuery source form", () => {
  test("the BigQuery tile shows the BigQuery form with no Preview schema step", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "form" });
    await openBigQuery(page);
    await expect(page.getByLabel("Project ID")).toBeVisible();
    await expect(page.getByLabel("Service account key (JSON)")).toBeVisible();
    await expect(page.getByRole("button", { name: "Infer schema" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Preview schema" })).toHaveCount(0);
    await expect(page.getByRole("radio", { name: "A table" })).toBeChecked();
    await page.getByRole("radio", { name: "A query" }).click();
    await expect(page.getByRole("radio", { name: "A query" })).toBeChecked();
    await expect(page.getByRole("radio", { name: "A table" })).not.toBeChecked();
    await expect(page.getByLabel("Query", { exact: true })).toBeVisible();
  });

  test("a malformed key gets a 400 that does not echo it", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "badkey" });
    await openBigQuery(page);
    await page.getByLabel("Project ID").fill("my-project");
    await page.getByLabel("Service account key (JSON)").fill(BAD_KEY);
    await page.getByLabel("Dataset").fill("d");
    await page.getByLabel("Table").fill("t");
    const [response] = await Promise.all([
      page.waitForResponse((r) => r.url().includes("/api/sources/infer")),
      page.getByRole("button", { name: "Infer schema" }).click(),
    ]);
    expect(response.status()).toBe(400);
    expect(await response.text()).not.toContain("hel527-do-not-echo");
    const alert = page.locator("p.add-source-modal__error");
    await expect(alert).toBeVisible();
    expect(await alert.innerText()).not.toContain("hel527-do-not-echo");
  });
});
