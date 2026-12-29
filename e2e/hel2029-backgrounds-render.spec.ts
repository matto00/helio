import { expect, test } from "@playwright/test";
import { CONTRACT_RATIO } from "../frontend/src/theme/contrastFloor";
import { evidencePath } from "./support/evidencePath";
import { NIGHTLY } from "./support/nightly";
import {
  BODY_TEXT,
  MAX_DELTA,
  THEME_BASE,
  cardPatch,
  contrast,
  hexToRgb,
  loginFor,
  mix,
  openBoard,
  parseCssColor,
  seedBoard,
  type Appearance,
} from "./support/hel2029-backgrounds";

// HEL-2029 -- each dashboard background kind, rendered, in both themes at 1280 and 390 px: the canvas attribute, the
// scrim exactly when the canvas is strong (design.md D4), the pixel inside a panel next to its text against the modelled
// composite (flat colours, within 3 levels per channel) or body-text contrast >= 4.5 (gradient, texture), and a
// screenshot as evidence.

test.setTimeout(120_000);

const GRID_BASE = { light: hexToRgb("#fdfcfa"), dark: hexToRgb("#191715") } as const;

interface Case {
  name: string;
  appearance: Appearance;
  canvas: "color" | "gradient" | "texture";
  /** The flat grid colour (hex) the backdrop is tinted from, for the modelled composite. */
  flatGrid?: string;
  strong: { light: boolean; dark: boolean };
}

const CASES: Case[] = [
  {
    name: "flat-twilight",
    appearance: { background: "#20232f", gridBackground: "#263040" },
    canvas: "color",
    flatGrid: "#263040",
    strong: { light: true, dark: false },
  },
  {
    name: "flat-paper",
    appearance: { background: "#e7e2d8", gridBackground: "#f2eee5" },
    canvas: "color",
    flatGrid: "#f2eee5",
    strong: { light: false, dark: true },
  },
  {
    name: "gradient-dawn",
    appearance: {
      background: "transparent",
      gridBackground: "transparent",
      canvas: { kind: "gradient", stops: ["#fde8d8", "#f7d9e6"], direction: "to-bottom-right" },
    },
    canvas: "gradient",
    strong: { light: false, dark: true },
  },
  {
    name: "gradient-dusk",
    appearance: {
      background: "transparent",
      gridBackground: "transparent",
      canvas: { kind: "gradient", stops: ["#232a45", "#3a2a4a"], direction: "to-bottom" },
    },
    canvas: "gradient",
    strong: { light: true, dark: false },
  },
  {
    name: "texture-grain",
    appearance: {
      background: "transparent",
      gridBackground: "transparent",
      canvas: { kind: "texture", texture: "grain" },
    },
    canvas: "texture",
    strong: { light: false, dark: false },
  },
  {
    name: "texture-paper",
    appearance: {
      background: "transparent",
      gridBackground: "transparent",
      canvas: { kind: "texture", texture: "paper" },
    },
    canvas: "texture",
    strong: { light: false, dark: false },
  },
];

for (const c of CASES) {
  for (const theme of ["light", "dark"] as const) {
    for (const width of [1280, 390]) {
      // At 390 px one case per theme stays on pull requests (HEL-2299): a scrimmed flat preset in light, an
      // unscrimmed texture in dark. The nightly run holds the others.
      const phoneCase = theme === "light" ? "flat-twilight" : "texture-grain";
      if ((width !== 390 || c.name === phoneCase) === NIGHTLY) continue;
      test(
        `${c.name} ${theme} ${width}px: canvas, scrim only when strong, readable pixels`,
        {
          tag: "@nightly",
        },
        async ({ page, request }) => {
          await loginFor(page, request, `${c.name}-${theme}-${width}`);
          const board = await seedBoard(request, c.appearance, `${c.name}-${theme}-${width}`);
          await openBoard(page, theme, width, board.dashboardId);

          const shell = page.locator(".app-shell");
          await expect(shell).toHaveAttribute("data-dashboard-canvas", c.canvas);
          const strong = c.strong[theme];
          if (strong) await expect(shell).toHaveAttribute("data-dashboard-scrim", "");
          else await expect(shell).not.toHaveAttribute("data-dashboard-scrim", /.*/);

          const card = page.locator(".panel-grid-card").first();
          const image = await card.evaluate((el) => getComputedStyle(el).backgroundImage);
          if (strong) expect(image, "scrim layer on the card").not.toBe("none");
          else expect(image, "no scrim layer on the card").toBe("none");

          const patch = await cardPatch(page, card);
          if (c.flatGrid !== undefined) {
            const backdrop = mix(GRID_BASE[theme], hexToRgb(c.flatGrid), 0.62);
            const expected = strong ? mix(backdrop, THEME_BASE[theme], 0.82) : backdrop;
            expect(
              MAX_DELTA(patch, expected),
              `pixel ${patch} vs modelled ${expected}`,
            ).toBeLessThanOrEqual(3);
          }
          const ink = await card.evaluate((el) => {
            const body = el.querySelector(".markdown-panel, .panel-content") ?? el;
            return getComputedStyle(body).color;
          });
          const textRgb = parseCssColor(ink);
          expect(
            contrast(textRgb, patch),
            `body text ${textRgb} on ${patch}`,
          ).toBeGreaterThanOrEqual(CONTRACT_RATIO);
          expect(contrast(BODY_TEXT[theme], patch)).toBeGreaterThanOrEqual(CONTRACT_RATIO);

          await page.screenshot({
            path: evidencePath("HEL-2029", `render-${c.name}-${theme}-${width}.png`),
          });
        },
      );
    }
  }
}
