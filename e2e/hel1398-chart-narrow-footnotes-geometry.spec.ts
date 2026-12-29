import { writeFileSync } from "node:fs";
import { expect, test, type Page } from "@playwright/test";
import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { cells } from "./support/nightly";
import { deleteExact } from "./support/remountBurstSeed";
import { MIN_CANVAS_PX, seed } from "./support/hel1398-chart-narrow-footnotes";

// HEL-1398 -- a w=2, h=4 chart (the grid's narrowest/shortest card) carrying BOTH the annotation
// footnote and the truncation note must keep a usable chart canvas. Red-first: on the unfixed code the
// two footnotes eat the card and the canvas collapses. Measured in the running app, light theme,
// plus the phone stack (reported only -- HEL-1438 owns the stack card height) and the live
// "matching rows" wording under a viewer filter (item 4).

interface Rect {
  top: number;
  bottom: number;
  height: number;
}

/** Geometry of the w=2 card's stacked regions, in viewport px (null when absent). */
async function geometry(page: Page): Promise<Record<string, Rect | null>> {
  return page.locator(".react-grid-item", { hasText: "HEL-1398 narrow" }).evaluate((card) => {
    const rect = (sel: string) => {
      const el = card.querySelector(sel);
      if (!el) return null;
      const r = el.getBoundingClientRect();
      return { top: r.top, bottom: r.bottom, height: r.height };
    };
    return {
      card: rect("article.panel-grid-card"),
      top: rect(".panel-grid-card__top"),
      bar: rect(".output-viewer-control-bar"),
      content: rect(".panel-content"),
      canvas: rect(".chart-panel__canvas"),
      annotation: rect(".chart-panel__annotation"),
      note: rect(".chart-panel__truncation-note"),
      footer: rect(".panel-grid-card__footer"),
    };
  });
}

// HEL-1398 cycle 3 -- the title/footer tightening is scoped to chart cards that carry a footnote:
// a table card and a footnote-less chart at the same w=2,h=4 keep their wrapping title and footer.
// One theme: nothing in this file reads a colour (themeSizeParity.css.test.ts keeps themes size-free).
// sweep: the other theme runs nightly
for (const theme of cells(["light"], ["dark"])) {
  test(
    `HEL-1398 scope: non-footnote w=2,h=4 cards keep an unclamped title (${theme})`,
    {
      tag: "@nightly",
    },
    async ({ page, request }) => {
      test.setTimeout(180_000);
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      const { email } = await registerAndLogin(page, request, {
        prefix: "hel1398s",
        label: theme,
        displayName: "HEL-1398 scope",
        isolate: true,
      });
      const post = async <T>(url: string, data: unknown) => {
        const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
        expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
        return (await res.json()) as T;
      };
      const dash = await post<{ id: string }>("/api/dashboards", { name: "HEL-1398 scope" });
      const source = await post<{ id: string }>("/api/data-sources", {
        name: "HEL-1398 scope source",
        type: "static",
        columns: [
          { name: "region", type: "string", required: true },
          { name: "revenue", type: "integer", required: true },
        ],
        rows: [
          ["East", 1],
          ["West", 2],
          ["North", 3],
        ],
      });
      const pipeline = await post<{ id: string }>("/api/pipelines", {
        name: "HEL-1398 scope pipeline",
        roots: [{ sourceId: source.id }],
      });
      const out = (kind: string, name: string, config: unknown) =>
        post<{ id: string }>(`/api/pipelines/${pipeline.id}/outputs`, { kind, name, config });
      const table = await out("table", "scope table", {});
      const chart = await out("chart", "scope chart", {
        chartType: "bar",
        fieldMapping: { xAxis: "region", yAxis: "revenue" },
      });
      await post(`/api/pipelines/${pipeline.id}/run`, {});
      const titles = ["Quarterly revenue table", "Plain chart without footnotes"];
      const p1 = await post<{ id: string }>("/api/panels", {
        dashboardId: dash.id,
        title: titles[0],
        type: "output",
        config: { outputId: table.id },
      });
      const p2 = await post<{ id: string }>("/api/panels", {
        dashboardId: dash.id,
        title: titles[1],
        type: "output",
        config: { outputId: chart.id },
      });
      const item = (panelId: string, x: number) => ({ panelId, x, y: 0, w: 2, h: 4 });
      const layout = {
        lg: [item(p1.id, 0), item(p2.id, 2)],
        md: [item(p1.id, 0), item(p2.id, 2)],
        sm: [item(p1.id, 0), item(p2.id, 2)],
        xs: [item(p1.id, 0), { ...item(p2.id, 0), y: 4 }],
      };
      const upd = await request.patch(`/api/dashboards/${dash.id}/update`, {
        data: { fields: ["layout"], dashboard: { layout } },
        headers: { [CSRF_HEADER]: "1" },
      });
      expect(upd.status(), await upd.text()).toBe(200);
      console.log(`[HEL-1398 e2e] user ${email} created ${dash.id} ${pipeline.id} ${source.id}`);
      try {
        await page.setViewportSize({ width: 1504, height: 1000 });
        await page.goto(`/dashboards/${dash.id}`);
        for (const title of titles) {
          const card = page.locator(".react-grid-item", { hasText: title });
          await expect(card).toBeVisible({ timeout: 20_000 });
          await page.waitForTimeout(800);
          const info = await card.locator(".panel-grid-card__title").evaluate((el) => ({
            clamp: getComputedStyle(el).webkitLineClamp,
            lines: Math.round(
              el.getBoundingClientRect().height / parseFloat(getComputedStyle(el).lineHeight),
            ),
            cardWidth: el.closest(".react-grid-item")!.getBoundingClientRect().width,
          }));
          console.log(`[HEL-1398 scope ${theme}] ${title} ${JSON.stringify(info)}`);
          expect(info.cardWidth, "narrow w=2 card").toBeLessThan(260);
          expect(info.clamp, `${title}: title is not line-clamped`).toBe("none");
          expect(info.lines, `${title}: title wraps over several lines`).toBeGreaterThanOrEqual(2);
        }
      } finally {
        await deleteExact(request, `/api/dashboards/${dash.id}`);
        await deleteExact(request, `/api/pipelines/${pipeline.id}`);
        await deleteExact(request, `/api/data-sources/${source.id}`);
      }
    },
  );
}

// CR2 -- the narrow layout must FIT: canvas and both footnotes inside `.panel-content`, which itself
// sits below the header / control bar and above the footer, at both viewports the w=2 card has two
// widths (1504 -> 216px with a wrapping title; 1900 -> 254px), with and without a control bar.
const TOL = 0.5;
// sweep: the other theme runs nightly
for (const theme of cells(["light"], ["dark"])) {
  for (const vw of [1504, 1900]) {
    for (const controls of [false, true]) {
      test(
        `HEL-1398 containment: w=2,h=4 @${vw}px ${controls ? "with" : "no"} control bar (${theme})`,
        {
          tag: "@nightly",
        },
        async ({ page, request }) => {
          test.setTimeout(180_000);
          await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
          const { email } = await registerAndLogin(page, request, {
            prefix: "hel1398c",
            label: `${theme}-${vw}-${controls ? "ctl" : "std"}`,
            displayName: "HEL-1398 containment",
            isolate: true,
          });
          const ids = await seed(request, 2, 4, controls);
          console.log(`[HEL-1398 e2e] user ${email} created ${JSON.stringify(ids)}`);
          try {
            await page.setViewportSize({ width: vw, height: 1000 });
            await page.goto(`/dashboards/${ids.dashboard}`);
            const card = page.locator(".react-grid-item", { hasText: "HEL-1398 narrow" });
            await expect(card.locator(".chart-panel__truncation-note")).toBeVisible({
              timeout: 20_000,
            });
            await page.waitForTimeout(1_200);
            const g = await geometry(page);
            const tag = `${vw}-${controls ? "ctl" : "std"}-${theme}`;
            console.log(`[HEL-1398 geometry ${tag}] ${JSON.stringify(g)}`);
            writeFileSync(
              evidencePath("HEL-1398", `geometry-${tag}.json`),
              JSON.stringify(g, null, 2),
            );
            await page.mouse.move(0, 0);
            await card.screenshot({ path: evidencePath("HEL-1398", `containment-${tag}.png`) });
            const { content, canvas, annotation, note, footer, top, bar } = g;
            expect(content && canvas && annotation && note && footer && top).toBeTruthy();
            expect(canvas!.top, "canvas starts inside the content box").toBeGreaterThanOrEqual(
              content!.top - TOL,
            );
            for (const [name, r] of [
              ["annotation", annotation!],
              ["note", note!],
              ["canvas", canvas!],
            ] as const) {
              expect(r.bottom, `${name} ends inside the content box`).toBeLessThanOrEqual(
                content!.bottom + TOL,
              );
            }
            expect(content!.top, "content below the header").toBeGreaterThanOrEqual(
              top!.bottom - TOL,
            );
            if (bar) {
              expect(content!.top, "content below the control bar").toBeGreaterThanOrEqual(
                bar.bottom - TOL,
              );
              expect(canvas!.top, "canvas below the control bar").toBeGreaterThanOrEqual(
                bar.bottom - TOL,
              );
            }
            expect(content!.bottom, "content above the footer").toBeLessThanOrEqual(
              footer!.top + TOL,
            );
            expect(note!.height, "the note stays visible").toBeGreaterThan(8);
            if (controls) {
              // HEL-1444 D3: with a viewer-control bar the w=2 annotation yields to the control bar --
              // visually hidden (the sr-only recipe) but still in the accessibility tree.
              expect(
                annotation!.height,
                "the annotation is visually hidden (HEL-1444 D3)",
              ).toBeLessThanOrEqual(2);
              await expect(
                card.getByText("Source: internal sales ledger, refreshed nightly", { exact: true }),
                "the annotation stays in the accessibility tree (HEL-1444 D3)",
              ).toHaveCount(1);
            } else {
              expect(annotation!.height, "the annotation stays visible").toBeGreaterThan(8);
            }
            if (!controls) {
              expect(
                canvas!.height,
                `canvas (measured ${canvas!.height}px)`,
              ).toBeGreaterThanOrEqual(MIN_CANVAS_PX);
            } else {
              console.log(`[HEL-1398 control-bar canvas ${tag}] ${canvas!.height}px`);
            }
          } finally {
            await deleteExact(request, `/api/dashboards/${ids.dashboard}`);
            await deleteExact(request, `/api/pipelines/${ids.pipeline}`);
            await deleteExact(request, `/api/data-sources/${ids.source}`);
          }
        },
      );
    }
  }
}
