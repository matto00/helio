import { expect, test, type Page, type Request } from "@playwright/test";

import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { waitForSettingsAuditTable } from "./support/settingsReady";

// HEL-2047 — the Settings audit table sorts on the SERVER. A fresh user generates more than one page of audit events
// through real API actions (51 dashboard creates, plus the register and login events), then:
//  * the first load asks for `sort=createdAt&direction=desc`;
//  * a header click re-fetches page 1 with the new sort (`offset=0`), and the page shows events from ALL pages in that
//    order: sorting Action descending puts "Signed in" and "Registered account" (the user's oldest events, which a
//    page-local sort of the newest 50 could never show) first;
//  * Next keeps the sort; no "Sorted within this page" note appears.
// Light and dark at 1280 and 390 px; screenshots through support/evidencePath.ts. The throwaway user is deleted by the
// run's registry teardown (exact recorded id).

const SECTION_NAME = "Audit history";

function auditRequests(page: Page): Request[] {
  const seen: Request[] = [];
  page.on("request", (req) => {
    if (new URL(req.url()).pathname === "/api/audit-events") seen.push(req);
  });
  return seen;
}

function params(req: Request): URLSearchParams {
  return new URL(req.url()).searchParams;
}

for (const theme of ["light", "dark"] as const) {
  for (const viewport of [
    { name: "1280", width: 1280, height: 900 },
    { name: "390", width: 390, height: 844 },
  ]) {
    test(`audit history sorts on the server across pages (${theme}, ${viewport.name}px)`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await page.setViewportSize({ width: viewport.width, height: viewport.height });
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await registerAndLogin(page, request, {
        prefix: "hel2047",
        label: `${theme}-${viewport.name}`,
        displayName: "HEL-2047",
        isolate: true,
      });

      // 51 real audit events (`dashboard.create`) on top of register and login: two pages of 50.
      for (let i = 0; i < 51; i++) {
        const res = await request.post("/api/dashboards", {
          data: { name: `HEL-2047 ${i}` },
          headers: { [CSRF_HEADER]: "1" },
        });
        expect(res.status()).toBe(201);
      }

      const requests = auditRequests(page);
      await page.goto("/settings");
      await waitForSettingsAuditTable(page);
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);

      const section = page.locator("section").filter({
        has: page.getByRole("heading", { name: SECTION_NAME }),
      });
      const rows = section.locator("tbody tr");
      const actionHeader = section.getByRole("columnheader", { name: /Action/ });
      const nextButton = section.getByRole("button", { name: "Next" });

      // First load: newest first, requested explicitly.
      await expect(section.getByText("Page 1 of 2")).toBeVisible();
      expect(params(requests[0]).get("sort")).toBe("createdAt");
      expect(params(requests[0]).get("direction")).toBe("desc");
      await expect(rows.first()).toContainText("Created dashboard");
      await expect(section.getByText("Sorted within this page")).toHaveCount(0);

      // Action ascending, then descending: each click is a new server request for page 1.
      const asc = page.waitForRequest(
        (r) =>
          new URL(r.url()).pathname === "/api/audit-events" &&
          params(r).get("sort") === "action" &&
          params(r).get("direction") === "asc",
      );
      await actionHeader.locator("button").click();
      expect(params(await asc).get("offset")).toBe("0");
      await expect(actionHeader).toHaveAttribute("aria-sort", "ascending");

      const desc = page.waitForRequest(
        (r) =>
          new URL(r.url()).pathname === "/api/audit-events" &&
          params(r).get("sort") === "action" &&
          params(r).get("direction") === "desc",
      );
      await actionHeader.locator("button").click();
      expect(params(await desc).get("offset")).toBe("0");
      await expect(actionHeader).toHaveAttribute("aria-sort", "descending");

      // The oldest events lead page 1: only a sort across ALL pages can show them.
      await expect(section.getByText("Page 1 of 2")).toBeVisible();
      await expect(rows.nth(0)).toContainText("Signed in");
      await expect(rows.nth(1)).toContainText("Registered account");
      await expect(rows.nth(2)).toContainText("Created dashboard");
      await expect(section.getByText("Sorted within this page")).toHaveCount(0);
      await page.screenshot({
        path: evidencePath("HEL-2047", `sorted-${theme}-${viewport.name}.png`),
        fullPage: false,
      });

      // Next keeps the sort.
      const next = page.waitForRequest(
        (r) =>
          new URL(r.url()).pathname === "/api/audit-events" && params(r).get("offset") === "50",
      );
      await nextButton.scrollIntoViewIfNeeded();
      await nextButton.click();
      const nextRequest = await next;
      expect(params(nextRequest).get("sort")).toBe("action");
      expect(params(nextRequest).get("direction")).toBe("desc");
      await expect(section.getByText("Page 2 of 2")).toBeVisible();
      await expect(section.getByText("Sorted within this page")).toHaveCount(0);
    });
  }
}
