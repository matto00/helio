import { render } from "@testing-library/react";
import type { LucideIcon } from "lucide-react";

import { assertRoundStrokes } from "../../../test/lucideStrokeStyle";
import {
  assertLucideGrid,
  inkBand,
  svgInkBox,
  type Box,
  type InkBand,
} from "../../../test/svgInkBox";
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

/** The glyph's ink box; every refusal the helpers raise on the way is rethrown naming the glyph (HEL-2116). */
function measuredInk(name: string, svg: Element): Box {
  try {
    assertLucideGrid(svg);
    assertRoundStrokes(svg);
    return svgInkBox(svg);
  } catch (error) {
    const reason = error instanceof Error ? error.message : String(error);
    throw new Error(`${name}: ${reason}`, { cause: error });
  }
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
    const ink = measuredInk(name, svg);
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

interface SyntheticOptions {
  viewBox?: string;
  /** The `<svg>`'s stroke-linecap / stroke-linejoin; lucide's own value is "round", `null` leaves the attribute off. */
  svgCap?: string | null;
  svgJoin?: string | null;
  /** Extra attributes on the single `<path>` (a per-shape override). */
  pathProps?: Record<string, string>;
}

/** A synthetic icon drawing the single path `d` with lucide's stroke width 2 and round caps/joins on the `<svg>`. */
function syntheticIcon(name: string, d: string, options: SyntheticOptions = {}): LucideIcon {
  const { viewBox = "0 0 24 24", svgCap = "round", svgJoin = "round", pathProps = {} } = options;
  const Icon = () => (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width="24"
      height="24"
      viewBox={viewBox}
      strokeWidth="2"
      strokeLinecap={(svgCap ?? undefined) as "round" | undefined}
      strokeLinejoin={(svgJoin ?? undefined) as "round" | undefined}
    >
      <path d={d} {...pathProps} />
    </svg>
  );
  Icon.displayName = name;
  return Icon as unknown as LucideIcon;
}

/** The message the guard throws for one synthetic glyph (the test fails if it does not throw). */
function guardMessage(icon: LucideIcon): string {
  try {
    inkBandProblems(new Map([[nameOf(icon), icon]]), none, none);
  } catch (error) {
    return (error as Error).message;
  }
  throw new Error(`${nameOf(icon)} did not fail the guard`);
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
    const small = syntheticIcon("SmallGridGlyph", "M2 12h20", { viewBox: "0 0 16 16" });
    expect(() => inkBandProblems(new Map([["SmallGridGlyph", small]]), none, none)).toThrow(
      /viewBox is "0 0 16 16"/,
    );
  });

  describe("every refusal names the glyph (HEL-2116)", () => {
    it("a grid refusal names the glyph and the viewBox", () => {
      const message = guardMessage(
        syntheticIcon("SmallGridGlyph", "M2 12h20", { viewBox: "0 0 16 16" }),
      );
      expect(message).toContain("SmallGridGlyph");
      expect(message).toContain("viewBox");
    });

    it("a per-shape stroke-width refusal names the glyph and the attribute", () => {
      const message = guardMessage(
        syntheticIcon("OwnWidthGlyph", "M2 12h20", { pathProps: { strokeWidth: "3" } }),
      );
      expect(message).toContain("OwnWidthGlyph");
      expect(message).toContain("stroke-width");
    });
  });

  describe("fails closed when caps or joins are not round (HEL-2116)", () => {
    it("a root stroke-linecap of butt names the glyph and stroke-linecap", () => {
      const message = guardMessage(syntheticIcon("ButtGlyph", "M4 12h16", { svgCap: "butt" }));
      expect(message).toContain("ButtGlyph");
      expect(message).toContain("stroke-linecap");
    });

    it("a root stroke-linejoin of miter names the glyph and stroke-linejoin", () => {
      const message = guardMessage(syntheticIcon("MiterGlyph", "M4 12h16", { svgJoin: "miter" }));
      expect(message).toContain("MiterGlyph");
      expect(message).toContain("stroke-linejoin");
    });

    it("a shape overriding the round root cap with square names the glyph and stroke-linecap", () => {
      const message = guardMessage(
        syntheticIcon("SquareCapGlyph", "M4 12h16", { pathProps: { strokeLinecap: "square" } }),
      );
      expect(message).toContain("SquareCapGlyph");
      expect(message).toContain("stroke-linecap");
    });

    it("a shape overriding the round root join with bevel names the glyph and stroke-linejoin", () => {
      const message = guardMessage(
        syntheticIcon("BevelGlyph", "M4 12h16", { pathProps: { strokeLinejoin: "bevel" } }),
      );
      expect(message).toContain("BevelGlyph");
      expect(message).toContain("stroke-linejoin");
    });

    it("caps and joins absent everywhere are not round (the SVG initial values are butt and miter)", () => {
      const noCap = guardMessage(syntheticIcon("BareCapGlyph", "M4 12h16", { svgCap: null }));
      expect(noCap).toContain("BareCapGlyph");
      expect(noCap).toContain("stroke-linecap");
      const noJoin = guardMessage(syntheticIcon("BareJoinGlyph", "M4 12h16", { svgJoin: null }));
      expect(noJoin).toContain("BareJoinGlyph");
      expect(noJoin).toContain("stroke-linejoin");
    });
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
