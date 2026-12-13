import { render } from "@testing-library/react";
import type { LucideIcon } from "lucide-react";

import { assertLucideGrid, inkBand, svgInkBox, type InkBand } from "../../../test/svgInkBox";
import { OUTPUT_KIND_GLYPHS } from "../utils/outputKindGlyphs";
import { TYPE_ICONS, WIDE_X_GLYPHS, WIDE_Y_GLYPHS } from "./IconThumbnail";

// HEL-2098: the per-axis ink classes IconThumbnail applies (WIDE_X_GLYPHS / WIDE_Y_GLYPHS, HEL-2080) are re-derived here
// from the lucide-react that is installed, on every CI run, so an upgrade that moves a glyph's ink across a band cannot
// pass unnoticed. Ink = the rendered shapes' exact geometry grown by half the stroke width (svgInkBox).

type GlyphSource = ReadonlyMap<string, LucideIcon>;

function nameOf(icon: LucideIcon): string {
  return icon.displayName ?? "(unnamed glyph)";
}

/** Every glyph the Home icon preview can draw, derived from the two tables that feed it (never a hard-coded count). */
function drawnGlyphs(): GlyphSource {
  const glyphs = new Map<string, LucideIcon>();
  for (const icon of [...Object.values(TYPE_ICONS), ...Object.values(OUTPUT_KIND_GLYPHS)]) {
    glyphs.set(nameOf(icon), icon);
  }
  return glyphs;
}

/** Returns one message per glyph/axis whose derived class differs from the applied one, or whose ink is outside 1..23. */
function inkBandProblems(
  glyphs: GlyphSource,
  wideX: ReadonlySet<LucideIcon>,
  wideY: ReadonlySet<LucideIcon>,
): string[] {
  const problems: string[] = [];
  for (const [name, Icon] of glyphs) {
    const { container, unmount } = render(<Icon />);
    const svg = container.querySelector("svg");
    if (svg === null) throw new Error(`${name} rendered no <svg>`);
    assertLucideGrid(svg);
    const ink = svgInkBox(svg);
    unmount();
    const axes: [string, number, number, ReadonlySet<LucideIcon>][] = [
      ["x", ink.minX, ink.maxX, wideX],
      ["y", ink.minY, ink.maxY, wideY],
    ];
    for (const [axis, min, max, wideSet] of axes) {
      const derived: InkBand = inkBand(min, max);
      const range = `${min.toFixed(3)}..${max.toFixed(3)}`;
      if (derived === "unsupported") {
        problems.push(`${name} ${axis}: ink ${range} reaches outside 1..23 (unsupported)`);
        continue;
      }
      const applied: InkBand = wideSet.has(Icon) ? "wide" : "narrow";
      if (derived !== applied) {
        problems.push(
          `${name} ${axis}: ink ${range} is ${derived} but IconThumbnail applies ${applied}`,
        );
      }
    }
  }
  return problems;
}

/** A synthetic icon drawing the single path `d` with lucide's stroke width 2, on `viewBox` (lucide's 24-unit grid by default). */
function syntheticIcon(name: string, d: string, viewBox = "0 0 24 24"): LucideIcon {
  const Icon = () => (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width="24"
      height="24"
      viewBox={viewBox}
      strokeWidth="2"
    >
      <path d={d} />
    </svg>
  );
  Icon.displayName = name;
  return Icon as unknown as LucideIcon;
}

const none: ReadonlySet<LucideIcon> = new Set();

describe("Home preview glyph ink bands match the installed lucide-react (HEL-2098)", () => {
  it("derives a non-empty drawn set from the preview's own glyph tables", () => {
    const glyphs = drawnGlyphs();
    expect(glyphs.size).toBeGreaterThanOrEqual(new Set(Object.values(OUTPUT_KIND_GLYPHS)).size);
    expect(glyphs.has("ScrollText")).toBe(true);
    expect(glyphs.has("SquareDashed")).toBe(true);
  });

  it("derives exactly the applied wide-x and wide-y sets for every drawn glyph", () => {
    expect(inkBandProblems(drawnGlyphs(), WIDE_X_GLYPHS, WIDE_Y_GLYPHS)).toEqual([]);
  });

  it("fails closed when a glyph is not drawn on lucide's 24-unit grid", () => {
    const small = syntheticIcon("SmallGridGlyph", "M2 12h20", "0 0 16 16");
    expect(() => inkBandProblems(new Map([["SmallGridGlyph", small]]), none, none)).toThrow(
      /viewBox is "0 0 16 16"/,
    );
  });

  describe("fails, naming glyph, axis and ink, when the check sees a band crossing", () => {
    it("a glyph removed from WIDE_X_GLYPHS while its ink is still wide", () => {
      const withoutScrollText = new Set(
        [...WIDE_X_GLYPHS].filter((i) => nameOf(i) !== "ScrollText"),
      );
      const problems = inkBandProblems(drawnGlyphs(), withoutScrollText, WIDE_Y_GLYPHS);
      expect(problems).toHaveLength(1);
      expect(problems[0]).toBe(
        "ScrollText x: ink 1.000..23.000 is wide but IconThumbnail applies narrow",
      );
    });

    it("a narrow glyph whose ink moves out to x = 1 (narrow -> wide)", () => {
      // geometry 2..22 plus the 1-unit half stroke is ink 1..23 on x; y 11..13 stays narrow
      const reaching = syntheticIcon("ReachingGlyph", "M2 12h20");
      expect(inkBandProblems(new Map([["ReachingGlyph", reaching]]), none, none)).toEqual([
        "ReachingGlyph x: ink 1.000..23.000 is wide but IconThumbnail applies narrow",
      ]);
    });

    it("a wide glyph whose ink shrinks back inside 2..22 (wide -> narrow)", () => {
      const shrunk = syntheticIcon("ShrunkGlyph", "M4 4h16v16H4z");
      const problems = inkBandProblems(
        new Map([["ShrunkGlyph", shrunk]]),
        new Set([shrunk]),
        new Set([shrunk]),
      );
      expect(problems).toEqual([
        "ShrunkGlyph x: ink 3.000..21.000 is narrow but IconThumbnail applies wide",
        "ShrunkGlyph y: ink 3.000..21.000 is narrow but IconThumbnail applies wide",
      ]);
    });

    it("a glyph whose ink reaches outside 1..23 on one axis", () => {
      const spilling = syntheticIcon("SpillingGlyph", "M0.5 12h23");
      const problems = inkBandProblems(
        new Map([["SpillingGlyph", spilling]]),
        new Set([spilling]),
        none,
      );
      expect(problems).toEqual([
        "SpillingGlyph x: ink -0.500..24.500 reaches outside 1..23 (unsupported)",
      ]);
    });
  });
});
