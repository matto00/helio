import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { waitForPanelGrid } from "./support/panelGridReady";
import {
  AUTH,
  expectShown,
  historyLength,
  listRow,
  path,
  seedDashboards,
  tabNamed,
} from "./support/hel2185-picker-url";

// HEL-2185 -- the URL follows the shown dashboard when the selection changes without a pick: delete (replace), create,
// tab close (push; Back reopens the closed dashboard), the last tab, an unknown deep link, a background-tab open, the
// first run, and a pending layout drag that a pick must not lose. Per-test users (the /api limit is per user).

test.describe.configure({ mode: "parallel" });
test.setTimeout(150_000);
test.use({ viewport: { width: 1280, height: 800 } });

const closeTab = (page: Page, name: string) =>
  page.locator(`button[title="Close ${name}"]`).click({ force: true }); // aria-hidden, hover-revealed

test("deleting the routed dashboard replaces the URL with its neighbour", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "delete" });
  const ids = await seedDashboards(request, ["Pick A", "Pick B"]);
  await page.goto(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");
  await listRow(page, "Pick B").click({ modifiers: ["Control"] });
  await expect(tabNamed(page, "Pick B")).toBeVisible();
  const before = await historyLength(page);

  await listRow(page, "Pick A").hover();
  await page.getByRole("button", { name: "Pick A actions" }).click();
  await page.getByRole("menuitem", { name: /^Delete/ }).click();
  await page.getByRole("button", { name: "Confirm", exact: true }).click();
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick B"]}`);
  await expect(page.getByText("Pick B body", { exact: true })).toBeVisible();
  expect(await historyLength(page)).toBe(before); // replaced, not pushed
});

test("creating a dashboard moves the URL to it", async ({ page, request }) => {
  await registerAndLogin(page, request, { ...AUTH, label: "create" });
  const ids = await seedDashboards(request, ["Pick A"]);
  await page.goto(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");

  await page.getByRole("button", { name: "Add dashboard" }).click();
  await page.getByLabel("Dashboard name").fill("Pick C");
  await page.getByRole("button", { name: "Create dashboard" }).click();
  await expect(listRow(page, "Pick C")).toBeVisible();
  await expect.poll(() => path(page)).not.toBe(`/dashboards/${ids["Pick A"]}`);
  expect(path(page)).toMatch(/^\/dashboards\/[^/]+$/);
  await expect(listRow(page, "Pick C")).toHaveAttribute("aria-pressed", "true");
});

test("closing the active tab moves to its neighbour; Back reopens the closed one; the last tab leaves the bare URL", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "tabs" });
  const ids = await seedDashboards(request, ["Pick A", "Pick B"]);
  await page.goto(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");
  await listRow(page, "Pick B").click({ modifiers: ["Control"] });
  await expect(tabNamed(page, "Pick B")).toBeVisible();

  await tabNamed(page, "Pick A").hover();
  await closeTab(page, "Pick A");
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick B"]}`);
  await expect(page.getByText("Pick B body", { exact: true })).toBeVisible();

  await page.goBack();
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
  await expect(page.getByText("Pick A body", { exact: true })).toBeVisible();
  // reopened in the active tab in place of B (the existing replace-active-tab rule)
  await expect(tabNamed(page, "Pick A")).toHaveAttribute("aria-selected", "true");

  await tabNamed(page, "Pick A").hover();
  await closeTab(page, "Pick A");
  await expect(page.getByText("No dashboard open")).toBeVisible();
  await expect.poll(() => path(page)).toBe("/dashboards");
});

test("an unknown deep link stays Dashboard not found; a background-tab open keeps the URL", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "unknown" });
  const ids = await seedDashboards(request, ["Pick A", "Pick B"]);
  await page.goto("/dashboards/00000000-0000-4000-8000-000000000000");
  await expect(page.getByText("Dashboard not found")).toBeVisible();
  await page.waitForTimeout(1500); // a late redirect would have fired by now
  expect(path(page)).toBe("/dashboards/00000000-0000-4000-8000-000000000000");
  await expect(page.getByText("Dashboard not found")).toBeVisible();

  await page.goto(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");
  const before = await historyLength(page);
  await listRow(page, "Pick B").click({ button: "middle" });
  await expect(tabNamed(page, "Pick B")).toBeVisible();
  expect(path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
  expect(await historyLength(page)).toBe(before);
  await expect(page.getByText("Pick A body", { exact: true })).toBeVisible();
});

test("first run from the bare drop zone lands on /dashboards/<id> carrying the build result", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "firstrun" });
  await page.goto("/dashboards");
  await expect(page.getByRole("heading", { name: "Build your first dashboard" })).toBeVisible();
  await page.getByTestId("first-run-file-input").setInputFiles({
    name: "orders.csv",
    mimeType: "text/csv",
    buffer: Buffer.from("region,revenue\nEast,100\nWest,150\n"),
  });
  await expect.poll(() => path(page), { timeout: 60_000 }).toMatch(/^\/dashboards\/[^/]+$/);
  // the redirect must not have bounced it back, and the router state (what the refine bar reads) survived
  await page.waitForTimeout(1000);
  expect(path(page)).toMatch(/^\/dashboards\/[^/]+$/);
  const state = await page.evaluate(() => window.history.state?.usr?.firstRun?.dashboardId ?? null);
  expect(state).toBe(path(page).split("/")[2]);
});

test("a layout drag on A, then a pick of B, still saves A", async ({ page, request }) => {
  await registerAndLogin(page, request, { ...AUTH, label: "drag" });
  const ids = await seedDashboards(request, ["Pick A", "Pick B"]);
  const patches: string[] = [];
  page.on("request", (r) => {
    if (r.method() === "PATCH" && r.url().includes(`/api/dashboards/${ids["Pick A"]}/update`))
      patches.push(r.postData() ?? "");
  });
  await page.goto(`/dashboards/${ids["Pick A"]}`);
  await waitForPanelGrid(page, 1);
  await page.getByRole("button", { name: "Edit layout" }).click();
  const handle = page.locator(".panel-grid-card__handle").first();
  const bb = (await handle.boundingBox())!;
  const sx = bb.x + bb.width / 2;
  const sy = bb.y + bb.height / 2;
  await page.mouse.move(sx, sy);
  await page.mouse.down();
  await page.mouse.move(sx + 300, sy, { steps: 8 });
  await page.mouse.move(sx + 500, sy, { steps: 8 });
  await page.waitForTimeout(50);
  await page.mouse.up();
  await expect(page.getByText("Unsaved changes")).toBeVisible();

  await listRow(page, "Pick B").click();
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick B"]}`);
  await expect.poll(() => patches.length, { timeout: 15_000 }).toBeGreaterThan(0);
  const bodies = patches.map(
    (raw) => JSON.parse(raw) as { dashboard?: { layout?: Record<string, { x: number }[]> } },
  );
  const layoutBody = bodies.find((body) => body.dashboard?.layout !== undefined);
  expect(layoutBody, `a layout PATCH among ${patches.length} PATCHes`).toBeDefined();
  // the drag moved the panel right in whichever breakpoint the viewport uses
  const xs = Object.values(layoutBody!.dashboard!.layout!).flatMap((items) =>
    items.map((i) => i.x),
  );
  expect(Math.max(...xs)).toBeGreaterThan(0);
});
