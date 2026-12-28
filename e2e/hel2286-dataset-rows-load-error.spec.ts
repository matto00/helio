// HEL-2286: a failed rows request is shown as an error with Retry, never as an empty dataset. Real backend; only the
// rows GET is made to fail, by `page.route`.
import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

const CSRF_HEADER = "X-Helio-Requested-With";
const ROWS_FAILED = "Failed to load this dataset's rows.";
const EMPTY_TEXT = "This dataset has no rows yet.";

async function createDataset(request: APIRequestContext, count: number): Promise<string> {
  const res = await request.post("/api/data-sources", {
    data: {
      name: "HEL-2286 e2e rows",
      type: "static",
      columns: [{ name: "label", type: "string" }],
      rows: Array.from({ length: count }, (_, i) => [`row-${i}`]),
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

/** Fails this source's rows GET while `failing.now` is true. */
async function breakRows(page: Page, id: string): Promise<{ now: boolean }> {
  const failing = { now: true };
  await page.route(
    (url) => url.pathname === `/api/data-sources/${id}/rows`,
    async (route) => {
      if (failing.now && route.request().method() === "GET") {
        await route.fulfill({ status: 500, json: { message: "Internal server error" } });
      } else {
        await route.continue();
      }
    },
  );
  return failing;
}

test.describe("HEL-2286 dataset rows that can't be loaded", () => {
  test.setTimeout(90_000);

  test("first load: an error with Retry, never the empty message, in both themes at 1280 and 390 px", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, {
      prefix: "hel2286",
      label: "first",
      displayName: "HEL-2286",
    });
    const id = await createDataset(request, 2);
    try {
      const failing = await breakRows(page, id);
      const rows = page.getByRole("region", { name: "Rows" });
      const banner = rows.getByRole("alert");

      await page.goto(`/sources/${id}`);
      for (const theme of ["light", "dark"]) {
        for (const width of [1280, 390]) {
          await page.setViewportSize({ width, height: 900 });
          await page.evaluate((value) => localStorage.setItem("helio-theme", value), theme);
          await page.reload();
          await expect(page.locator("html")).toHaveAttribute("data-theme", theme);

          await expect(banner).toContainText(ROWS_FAILED);
          await expect(rows.getByText(EMPTY_TEXT)).toHaveCount(0);
          await expect(rows.getByRole("button", { name: "Add row" })).toHaveAttribute(
            "aria-disabled",
            "true",
          );
          await banner.scrollIntoViewIfNeeded();
          await expect(banner).toBeInViewport({ ratio: 1 });
          await expect(banner.getByRole("button", { name: "Retry" })).toBeInViewport({ ratio: 1 });
          await page.screenshot({ path: evidencePath("HEL-2286", `first-${theme}-${width}.png`) });
        }
      }

      // A Retry that fails again leaves the focus on Retry.
      const retry = banner.getByRole("button", { name: "Retry" });
      const failedAgain = page.waitForResponse((r) => r.url().includes(`/${id}/rows`));
      await retry.click();
      await failedAgain;
      await expect(retry).toBeFocused();

      failing.now = false;
      await retry.click();
      await expect(rows.getByRole("gridcell", { name: "row-1" })).toBeVisible();
      await expect(banner).toHaveCount(0);
      await expect(rows.getByRole("gridcell", { name: "row-0" })).toBeFocused();
    } finally {
      await request.delete(`/api/data-sources/${id}`, { headers: { [CSRF_HEADER]: "1" } });
    }
  });

  test("a further page fails: the rows and page number stay, and Retry loads that page", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, {
      prefix: "hel2286",
      label: "page",
      displayName: "HEL-2286",
      isolate: true,
    });
    const id = await createDataset(request, 101);
    try {
      await page.goto(`/sources/${id}`);
      const rows = page.getByRole("region", { name: "Rows" });
      await expect(rows.getByRole("gridcell", { name: "row-0", exact: true })).toBeVisible();

      const failing = await breakRows(page, id);
      await rows.getByRole("button", { name: "Next" }).click();

      const banner = rows.getByRole("alert");
      await expect(banner).toContainText("Failed to load the next page.");
      await expect(rows.getByRole("gridcell", { name: "row-0", exact: true })).toBeVisible();
      await expect(rows.getByText("Page 1")).toBeVisible();
      for (const theme of ["light", "dark"]) {
        for (const width of [1280, 390]) {
          await page.setViewportSize({ width, height: 900 });
          await page.evaluate((value) => {
            document.documentElement.dataset.theme = value;
          }, theme);
          await banner.scrollIntoViewIfNeeded();
          await expect(banner).toBeInViewport({ ratio: 1 });
          await page.screenshot({ path: evidencePath("HEL-2286", `next-${theme}-${width}.png`) });
        }
      }

      failing.now = false;
      await banner.getByRole("button", { name: "Retry" }).click();
      await expect(rows.getByRole("gridcell", { name: "row-100", exact: true })).toBeVisible();
      await expect(rows.getByText("Page 2")).toBeVisible();
      await expect(banner).toHaveCount(0);
    } finally {
      await request.delete(`/api/data-sources/${id}`, { headers: { [CSRF_HEADER]: "1" } });
    }
  });
});
