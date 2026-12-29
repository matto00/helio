import { writeFileSync } from "node:fs";
import { expect, test, type Locator, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { cells } from "./support/nightly";
import { deleteExact } from "./support/remountBurstSeed";
import { waitForWebFonts } from "./support/webFonts";
import {
  ANNOTATION,
  measure,
  seed,
  titleOf,
  TOL,
  variants,
  type Variant,
} from "./support/hel1444-footnoted-chart-canvas";

// HEL-1444 -- a short (h=4) desktop chart card carrying footnotes, optionally with a viewer-control bar,
// keeps a usable canvas at every width, its value-axis labels never overprint, and its title is a native
// tooltip. Measured in the running app (layout geometry only reads in a browser), light theme, 1440 + 1900.
// Red-first on unfixed main; the floors are the specs/ floors, never loosened.

const FLOOR = { plain: { two: 96, three: 84 }, ctl: { two: 60, three: 48 } } as const;

// Heights (px) of the stacked bars on unchanged main (a369a9cb8), measured by the red run of this spec.
// A multi-control bar and a lone range bar must be no taller than these (spec scenario).
const MAIN_BAR_HEIGHT = { two: { 2: 57, 4: 57 }, range: { 2: 57, 4: 57 } } as Record<
  string,
  Record<number, number>
>;

// Short enough to stay on one line at w=4 and w=6 (the floors assume a one-line header there).
const isOne = (v: { ctl: Variant["ctl"] }) => v.ctl === "one" || v.ctl === "text";

interface DrawnLabel {
  text: string;
  top: number;
  bottom: number;
}

type YAxisProbe = {
  /** The value axis' tick values, ascending (the axis minimum and maximum are its ends). */
  ticks: number[];
  /** The y-axis label texts ECharts actually drew (not hidden by `hideOverlap`), with their bands. */
  drawn: DrawnLabel[];
  /** What the option asked for, and the canvas / plot area it was asked for (evidence only). */
  splitNumber: number | null;
  chartHeight: number;
  /** The y-axis label font size (the compact 10px, or ECharts' 12px default). */
  fontSize: number;
  plotHeight: number;
} | null;

/** Reads the value-axis labels the card's ECharts instance DRAWS: its zrender text elements whose
 *  text is a tick label, minus any hidden by `hideOverlap`. */
async function yAxisProbe(card: Locator): Promise<YAxisProbe> {
  return card
    .locator("canvas")
    .first()
    .evaluate((canvas) => {
      type Fiber = { stateNode?: { getEchartsInstance?: () => unknown } | null; return?: Fiber };
      type Rect = { y: number; height: number; clone(): Rect; applyTransform(m: number[]): void };
      type TextEl = {
        ignore?: boolean;
        invisible?: boolean;
        parent?: TextEl | null;
        style?: { text?: string };
        getComputedTransform(): number[] | null;
        getBoundingRect(): Rect;
      };
      // `hideOverlap` hides the whole text element, which is the parent of the drawn tspan.
      const hidden = (el: TextEl | null | undefined): boolean =>
        !!el && (!!el.ignore || !!el.invisible || hidden(el.parent));
      let host: Element | null = canvas;
      while (host) {
        const key = Object.keys(host).find((k) => k.startsWith("__reactFiber$"));
        let f: Fiber | null | undefined = key
          ? (host as unknown as Record<string, Fiber>)[key]
          : null;
        while (f) {
          if (f.stateNode && typeof f.stateNode.getEchartsInstance === "function") {
            const chart = f.stateNode.getEchartsInstance() as {
              getModel(): {
                getComponent(
                  t: string,
                  i: number,
                ): {
                  axis: {
                    getViewLabels(): Array<{ formattedLabel: string; tick: { value: number } }>;
                  };
                };
              };
              getOption(): {
                yAxis?: Array<{ splitNumber?: number; axisLabel?: { fontSize?: number } }>;
              };
              getHeight(): number;
              getZr(): { storage: { getDisplayList(u?: boolean, ignored?: boolean): TextEl[] } };
            };
            const labels = chart.getModel().getComponent("yAxis", 0).axis.getViewLabels();
            const texts = new Set(labels.map((l) => l.formattedLabel));
            const drawn = chart
              .getZr()
              .storage.getDisplayList(true, true)
              .filter((el) => texts.has(el.style?.text ?? "") && !hidden(el))
              .map((el) => {
                const r = el.getBoundingRect().clone();
                const m = el.getComputedTransform();
                if (m) r.applyTransform(m);
                return { text: el.style!.text!, top: r.y, bottom: r.y + r.height };
              })
              .sort((a, b) => a.top - b.top);
            const grid = (
              chart.getModel() as unknown as {
                getComponent(
                  t: string,
                  i: number,
                ): { coordinateSystem: { getRect(): { height: number } } };
              }
            ).getComponent("grid", 0);
            return {
              ticks: labels.map((l) => l.tick.value).sort((a, b) => a - b),
              drawn,
              splitNumber: chart.getOption().yAxis?.[0]?.splitNumber ?? null,
              chartHeight: chart.getHeight(),
              fontSize: chart.getOption().yAxis?.[0]?.axisLabel?.fontSize ?? 12,
              plotHeight: grid.coordinateSystem.getRect().height,
            };
          }
          f = f.return;
        }
        host = host.parentElement;
      }
      return null;
    });
}

async function openDashboard(page: Page, id: string, width: number) {
  await page.setViewportSize({ width, height: 1000 });
  await page.goto(`/dashboards/${id}`);
  for (const v of variants()) {
    const card = page.locator(".react-grid-item", { hasText: titleOf(v) });
    await card.scrollIntoViewIfNeeded();
    await expect(card.locator(".chart-panel__truncation-note").first()).toBeVisible({
      timeout: 25_000,
    });
  }
  await page.waitForTimeout(1_500);
}

const VIEWPORTS = [1504, 1900];
// One theme: geometry only (themeSizeParity.css.test.ts keeps themes size-free).
// sweep: the other theme runs nightly
for (const theme of cells(["light"], ["dark"])) {
  for (const width of VIEWPORTS) {
    test(
      `HEL-1444 canvas floors, containment, title, y-axis @${width}px (${theme})`,
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        test.setTimeout(300_000);
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
        const { email } = await registerAndLogin(page, request, {
          prefix: "hel1444",
          label: `${theme}-${width}`,
          displayName: "HEL-1444",
          isolate: true,
        });
        const list = variants();
        const ids = await seed(request, list);
        console.log(`[HEL-1444 e2e] user ${email} created ${JSON.stringify(ids)}`);
        const all: Record<string, unknown> = {};
        try {
          await openDashboard(page, ids.dashboard, width);
          for (const v of list) {
            const card = page.locator(".react-grid-item", { hasText: titleOf(v) });
            await card.scrollIntoViewIfNeeded();
            await page.mouse.move(0, 0);
            await page.waitForTimeout(200);
            // The bar and header heights are font-metric dependent (the stacked bar is 57px with the web fonts, 58px in the
            // fallback faces): measure only once the swap has landed (HEL-1613).
            await waitForWebFonts(card);
            const m = await measure(card);
            const y = isOne(v) && v.h === 4 ? await yAxisProbe(card) : null;
            all[v.tag] = { m, y };
            const tag = `${theme}-${width}-${v.tag}`;
            await card.screenshot({ path: evidencePath("HEL-1444", `card-${tag}.png`) });
            const where = `${v.tag} @${width} ${theme}`;
            const { content, canvas, footer, top, bar, annotation, footnotes } = m;
            expect(content && canvas && footer && top, `${where}: regions present`).toBeTruthy();

            // Containment: nothing overlaps the header, the control bar or the footer.
            expect
              .soft(canvas!.top, `${where}: canvas inside content`)
              .toBeGreaterThanOrEqual(content!.top - TOL);
            for (const [n, r] of [
              ["canvas", canvas!],
              ...(annotation ? ([["annotation", annotation]] as const) : []),
              ...footnotes.map((f, i) => [`note${i}`, f] as const),
            ] as const) {
              expect
                .soft(r.bottom, `${where}: ${n} ends inside content`)
                .toBeLessThanOrEqual(content!.bottom + TOL);
            }
            expect
              .soft(content!.top, `${where}: content below header`)
              .toBeGreaterThanOrEqual(top!.bottom - TOL);
            if (bar) {
              expect
                .soft(content!.top, `${where}: content below bar`)
                .toBeGreaterThanOrEqual(bar.bottom - TOL);
            }
            expect
              .soft(content!.bottom, `${where}: content above footer`)
              .toBeLessThanOrEqual(footer!.top + TOL);
            expect
              .soft(m.footerOverrunPx, `${where}: footer within card content box`)
              .toBeLessThanOrEqual(TOL);

            // Title tooltip + accessible name (item 2).
            expect.soft(m.titleAttr, `${where}: title tooltip`).toBe(titleOf(v));
            await expect
              .soft(
                card.getByRole("heading", { name: titleOf(v), exact: true }),
                `${where}: accessible name`,
              )
              .toHaveCount(1);

            if (v.h === 5) {
              // Taller cards are unchanged: annotation visible, two-line clamp, label above input.
              expect.soft(annotation!.height, `${where}: annotation visible`).toBeGreaterThan(8);
              expect.soft(annotation!.lines, `${where}: two-line clamp kept`).toBe(2);
              expect
                .soft(m.label!.bottom, `${where}: label above input`)
                .toBeLessThanOrEqual(m.input!.top + TOL);
              continue;
            }

            if (v.ctl === "two" || v.ctl === "range") {
              const base = MAIN_BAR_HEIGHT[v.ctl][v.w];
              console.log(`[HEL-1444 bar ${where}] ${bar!.height}px (main ${base})`);
              expect
                .soft(bar!.height, `${where}: bar no taller than main`)
                .toBeLessThanOrEqual(base + TOL);
              expect
                .soft(m.label!.bottom, `${where}: label above input`)
                .toBeLessThanOrEqual(m.input!.top + TOL);
              continue;
            }

            // Footnotes: one line each; the annotation yields (sr-only) only at w=2 with a bar.
            const hidesAnnotation = v.w === 2 && isOne(v);
            for (const [i, f] of footnotes.entries()) {
              expect.soft(f.height, `${where}: note${i} visible`).toBeGreaterThan(8);
              expect.soft(f.lines, `${where}: note${i} one line`).toBe(1);
            }
            if (hidesAnnotation) {
              expect
                .soft(annotation!.height, `${where}: annotation visually hidden`)
                .toBeLessThanOrEqual(2);
              await expect
                .soft(
                  card.getByText(ANNOTATION, { exact: true }),
                  `${where}: annotation kept for assistive tech`,
                )
                .toHaveCount(1);
            } else {
              expect.soft(annotation!.height, `${where}: annotation visible`).toBeGreaterThan(8);
              expect.soft(annotation!.lines, `${where}: annotation one line`).toBe(1);
            }

            const floors = isOne(v) ? FLOOR.ctl : FLOOR.plain;
            const floor = v.kind === "hist" ? floors.three : floors.two;
            expect.soft(canvas!.height, `${where}: canvas height`).toBeGreaterThanOrEqual(floor);

            if (isOne(v)) {
              // The label sits beside its input on one row, inside the bar.
              const { label, input } = m;
              const mid = (label!.top + label!.bottom) / 2;
              expect
                .soft(mid, `${where}: label on the input's row`)
                .toBeGreaterThanOrEqual(input!.top - TOL);
              expect
                .soft(mid, `${where}: label on the input's row`)
                .toBeLessThanOrEqual(input!.bottom + TOL);
              expect.soft(m.labelClipped, `${where}: label text is not truncated`).toBe(false);
              expect
                .soft(label!.right, `${where}: label left of input`)
                .toBeLessThanOrEqual(input!.left + TOL);
              expect
                .soft(input!.right, `${where}: input inside bar`)
                .toBeLessThanOrEqual(bar!.right + TOL);
            }
          }

          // Value axis (C2): the labels ECharts draws never overprint; at least one is drawn, and when two fit
          // (a plot area of at least one label pitch) the axis minimum and maximum are both labelled.
          for (const v of list.filter((x) => isOne(x) && x.h === 4)) {
            const probe = (all[v.tag] as { y: YAxisProbe }).y;
            const where = `${v.tag} @${width} ${theme}`;
            expect(probe, `${where}: y axis readable`).not.toBeNull();
            const drawn = probe!.drawn;
            expect
              .soft(drawn.length, `${where}: at least one y label drawn`)
              .toBeGreaterThanOrEqual(1);
            // zrender's text rect is only ~6px tall for 10px text (the glyph ink), so comparing rects hides
            // labels whose line boxes overlap (HEL-1444 cycle 2: "60/30/0" drawn 7.5px apart passed). Drawn
            // labels must be at least one font line box (1.2 x the font size) apart, top to top.
            const lineBox = Math.ceil(probe!.fontSize * 1.2);
            for (let i = 1; i < drawn.length; i++) {
              expect
                .soft(
                  drawn[i].top - drawn[i - 1].top,
                  `${where}: y labels ${JSON.stringify(drawn)} closer than a ${lineBox}px line box`,
                )
                .toBeGreaterThanOrEqual(lineBox - 0.01);
            }
            // Two labels fit when the plot area is at least one label pitch (12px for the 10px font).
            if (probe!.ticks.length >= 2 && probe!.plotHeight >= 12) {
              const texts = drawn.map((d) => d.text);
              expect.soft(texts, `${where}: axis min labelled`).toContain(String(probe!.ticks[0]));
              expect
                .soft(texts, `${where}: axis max labelled`)
                .toContain(String(probe!.ticks[probe!.ticks.length - 1]));
            }
          }
          writeFileSync(
            evidencePath("HEL-1444", `measure-${theme}-${width}.json`),
            JSON.stringify(all, null, 2),
          );
        } finally {
          await deleteExact(request, `/api/dashboards/${ids.dashboard}`);
          await deleteExact(request, `/api/pipelines/${ids.pipeline}`);
          await deleteExact(request, `/api/data-sources/${ids.source}`);
          if (ids.extra) {
            await deleteExact(request, `/api/pipelines/${ids.extra.pipeline}`);
            await deleteExact(request, `/api/data-sources/${ids.extra.source}`);
          }
        }
      },
    );
  }
}
