import { writeFileSync } from "node:fs";
import { expect, test, type APIRequestContext } from "@playwright/test";
import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-2080 -- a Home preview glyph is drawn only when its block's fill has room for the glyph's own ink, and a drawn
// glyph's ink (stroke included) lies inside its block, per axis (the glyphs' ink bands differ: design.md D5). Seeds a
// 14-row dashboard with a 2-row markdown Output block, 3-row metric, markdown and insight Output blocks and a large
// table block, then measures every drawn glyph in the running app at 390 px (thin blocks hide a glyph whose ink does not
// fit: the 2-row block and the 3-row insight; the 3-row metric and markdown glyphs fit) and 1280 px (nothing changes),
// in both themes.

test.describe.configure({ mode: "parallel" });
test.setTimeout(120_000);

const CASES = [
  { theme: "light", width: 390, height: 844 },
  { theme: "dark", width: 390, height: 844 },
  { theme: "light", width: 1280, height: 900 },
  { theme: "dark", width: 1280, height: 900 },
] as const;

type Box = { x: number; y: number; w: number; h: number };
interface BlockMeasure {
  rows: number;
  /** Top grid row of the block in the 14-row preview. */
  row: number;
  side: "left" | "right";
  slot: Box;
  fill: Box;
  glyph: string | null;
  svgSize: number | null;
  ink: Box | null;
}

async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: { [CSRF_HEADER]: "1" } });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(201);
  return (await res.json()) as T;
}

for (const { theme, width, height } of CASES) {
  test(`Home preview glyphs stay inside their blocks (${width}x${height} ${theme})`, async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width, height });
    await page.addInitScript((t) => {
      window.localStorage.setItem("helio-theme", t);
      window.localStorage.setItem("helio.storyPanels", "off"); // no story merge: the blocks stay as seeded
    }, theme);
    await registerAndLogin(page, request, {
      prefix: "hel2080g",
      displayName: "HEL-2080 Glyphs",
      domain: "example.com",
      label: `glyph${theme}${width}`,
      isolate: true,
    });
    const source = await post<{ id: string }>(request, "/api/data-sources", {
      name: "HEL-2080 Source",
      type: "static",
      columns: [
        { name: "note", type: "string", required: true },
        { name: "amount", type: "integer" },
      ],
      rows: [["seed", 100]],
    });
    const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
      name: "hel2080-glyphs",
      roots: [{ sourceId: source.id }],
    });
    const output = (kind: string, name: string, config: unknown) =>
      post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, {
        kind,
        name,
        config,
      });
    const md = await output("markdown", "Words", { content: "words" });
    const metric = await output("metric", "Metric out", {
      fieldMapping: {},
      aggregation: { value: "amount", agg: "sum" },
      format: "integer",
    });
    const table = await output("table", "Table out", {});
    const insight = await output("insight", "Insight out", {});
    const dashboard = await post<{ id: string }>(request, "/api/dashboards", {
      name: "HEL-2080 Glyph board",
    });
    const panel = async (title: string, outputId: string) =>
      (
        await post<{ id: string }>(request, "/api/panels", {
          dashboardId: dashboard.id,
          title,
          type: "output",
          config: { outputId },
        })
      ).id;
    const two = await panel("Two rows", md.id);
    const threeMetric = await panel("Three metric", metric.id);
    const threeMd = await panel("Three words", md.id);
    const threeInsight = await panel("Three insight", insight.id);
    const large = await panel("Large table", table.id);
    // 12 columns, 14 rows (5 icon blocks, under the cap of 6): the 2-row and 3-row blocks are the thin ones.
    const items = (cols: number) => [
      { panelId: two, x: 0, y: 0, w: cols / 2, h: 2 },
      { panelId: threeMetric, x: cols / 2, y: 0, w: cols / 2, h: 3 },
      { panelId: threeMd, x: 0, y: 2, w: cols / 2, h: 3 },
      { panelId: threeInsight, x: cols / 2, y: 3, w: cols / 2, h: 3 },
      { panelId: large, x: 0, y: 6, w: cols, h: 8 },
    ];
    // Creating panels bumps the layout version: read the current one.
    const list = await request.get("/api/dashboards?limit=500");
    const current = (
      (await list.json()) as { items: { id: string; layoutVersion: number }[] }
    ).items.find((d) => d.id === dashboard.id)!;
    const patched = await request.patch(`/api/dashboards/${dashboard.id}/update`, {
      data: {
        fields: ["layout"],
        dashboard: {
          layout: { lg: items(12), md: items(10), sm: items(6), xs: items(2) },
          expectedLayoutVersion: current.layoutVersion,
        },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(patched.status(), await patched.text()).toBe(200);

    await page.goto("/home");
    const thumb = page.locator(".home-thumb--icons").first();
    // A hidden glyph stays in the DOM (display: none), so wait for the blocks, not for a visible glyph.
    await expect(thumb.locator(".home-iblock")).toHaveCount(5, { timeout: 30_000 });
    await expect(thumb.locator("[data-glyph]").last()).toBeVisible();

    // Stroke-inclusive ink: the union of every shape's box mapped to the page through the SVG's screen CTM, grown by half
    // the rendered stroke width (getBBox and getBoundingClientRect on SVG shapes leave the stroke out).
    const blocks = await thumb.evaluate((root): BlockMeasure[] => {
      const rect = (el: Element) => {
        const r = el.getBoundingClientRect();
        return { x: r.left, y: r.top, w: r.width, h: r.height };
      };
      const thumbRect = root.getBoundingClientRect();
      const rowHeight = thumbRect.height / 14;
      return [...root.querySelectorAll<HTMLElement>(".home-iblock")].map((block) => {
        const slot = rect(block);
        // A glyph hidden by the size query (display: none) stays in the DOM but is not drawn: count it as absent.
        const found = block.querySelector<SVGSVGElement>("svg.home-thumb__icon");
        const svg = found !== null && found.getClientRects().length > 0 ? found : null;
        let ink: Box | null = null;
        if (svg !== null) {
          const ctm = svg.getScreenCTM()!;
          let x0 = Infinity;
          let y0 = Infinity;
          let x1 = -Infinity;
          let y1 = -Infinity;
          for (const shape of svg.querySelectorAll<SVGGraphicsElement>(
            "path,rect,circle,line,polyline,ellipse",
          )) {
            const b = shape.getBBox();
            const half = (parseFloat(getComputedStyle(shape).strokeWidth) * ctm.a) / 2;
            for (const [px, py] of [
              [b.x, b.y],
              [b.x + b.width, b.y + b.height],
            ]) {
              const pt = new DOMPoint(px, py).matrixTransform(ctm);
              x0 = Math.min(x0, pt.x - half);
              y0 = Math.min(y0, pt.y - half);
              x1 = Math.max(x1, pt.x + half);
              y1 = Math.max(y1, pt.y + half);
            }
          }
          ink = { x: x0, y: y0, w: x1 - x0, h: y1 - y0 };
        }
        return {
          rows: Math.round(slot.h / rowHeight),
          row: Math.round((slot.y - thumbRect.top) / rowHeight),
          side: slot.x - thumbRect.left < thumbRect.width / 4 ? "left" : "right",
          slot,
          fill: rect(block.querySelector(".home-iblock__fill")!),
          glyph: svg?.getAttribute("data-glyph") ?? null,
          svgSize: svg === null ? null : svg.getBoundingClientRect().width,
          ink,
        };
      });
    });
    writeFileSync(
      evidencePath("HEL-2080", `measure-${width}-${theme}.json`),
      JSON.stringify(blocks, null, 2),
    );
    await thumb.screenshot({ path: evidencePath("HEL-2080", `preview-${width}-${theme}.png`) });

    const EPS = 0.01;
    for (const b of blocks) {
      if (b.ink === null) continue;
      const label = `${b.rows}-row ${b.side} block (fill ${b.fill.w.toFixed(2)} x ${b.fill.h.toFixed(2)})`;
      expect(b.svgSize, `${label}: glyph is 16 px`).toBe(16);
      expect(b.ink.x, `${label}: ink left`).toBeGreaterThanOrEqual(b.slot.x - EPS);
      expect(b.ink.y, `${label}: ink top`).toBeGreaterThanOrEqual(b.slot.y - EPS);
      expect(b.ink.x + b.ink.w, `${label}: ink right`).toBeLessThanOrEqual(
        b.slot.x + b.slot.w + EPS,
      );
      expect(b.ink.y + b.ink.h, `${label}: ink bottom`).toBeLessThanOrEqual(
        b.slot.y + b.slot.h + EPS,
      );
    }
    // Blocks by shape and top row: 2 rows = markdown; 3 rows at row 0 = metric, row 2 = markdown, row 3 = insight.
    const mTwoMarkdown = blocks.find((b) => b.rows === 2)!;
    const mThreeMetric = blocks.find((b) => b.rows === 3 && b.row === 0)!;
    const mThreeMarkdown = blocks.find((b) => b.rows === 3 && b.row === 2)!;
    const mThreeInsight = blocks.find((b) => b.rows === 3 && b.row === 3)!;
    if (width === 390) {
      expect(mTwoMarkdown.glyph, "2-row markdown Output (wide-x): no glyph").toBeNull();
      expect(mThreeInsight.glyph, "3-row insight Output (wide-y): no glyph").toBeNull();
      expect(mThreeMetric.glyph, "3-row metric Output (narrow): glyph kept").toBe("metric");
      expect(mThreeMarkdown.glyph, "3-row markdown Output (wide-x only): glyph kept").toBe(
        "markdown",
      );
    } else {
      expect(mTwoMarkdown.glyph, "1280: 2-row glyph kept").toBe("markdown");
      for (const b of blocks) expect(b.glyph, `1280: ${b.rows}-row glyph kept`).not.toBeNull();
    }
  });
}
