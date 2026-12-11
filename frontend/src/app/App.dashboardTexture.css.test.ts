import { readFileSync } from "node:fs";
import { join } from "node:path";

import { TEXTURE_MAX_OPACITY } from "../theme/dashboardCanvas";

// HEL-2029 (final gate round 1): the texture tiles. The paper tile once showed a seam every 240 px because its filter used the
// default filter region (120% of the tile), so the noise stitched at 288 px and was cropped at 240. The region must be the
// tile itself. The model's maxima are the light theme's, and the dark theme paints both textures fainter (a subtle texture).

const css = readFileSync(join(__dirname, "App.dashboardCanvas.css"), "utf8");

function tileOpacity(texture: "grain" | "paper", theme: "light" | "dark"): number {
  const prefix = theme === "light" ? ':root\\[data-theme="light"\\] ' : "";
  const rule = new RegExp(
    `(?:^|\\n)${prefix}\\.app-shell\\[data-dashboard-texture="${texture}"\\][^{]*\\{([^}]*)\\}`,
  ).exec(css);
  if (rule === null) throw new Error(`no ${theme} ${texture} tile rule`);
  const opacity = /opacity='([0-9.]+)'/.exec(rule[1]);
  if (opacity === null) throw new Error(`no opacity in the ${theme} ${texture} tile`);
  return Number(opacity[1]);
}

describe("dashboard texture tiles", () => {
  it("paper's filter covers exactly its tile, so the tile repeats without a seam", () => {
    const filters = css.match(/filter id='p'[^%]*(?:%[0-9A-F]{2}[^%]*)*?%3E/g) ?? [];
    expect(filters.length).toBeGreaterThanOrEqual(2);
    for (const filter of filters) {
      expect(filter).toContain("x='0' y='0' width='100%25' height='100%25'");
    }
  });

  it("the light opacities are the modelled maxima", () => {
    expect(tileOpacity("grain", "light")).toBe(TEXTURE_MAX_OPACITY.grain);
    expect(tileOpacity("paper", "light")).toBe(TEXTURE_MAX_OPACITY.paper);
  });

  it("the dark theme paints paper no louder than grain's dark tile (subtle, not brushed metal)", () => {
    expect(tileOpacity("paper", "dark")).toBeLessThanOrEqual(tileOpacity("grain", "dark"));
    expect(tileOpacity("paper", "dark")).toBeLessThan(TEXTURE_MAX_OPACITY.paper);
  });
});
