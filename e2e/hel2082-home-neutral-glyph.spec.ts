import { expect, test, type APIRequestContext } from "@playwright/test";
import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-2082 -- on the Home shelf's icon preview an Output panel with no known kind (a removed Output, which carries no
// `outputKind`, or a kind value this build does not know) draws a neutral glyph, never the chart glyph a live chart
// Output draws. Seeds a removed Output panel, a live chart Output panel and a third whose panel-list `outputKind` is
// rewritten to an unknown value (the server never sends one), then proves in the running app (both themes, desktop and
// phone) that the neutral glyph differs from the chart's, is visible, and that the live chart keeps `data-glyph="chart"`.

test.describe.configure({ mode: "parallel" });
test.setTimeout(120_000);

const CASES = [
  { theme: "light", width: 1280, height: 900 },
  { theme: "dark", width: 1280, height: 900 },
  { theme: "light", width: 390, height: 844 },
  { theme: "dark", width: 390, height: 844 },
] as const;

async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(201);
  return (await res.json()) as T;
}

for (const { theme, width, height } of CASES) {
  test(`Home icon preview draws a neutral glyph for no-kind Outputs (${width}x${height} ${theme})`, async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width, height });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await registerAndLogin(page, request, {
      prefix: "hel2082n",
      displayName: "HEL-2082 Neutral",
      domain: "example.com",
      label: `neutral${theme}${width}`,
      isolate: true,
    });
    const source = await post<{ id: string }>(request, "/api/data-sources", {
      name: "HEL-2082 Source",
      type: "static",
      columns: [
        { name: "note", type: "string", required: true },
        { name: "amount", type: "integer" },
      ],
      rows: [["seed", 100]],
    });
    const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
      name: "hel2082-neutral",
      roots: [{ sourceId: source.id }],
    });
    const outputOf = (kind: string, name: string) =>
      post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
        kind,
        name,
        config: {},
      });
    const chart = await outputOf("chart", "Chart out");
    const unknown = await outputOf("table", "Unknown out");
    const removed = await outputOf("table", "Removed out");
    // One dashboard per case, so each card's single large block is on the first screen of its preview.
    const boards: Record<string, string> = {};
    for (const [name, out] of [
      ["chart", chart.id],
      ["unknown", unknown.id],
      ["removed", removed.id],
    ] as const) {
      const dashboard = await post<{ id: string }>(request, "/api/dashboards", {
        name: `HEL-2082 ${name}`,
      });
      await post(request, "/api/panels", {
        dashboardId: dashboard.id,
        title: `${name} panel`,
        type: "output",
        config: { outputId: out },
      });
      boards[name] = dashboard.id;
    }
    // Deleting an Output deletes its panels, and a panel is only "removed" when its Output's creator no longer has standing
    // (a second user's Output on this board), so the panel list is rewritten to what the server sends in each case: a
    // removed panel has no `outputKind` and `outputAccess: "removed"`; the server never sends an unknown kind at all.
    type ListedPanel = { outputKind?: string; outputAccess?: string };
    const rewrite = (dashboardId: string, edit: (panel: ListedPanel) => void) =>
      page.route(new RegExp(`/api/dashboards/${dashboardId}/panels(\\?.*)?$`), async (route) => {
        const response = await route.fetch();
        const body = (await response.json()) as { items: ListedPanel[] };
        body.items.forEach(edit);
        await route.fulfill({ response, json: body });
      });
    await rewrite(boards.unknown, (p) => {
      p.outputKind = "not-a-kind";
    });
    await rewrite(boards.removed, (p) => {
      delete p.outputKind;
      p.outputAccess = "removed";
    });

    await page.goto("/home");
    const glyphOf = async (name: string) => {
      const glyph = page
        .locator(`a[href="/dashboards/${boards[name]}"] .home-thumb--icons [data-glyph]`)
        .first();
      await expect(glyph, `${name}: glyph is drawn`).toBeVisible({ timeout: 30_000 });
      return {
        id: await glyph.getAttribute("data-glyph"),
        markup: await glyph.innerHTML(),
      };
    };
    const live = await glyphOf("chart");
    const unknownGlyph = await glyphOf("unknown");
    const removedGlyph = await glyphOf("removed");
    expect(live.id, "live chart keeps its glyph").toBe("chart");
    expect(unknownGlyph.id).toBe("output");
    expect(removedGlyph.id).toBe("output");
    expect(unknownGlyph.markup, "unknown-kind glyph is not the chart glyph").not.toEqual(
      live.markup,
    );
    expect(removedGlyph.markup, "removed glyph is not the chart glyph").not.toEqual(live.markup);
    for (const name of Object.keys(boards)) {
      await page
        .locator(`a[href="/dashboards/${boards[name]}"] .home-thumb--icons`)
        .screenshot({ path: evidencePath("HEL-2082", `${name}-${width}-${theme}.png`) });
    }
  });
}
