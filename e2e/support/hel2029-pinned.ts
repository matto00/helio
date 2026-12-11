import { expect, type Locator, type Page } from "@playwright/test";
import {
  MAX_DELTA,
  THEME_BASE,
  hexToRgb,
  meanColor,
  mix,
  type Appearance,
  type Rgb,
} from "./hel2029-backgrounds";

// HEL-2029 task 5.2: helpers for the pinned-cell and scrolled-content measurements (design.md D5).

export interface CanvasCase {
  name: string;
  appearance: Appearance;
}

/** The three D5 cases for one theme: a soft gradient, a strong (scrimmed) gradient and a scrimmed flat preset. */
export function canvasCases(theme: "light" | "dark"): CanvasCase[] {
  return [
    {
      name: "soft-gradient",
      appearance: {
        background: "transparent",
        gridBackground: "transparent",
        canvas: {
          kind: "gradient",
          stops: theme === "light" ? ["#fde8d8", "#f7d9e6"] : ["#232a45", "#3a2a4a"],
          direction: "to-bottom",
        },
      },
    },
    {
      name: "strong-gradient",
      appearance: {
        background: "transparent",
        gridBackground: "transparent",
        canvas: {
          kind: "gradient",
          stops: theme === "light" ? ["#232a45", "#3a2a4a"] : ["#fde8d8", "#f7d9e6"],
          direction: "to-bottom",
        },
      },
    },
    {
      name: "scrimmed-flat",
      appearance:
        theme === "light"
          ? { background: "#20232f", gridBackground: "#263040" }
          : { background: "#e7e2d8", gridBackground: "#f2eee5" },
    },
  ];
}

/**
 * How far a pinned cell may sit from the surface beside it. A flat or scrimmed-flat card is exact (3 levels). A gradient's
 * pinned fill is the opaque MEAN of the gradient (the D5 fallback), so it can differ from the local colour by up to half
 * the gradient's own range: the tinted stops are 0.55 over the theme base, and a strong gradient is scrimmed (0.82 toward
 * the base). Returns the tolerance and the band it is derived from, both recorded as evidence.
 */
export function pinnedTolerance(
  theme: "light" | "dark",
  c: CanvasCase,
): { tolerance: number; band: number } {
  const canvas = c.appearance.canvas as { kind: string; stops?: string[] } | undefined;
  if (canvas?.kind !== "gradient" || canvas.stops === undefined) return { tolerance: 3, band: 0 };
  const [a, b] = canvas.stops.map((s) => mix(THEME_BASE[theme], hexToRgb(s), 0.55));
  const range = MAX_DELTA(a, b);
  const band = c.name === "strong-gradient" ? range * (1 - 0.82) : range;
  return { tolerance: Math.max(3, Math.ceil(band / 2) + 1), band };
}

/** The card hosting the table panel. */
export function tableCard(page: Page): Locator {
  return page.locator(".panel-grid-card", { has: page.locator(".ui-data-grid__table") }).first();
}

/** Pins the first column through the real pin-toggle control and waits for the pin to land. */
export async function pinFirstColumn(page: Page): Promise<void> {
  const toggle = page.getByRole("button", { name: /^Pin (through column|column) day$/ });
  await expect(toggle).toBeVisible();
  await toggle.click();
  await expect(page.locator("thead th.ui-data-grid__pinned-cell")).toHaveCount(1);
  await page.waitForTimeout(300);
}

/** Scrolls the table's own scroller (the first ancestor that overflows on that axis) and settles. */
export async function scrollTable(page: Page, axis: "x" | "y", value: number): Promise<number> {
  const max = await page
    .locator(".ui-data-grid__table")
    .first()
    .evaluate(
      (table, [a, v]) => {
        let el = table.parentElement;
        while (el !== null) {
          const overflows =
            a === "x" ? el.scrollWidth > el.clientWidth + 1 : el.scrollHeight > el.clientHeight + 1;
          if (overflows) break;
          el = el.parentElement;
        }
        if (el === null) throw new Error(`no ${a} scroller above the table`);
        if (a === "x") el.scrollLeft = v as number;
        else el.scrollTop = v as number;
        return a === "x" ? el.scrollWidth - el.clientWidth : el.scrollHeight - el.clientHeight;
      },
      [axis, value] as const,
    );
  await page.waitForTimeout(500);
  return max;
}

export interface Box {
  x: number;
  y: number;
  width: number;
  height: number;
}

/** Mean colour of a small patch centred vertically in `box`, `fromLeft` px from its left edge. */
export async function patchIn(page: Page, box: Box, fromLeft: number): Promise<Rgb> {
  return meanColor(page, {
    x: box.x + fromLeft,
    y: box.y + box.height / 2 - 2,
    width: 6,
    height: 4,
  });
}

export interface ShotStats {
  /** Largest per-pixel channel difference between the two shots. */
  maxDelta: number;
  /** Largest luminance spread inside the `after` shot (max minus min of 0..255 luminance). */
  rangeAfter: number;
}

/** Compares two same-size PNG shots in the page. */
export async function shotStats(page: Page, before: Buffer, after: Buffer): Promise<ShotStats> {
  return page.evaluate(
    async ([a, b]) => {
      const load = async (b64: string) => {
        const img = new Image();
        img.src = `data:image/png;base64,${b64}`;
        await img.decode();
        const c = document.createElement("canvas");
        c.width = img.width;
        c.height = img.height;
        const ctx = c.getContext("2d")!;
        ctx.drawImage(img, 0, 0);
        return ctx.getImageData(0, 0, img.width, img.height).data;
      };
      const [da, db] = await Promise.all([load(a), load(b)]);
      let maxDelta = 0;
      let lo = 255;
      let hi = 0;
      for (let i = 0; i < db.length; i += 4) {
        for (let k = 0; k < 3; k++) maxDelta = Math.max(maxDelta, Math.abs(da[i + k] - db[i + k]));
        const l = 0.2126 * db[i] + 0.7152 * db[i + 1] + 0.0722 * db[i + 2];
        lo = Math.min(lo, l);
        hi = Math.max(hi, l);
      }
      return { maxDelta, rangeAfter: hi - lo };
    },
    [before.toString("base64"), after.toString("base64")] as const,
  );
}
