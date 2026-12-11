import { expect, test, type APIRequestContext } from "@playwright/test";
import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-2048 -- the Home shelf's icon preview draws a glyph per Output kind on large Output blocks, from the `outputKind`
// the panel list already carries. Seeds one dashboard with a table Output panel and a metric Output panel, then proves in
// the running app (both themes, desktop and phone) that the two blocks carry different glyphs, and that the panel list
// answered the shelf with the kinds (no extra request is asserted by hel1578-home-changed-dot, run unchanged).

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
  test(`Home icon preview draws the Output kind glyphs (${width}x${height} ${theme})`, async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width, height });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await registerAndLogin(page, request, {
      prefix: "hel2048k",
      displayName: "HEL-2048 Kinds",
      domain: "example.com",
      label: `kinds${theme}${width}`,
      isolate: true,
    });
    const source = await post<{ id: string }>(request, "/api/data-sources", {
      name: "HEL-2048 Source",
      type: "static",
      columns: [
        { name: "note", type: "string", required: true },
        { name: "amount", type: "integer" },
      ],
      rows: [["seed", 100]],
    });
    const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
      name: "hel2048-kinds",
      roots: [{ sourceId: source.id }],
    });
    const table = await post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
      kind: "table",
      name: "Table out",
      config: {},
    });
    const metric = await post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
      kind: "metric",
      name: "Metric out",
      config: { fieldMapping: {}, aggregation: { value: "amount", agg: "sum" }, format: "integer" },
    });
    const dashboard = await post<{ id: string }>(request, "/api/dashboards", {
      name: "HEL-2048 Kinds board",
    });
    for (const [title, out] of [
      ["Table panel", table.id],
      ["Metric panel", metric.id],
    ] as const) {
      await post(request, "/api/panels", {
        dashboardId: dashboard.id,
        title,
        type: "output",
        config: { outputId: out },
      });
    }

    await page.goto("/home");
    const glyphs = page.locator(".home-thumb--icons [data-glyph]");
    await expect(glyphs.first()).toBeVisible({ timeout: 30_000 });
    const kinds = await glyphs.evaluateAll((els) =>
      els.map((el) => el.getAttribute("data-glyph") ?? ""),
    );
    expect(kinds).toEqual(expect.arrayContaining(["table", "metric"]));
    const markup = await glyphs.evaluateAll((els) => els.map((el) => el.innerHTML));
    expect(new Set(markup).size, "table and metric glyph shapes differ").toBeGreaterThanOrEqual(2);
    await page
      .locator(".home-thumb--icons")
      .first()
      .screenshot({ path: evidencePath("HEL-2048", `glyphs-${width}-${theme}.png`) });
  });
}
