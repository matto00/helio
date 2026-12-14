import { expect, test, type Browser, type Page } from "@playwright/test";

import { FormStack } from "./support/formStackFixture";

// HEL-2113 -- a dashboard load asked for each form panel's schema twice on the dev build (React.StrictMode mounts,
// unmounts and remounts every effect), which spent the per-user /api budget HEL-2109 ran out of. Untagged on purpose:
// this runs on the default dev project, where the double is. The production build already makes one request per form
// (probed 2026-12-13, probe.md) and is re-measured once by hand, not by a tagged spec.
// The fixture's two forms (a note form and a counter form) bind two DISTINCT dataset sources, so per-panel and
// per-source counts coincide. Every test drives its own fresh principals (HEL-2109).

const SETTLE_MS = 2_000;

let stack: FormStack | undefined;

function schemaRequests(page: Page): { dataSource: string[]; form: string[] } {
  const seen = { dataSource: [] as string[], form: [] as string[] };
  page.on("request", (r) => {
    if (r.method() !== "GET") return;
    const { pathname } = new URL(r.url());
    if (/^\/api\/data-sources\/[^/]+\/schema$/.test(pathname)) seen.dataSource.push(pathname);
    else if (/^\/api\/panels\/[^/]+\/form-schema$/.test(pathname)) seen.form.push(pathname);
  });
  return seen;
}

async function loadStack(
  browser: Browser,
  label: string,
  asEditor: boolean,
): Promise<{ page: Page; seen: ReturnType<typeof schemaRequests> }> {
  stack = await FormStack.create(browser, label, { separateViewer: asEditor });
  const actor = asEditor ? stack.viewer : stack.owner;
  const page = await actor.context.newPage();
  await page.setViewportSize({ width: 1280, height: 900 });
  const seen = schemaRequests(page);
  await page.goto(`/dashboards/${stack.dashboardId}`);
  await expect(page.getByRole("textbox", { name: "Note" })).toBeVisible({ timeout: 20_000 });
  await expect(page.getByText("Widgets").first()).toBeVisible({ timeout: 20_000 });
  // A late duplicate (a remount's second request) must be seen before counting.
  await page.waitForTimeout(SETTLE_MS);
  return { page, seen };
}

test.describe("HEL-2113 form panels ask for their schema once per dashboard load", () => {
  test.setTimeout(90_000);

  test.afterEach(async () => {
    const current = stack;
    stack = undefined;
    await current?.dispose();
  });

  test("owner: one /schema request per form panel and no /form-schema", async ({ browser }) => {
    const { page, seen } = await loadStack(browser, "count-owner", false);
    await page.close();
    expect(seen.form, "an owner never reads the panel form-schema route").toEqual([]);
    expect(
      seen.dataSource,
      `two forms, two sources: ${JSON.stringify(seen.dataSource)}`,
    ).toHaveLength(2);
    expect(new Set(seen.dataSource).size, "each source is read once").toBe(2);
  });

  test("editor: one /form-schema request per form panel and no /data-sources", async ({
    browser,
  }) => {
    const { page, seen } = await loadStack(browser, "count-editor", true);
    await page.close();
    expect(seen.dataSource, "a non-owner never reads a data source's own schema").toEqual([]);
    expect(seen.form, `two forms, two panels: ${JSON.stringify(seen.form)}`).toHaveLength(2);
    expect(new Set(seen.form).size, "each panel is read once").toBe(2);
  });
});
