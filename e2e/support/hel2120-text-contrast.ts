import { expect, type Locator, type Page } from "@playwright/test";
import { CONTRACT_RATIO } from "../../frontend/src/theme/contrastFloor";
import { evidencePath } from "./evidencePath";
import {
  MAX_DELTA,
  THEME_BASE,
  TINT_ALLOWANCE,
  contrast,
  parseCssColor,
  type Appearance,
  type Rgb,
} from "./hel2029-backgrounds";
import {
  DEFAULT_CELL,
  GRID_ONLY_CELL,
  PRESET_CELLS,
  TEXTURE_CELLS,
  COLOR_CELLS,
  WORST_GRADIENT,
  patchStats,
  type Cell,
  type PatchStats,
} from "./hel2103-banner";

// HEL-2120: the matrix and the rendered-pixel measurement behind the text-outside-panels specs (empty state, phone
// refresh line and chip row, cross-filter indicator, grid-colour-only banner). Each surface's text colours must meet
// 4.5:1 against the darkest AND the lightest pixel of an ink-free region beside the text, on every custom background.

/** `HEL2120_SURVEY=1`: measure the whole matrix (every preset, both textures, ...) and log, asserting nothing. */
export const SURVEY = process.env.HEL2120_SURVEY === "1";

export type Theme = "light" | "dark";

/** The two presets with the lowest current-code figure across the surfaces, per theme (measurements.md, "Ranking"). */
export const STRONGEST: Record<Theme, string[]> = {
  light: ["preset-slate", "preset-ember-glow"],
  dark: ["preset-meadow", "preset-dawn"],
};

const SATURATED_CELL: Cell = {
  name: "color-ff2d6f",
  canvas: "color",
  appearance: { background: "#ff2d6f", gridBackground: "transparent" },
  assert: true,
};

/** A flat window colour AND a grid colour: both rules paint, and the refresh line's padding override must still win. */
export const COLOR_GRID_CELL: Cell = {
  name: "color-plus-grid",
  canvas: "color",
  appearance: { background: "#111827", gridBackground: "#ff2d6f" },
  assert: true,
};

export const GRID_CELL: Cell = { ...GRID_ONLY_CELL, assert: true };

function presetsNamed(names: string[]): Cell[] {
  return names.map((name) => {
    const cell = PRESET_CELLS.find((c) => c.name === name);
    if (!cell) throw new Error(`unknown preset cell ${name}`);
    return cell;
  });
}

/** The cells one surface-test measures, partitioned across users (never repeated: a load costs about 12 `/api` requests,
 *  so one user cannot take eight reloads inside the 60 s window). Test A: the baseline and the strongest cells; test B:
 *  the texture, the saturated colour and the two grid-colour cells. A survey chunks the whole matrix four to a user. */
export function cellGroups(theme: Theme, includeB = true): Cell[][] {
  if (SURVEY) {
    const all = [
      DEFAULT_CELL,
      WORST_GRADIENT,
      ...PRESET_CELLS,
      ...TEXTURE_CELLS,
      ...COLOR_CELLS,
      SATURATED_CELL,
      GRID_CELL,
      COLOR_GRID_CELL,
    ];
    const groups: Cell[][] = [];
    for (let i = 0; i < all.length; i += 4) groups.push(all.slice(i, i + 4));
    return groups;
  }
  const a = [DEFAULT_CELL, WORST_GRADIENT, ...presetsNamed(STRONGEST[theme])];
  const b = [TEXTURE_CELLS[0], SATURATED_CELL, GRID_CELL, COLOR_GRID_CELL];
  return includeB ? [a, b] : [a];
}

export function isDefault(cell: Cell): boolean {
  return cell.name === DEFAULT_CELL.name;
}

/** The canvas attribute on the shell, and for a grid-colour-only cell the inline override on `.panel-list`. */
export async function expectCanvas(page: Page, cell: Cell): Promise<void> {
  const shell = page.locator(".app-shell");
  if (cell.canvas === null) {
    await expect(shell, cell.name).not.toHaveAttribute("data-dashboard-canvas", /.+/);
    const grid = cell.appearance.gridBackground !== "transparent";
    const style = page.locator(".panel-list");
    if (grid) await expect(style, cell.name).toHaveAttribute("style", /dashboard-grid-background/);
    else await expect(style, cell.name).not.toHaveAttribute("style", /dashboard-grid-background/);
  } else {
    await expect(shell, cell.name).toHaveAttribute("data-dashboard-canvas", cell.canvas);
  }
}

export async function patchAppearance(
  page: Page,
  dashboardId: string,
  appearance: Appearance,
): Promise<void> {
  const res = await page.request.patch(`/api/dashboards/${dashboardId}`, {
    data: { appearance },
    headers: { "X-Helio-Requested-With": "1" },
  });
  expect(res.status(), await res.text()).toBe(200);
}

export async function colorOf(loc: Locator): Promise<Rgb> {
  return parseCssColor(await loc.evaluate((el) => getComputedStyle(el).color));
}

/** The resolved `--app-radius-sm` in px (a probe element: the custom property's own value is unresolved text). */
async function radiusSm(page: Page): Promise<number> {
  return page.evaluate(() => {
    const probe = document.createElement("div");
    probe.style.borderRadius = "var(--app-radius-sm)";
    document.body.appendChild(probe);
    const px = parseFloat(getComputedStyle(probe).borderTopLeftRadius);
    probe.remove();
    return px;
  });
}

/** A computed colour resolved through a probe element appended to `host` (`var(--x)` and `calc()` need a real element). */
export async function resolveColor(host: Locator, token: string): Promise<string> {
  return host.evaluate((el, t) => {
    const probe = document.createElement("div");
    probe.style.backgroundColor = `var(${t})`;
    el.parentElement!.appendChild(probe);
    const value = getComputedStyle(probe).backgroundColor;
    probe.remove();
    return value;
  }, token);
}

interface Clip {
  x: number;
  y: number;
  width: number;
  height: number;
}

function clipOf(x: number, y: number, width: number, height: number): Clip {
  return { x: Math.ceil(x), y: Math.ceil(y), width: Math.floor(width), height: Math.floor(height) };
}

/** The row's text lies in the middle; the strip beside its left edge spans the title's and body's vertical range. */
export async function emptyStateRegion(page: Page, el: Locator): Promise<Clip> {
  await el.scrollIntoViewIfNeeded();
  const box = (await el.boundingBox())!;
  const r = await radiusSm(page);
  return clipOf(box.x + r + 2, box.y + r, 10, box.height - 2 * r);
}

/** The cross-filter indicator's top padding band, above its text (its padding is `--space-2`). */
export async function crossFilterRegion(page: Page, el: Locator): Promise<Clip> {
  await el.scrollIntoViewIfNeeded();
  const box = (await el.boundingBox())!;
  const r = await radiusSm(page);
  const border = await el.evaluate((n) => parseFloat(getComputedStyle(n).borderTopWidth));
  return clipOf(box.x + r + 2, box.y + border + 2, box.width - 2 * r - 4, 4);
}

/** Right of the last chip to the row's right edge, a thin strip through the vertical middle. */
export async function chipRowRegion(row: Locator): Promise<Clip> {
  await row.scrollIntoViewIfNeeded();
  const box = (await row.boundingBox())!;
  const last = (await row.locator(".dashboard-chip").last().boundingBox())!;
  const left = last.x + last.width + 8;
  return clipOf(left, box.y + box.height / 2 - 4, box.x + box.width - 8 - left, 8);
}

/** Between the end of the fact text (its Range box, not the stretched flex element) and the refresh button. */
export async function refreshLineRegion(line: Locator): Promise<Clip> {
  await line.scrollIntoViewIfNeeded();
  const box = (await line.boundingBox())!;
  const textEnd = await line.locator(".dashboard-refresh-line__text").evaluate((el) => {
    const range = document.createRange();
    range.selectNodeContents(el);
    return range.getBoundingClientRect().right;
  });
  const button = (await line.locator(".dashboard-refresh-line__button").boundingBox())!;
  const left = textEnd + 2;
  return clipOf(left, box.y + 2, button.x - 2 - left, box.height - 4);
}

export interface RegionCheck {
  surface: string;
  cell: Cell;
  theme: Theme;
  clip: Clip;
  /** Each colour the surface paints, checked against the darkest and the lightest pixel of the region. */
  texts: Record<string, Rgb>;
  minPixels: number;
}

/** Measures one region, logs the figures (the measurement the specs and measurements.md share) and asserts them. */
export async function checkRegion(page: Page, c: RegionCheck): Promise<PatchStats> {
  const stats = await patchStats(page, c.clip);
  const lows = Object.fromEntries(
    Object.entries(c.texts).map(([k, color]) => [
      k,
      Math.min(contrast(color, stats.min), contrast(color, stats.max)).toFixed(2),
    ]),
  );
  console.log(
    `HEL2120 ${c.surface} ${c.cell.name} ${c.theme} count=${stats.count} min=${JSON.stringify(stats.min)} max=${JSON.stringify(stats.max)} spread=${stats.spread} contrast=${JSON.stringify(lows)}`,
  );
  if (SURVEY) return stats;
  const tag = `${c.surface} ${c.cell.name} ${c.theme}`;
  expect.soft(stats.count, `${tag}: region size`).toBeGreaterThanOrEqual(c.minPixels);
  for (const [part, color] of Object.entries(c.texts)) {
    for (const [end, pixel] of [
      ["darkest", stats.min],
      ["lightest", stats.max],
    ] as const) {
      expect
        .soft(contrast(color, pixel), `${tag}: ${part} vs ${end} pixel`)
        .toBeGreaterThanOrEqual(CONTRACT_RATIO);
    }
  }
  // The plate is the theme base (plus a surface's own small tint), never the window or grid colour: a flat colour that
  // happens to pass the figures above still fails here when the plate is missing.
  expect
    .soft(
      Math.max(
        MAX_DELTA(stats.min, THEME_BASE[c.theme]),
        MAX_DELTA(stats.max, THEME_BASE[c.theme]),
      ),
      `${tag}: theme base plus tint`,
    )
    .toBeLessThanOrEqual(TINT_ALLOWANCE);
  // After the fix a custom background paints one opaque plate, so the region is uniform whatever the canvas; the default
  // background keeps today's page, ink-free. A fill layer or a translucent plate fails here even when the figures pass.
  expect
    .soft(stats.spread, `${tag}: ${isDefault(c.cell) ? "ink-free page" : "uniform plate"}`)
    .toBeLessThanOrEqual(isDefault(c.cell) ? 3 : 2);
  return stats;
}

/** The default background paints no plate: no image layer, and `expectedColor` (transparent unless the surface owns a
 *  wash) as its background colour. */
export async function expectNoPlate(
  el: Locator,
  tag: string,
  expectedColor = "rgba(0, 0, 0, 0)",
): Promise<void> {
  if (SURVEY) return;
  const style = await el.evaluate((n) => {
    const cs = getComputedStyle(n);
    return { image: cs.backgroundImage, color: cs.backgroundColor };
  });
  expect.soft(style.image, `${tag}: no background image`).toBe("none");
  expect.soft(style.color, `${tag}: no plate colour`).toBe(expectedColor);
}

/** The refresh line keeps its fixed-height slot: sideways padding only, so the cards never move. */
export async function expectSlotHeight(line: Locator, tag: string): Promise<void> {
  if (SURVEY) return;
  const { actual, expected } = await line.evaluate((el) => {
    const probe = document.createElement("div");
    probe.style.height = "calc(var(--text-xs) * 1.6)";
    el.parentElement!.appendChild(probe);
    const expectedPx = probe.getBoundingClientRect().height;
    probe.remove();
    return { actual: el.getBoundingClientRect().height, expected: expectedPx };
  });
  expect
    .soft(Math.abs(actual - expected), `${tag}: slot height ${actual} vs ${expected}`)
    .toBeLessThan(0.5);
}

export async function shot(page: Page, name: string): Promise<void> {
  await page.screenshot({ path: evidencePath("HEL-2120", `${name}.png`) });
}
