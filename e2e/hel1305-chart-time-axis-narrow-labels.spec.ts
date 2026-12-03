import { expect, test } from "@playwright/test";
import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { loginThenIsolate } from "./support/isolateLivePage";
import {
  CSRF,
  deleteExact,
  expectRendered,
  postJson,
  recordId,
  withChart,
} from "./support/hel1305-chart-time-axis";

// HEL-1305 -- charts over a timestamp x field on a live dashboard, light + dark, desktop + 375px.
//   * irregular days are spaced in proportion to the time between them (measured in rendered pixels);
//   * a series that misses a day plots a gap (null), never 0, and its tooltip reads an em dash;
//   * the "vs" overlay and reference marks still draw on a time axis; a stacked bar stacks by instant;
//   * an aggregated (grouped-by-timestamp) bar and a scatter use the time axis; a string-typed x (a non-date label column; a date-looking string column would be inferred timestamp) does not.
// Every created id is logged, appended to HEL1305_IDS_FILE (when set) the moment it exists, and deleted
// by exact id in `finally`.

// An intra-day (hourly) and a month-span timestamp line at 375px: the time axis must not run its
// labels together (`axisLabel.hideOverlap`), light and dark.
for (const theme of ["light", "dark"] as const) {
  test(`time-axis labels stay legible at 375px (${theme})`, async ({ page, request }) => {
    test.setTimeout(240_000);
    page.setDefaultTimeout(20_000);
    await page.setViewportSize({ width: 1440, height: 1300 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t as string), theme);
    const credentials = await registerUser(request, {
      prefix: `hel1305-labels-${theme}`,
      displayName: "HEL-1305",
      logEmail: false,
    });
    recordId("user", await currentUserId(request));
    await loginThenIsolate(page, credentials);

    const created: { sources: string[]; pipelines: string[]; dashboard?: string } = {
      sources: [],
      pipelines: [],
    };
    try {
      const columns = [
        { name: "ts", type: "timestamp" },
        { name: "value", type: "integer" },
      ];
      const hourly = Array.from({ length: 28 }, (_, i) => [
        new Date(Date.UTC(2026, 8, 1, 8 + i)).toISOString(),
        10 + ((i * 7) % 13),
      ]);
      const monthly = Array.from({ length: 11 }, (_, i) => [
        new Date(Date.UTC(2026, 1 + i, 1)).toISOString(),
        20 + ((i * 5) % 11),
      ]);
      const outputs: Array<[string, string]> = [];
      for (const [name, rows] of [
        ["Hourly", hourly],
        ["Monthly", monthly],
      ] as const) {
        const source = await postJson<{ id: string }>(
          request,
          "/api/data-sources",
          { name: `HEL-1305 ${name} ${theme}`, type: "static", columns, rows },
          201,
        );
        created.sources.push(source.id);
        recordId("data-source", source.id);
        const pipeline = await postJson<{ id: string }>(
          request,
          "/api/pipelines",
          { name: `HEL-1305 ${name} ${theme}`, roots: [{ sourceId: source.id }] },
          201,
        );
        created.pipelines.push(pipeline.id);
        recordId("pipeline", pipeline.id);
        const out = await postJson<{ id: string }>(
          request,
          `/api/pipelines/${pipeline.id}/outputs`,
          {
            kind: "chart",
            name: `HEL-1305 ${name}`,
            config: {
              aggregation: null,
              fieldMapping: { xAxis: "ts", yAxis: "value" },
              chartType: "line",
            },
          },
          201,
        );
        recordId("output", out.id);
        const run = await request.post(`/api/pipelines/${pipeline.id}/run`, {
          data: {},
          headers: CSRF,
        });
        expect(run.status(), await run.text()).toBe(200);
        outputs.push([`HEL-1305 P${name}`, out.id]);
      }
      const dashboard = await postJson<{ id: string }>(
        request,
        "/api/dashboards",
        { name: `HEL-1305 labels ${theme}` },
        201,
      );
      created.dashboard = dashboard.id;
      recordId("dashboard", dashboard.id);
      const batch = await postJson<{ panels: { id: string }[] }>(
        request,
        "/api/panels/batch",
        {
          dashboardId: dashboard.id,
          panels: outputs.map(([title, outputId]) => ({
            title,
            type: "output",
            config: { outputId },
          })),
        },
        201,
      );
      for (const p of batch.panels) recordId("panel", p.id);

      await page.goto("/dashboards");
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await page.getByText(`HEL-1305 labels ${theme}`).first().click();
      await page.setViewportSize({ width: 375, height: 900 });
      await expect(page.locator(".mobile-panel-stack:not([aria-hidden='true'] *)")).toBeVisible();
      for (const name of ["Hourly", "Monthly"]) {
        const card = page
          .locator(".mobile-panel-stack__item", { hasText: `HEL-1305 P${name}` })
          .first();
        await card.scrollIntoViewIfNeeded();
        await expectRendered(card);
        await page.waitForTimeout(1500);
        const info = await withChart(card, (chart) => {
          const x = chart.getOption().xAxis?.[0] as {
            type?: string;
            axisLabel?: { hideOverlap?: boolean };
          };
          return { type: x?.type, hideOverlap: x?.axisLabel?.hideOverlap };
        });
        console.log(`[HEL-1305 e2e] labels ${theme} ${name} ${JSON.stringify(info)}`);
        expect(info).toEqual({ type: "time", hideOverlap: true });
        await card.screenshot({
          path: evidencePath("HEL-1305", `labels-${name.toLowerCase()}-${theme}-375.png`),
        });
      }
    } finally {
      if (created.dashboard) await deleteExact(request, `/api/dashboards/${created.dashboard}`);
      for (const id of created.pipelines) await deleteExact(request, `/api/pipelines/${id}`);
      for (const id of created.sources) await deleteExact(request, `/api/data-sources/${id}`);
    }
  });
}
