import {
  assertLucideGrid,
  inkBand,
  INK_EPS,
  pathBox,
  shapeBox,
  svgGeometryBox,
  svgInkBox,
} from "./svgInkBox";

const NS = "http://www.w3.org/2000/svg";

function el(tag: string, attrs: Record<string, string>): Element {
  const node = document.createElementNS(NS, tag);
  for (const [k, v] of Object.entries(attrs)) node.setAttribute(k, v);
  return node;
}

function svgOf(attrs: Record<string, string>, children: Element[]): Element {
  const svg = el("svg", attrs);
  for (const child of children) svg.appendChild(child);
  return svg;
}

function expectBox(
  box: { minX: number; maxX: number; minY: number; maxY: number },
  expected: [number, number, number, number],
  digits = 6,
) {
  expect(box.minX).toBeCloseTo(expected[0], digits);
  expect(box.maxX).toBeCloseTo(expected[1], digits);
  expect(box.minY).toBeCloseTo(expected[2], digits);
  expect(box.maxY).toBeCloseTo(expected[3], digits);
}

describe("pathBox lines", () => {
  it("measures absolute M and L", () => {
    expectBox(pathBox("M2 3L10 8"), [2, 10, 3, 8]);
  });

  it("measures relative m and l", () => {
    expectBox(pathBox("m2 3l8 5"), [2, 10, 3, 8]);
  });

  it("measures H, V, h and v", () => {
    expectBox(pathBox("M1 1H5V7"), [1, 5, 1, 7]);
    expectBox(pathBox("M1 1h4v6"), [1, 5, 1, 7]);
  });

  it("closes a subpath with z back to its start", () => {
    expectBox(pathBox("M1 1h4v4z"), [1, 5, 1, 5]);
    // after z the current point is the subpath start, so a relative move is taken from there
    expectBox(pathBox("M1 1h4v4zm-1 -3h1"), [0, 5, -2, 5]);
  });

  it("treats extra coordinate pairs after M as implicit lineto", () => {
    expectBox(pathBox("M0 0 10 0 10 10"), [0, 10, 0, 10]);
    expectBox(pathBox("m0 0 10 0 0 10"), [0, 10, 0, 10]);
    expectBox(pathBox("M0 0l1 1 2 2"), [0, 3, 0, 3]);
  });

  it("reads lucide's packed numbers: consecutive decimals, a sign as separator", () => {
    // `1.704.706` is the two numbers 1.704 and .706
    expectBox(pathBox("M0 0l1.704.706"), [0, 1.704, 0, 0.706]);
    // `0-4` is 0 and -4
    expectBox(pathBox("M5 5l0-4"), [5, 5, 1, 5]);
    expectBox(pathBox("M5 5h-1.5-2"), [1.5, 5, 5, 5]);
  });

  it("reads exponent numbers", () => {
    expectBox(pathBox("M0 0L1e1 2.5e-1"), [0, 10, 0, 0.25]);
  });
});

describe("pathBox curves", () => {
  it("finds the cubic extremum between its end points", () => {
    // y(t) = 30 t (1 - t): peak 7.5 at t = 0.5, though both end points have y = 0
    expectBox(pathBox("M0 0C0 10 10 10 10 0"), [0, 10, 0, 7.5]);
    expectBox(pathBox("M0 0c0 10 10 10 10 0"), [0, 10, 0, 7.5]);
  });

  it("mirrors the previous control point for S and s", () => {
    // second segment's first control point is (10,-10); its y(t) = -30 t (1 - t): trough -7.5
    expectBox(pathBox("M0 0C0 10 10 10 10 0S20 -10 20 0"), [0, 20, -7.5, 7.5]);
    expectBox(pathBox("M0 0C0 10 10 10 10 0s10 -10 10 0"), [0, 20, -7.5, 7.5]);
  });

  it("uses the current point as the control point for S after a non-curve", () => {
    // control point 1 = (0,0): y(t) = 3(1-t) t^2 * 6 + t^3 * 0 ... peak at t = 2/3 = 4/9 * 6 = 2.6667? y stays within 0..6
    const box = pathBox("M0 0S5 6 10 0");
    expect(box.minX).toBeCloseTo(0, 6);
    expect(box.maxX).toBeCloseTo(10, 6);
    expect(box.minY).toBeCloseTo(0, 6);
    // y(t) = 3(1-t)t^2 * 6 (cp2 = (5,6)); max at t = 2/3: 3 * (1/3) * (4/9) * 6 = 8/3
    expect(box.maxY).toBeCloseTo(8 / 3, 6);
  });

  it("finds the quadratic extremum", () => {
    // y(t) = 2 (1 - t) t * 10: peak 5 at t = 0.5
    expectBox(pathBox("M0 0Q5 10 10 0"), [0, 10, 0, 5]);
    expectBox(pathBox("M0 0q5 10 10 0"), [0, 10, 0, 5]);
  });

  it("mirrors the previous control point for T and t", () => {
    expectBox(pathBox("M0 0Q5 10 10 0T20 0"), [0, 20, -5, 5]);
    expectBox(pathBox("M0 0Q5 10 10 0t10 0"), [0, 20, -5, 5]);
  });
});

describe("pathBox arcs", () => {
  it("finds the extreme of a semicircle lying between its end points", () => {
    // centre (5,0), r 5: sweep 1 goes over the top of the screen (y down)
    expectBox(pathBox("M0 0A5 5 0 0 1 10 0"), [0, 10, -5, 0]);
    expectBox(pathBox("M0 0A5 5 0 0 0 10 0"), [0, 10, 0, 5]);
    expectBox(pathBox("M0 0a5 5 0 0 1 10 0"), [0, 10, -5, 0]);
  });

  it("scales the radii up when they cannot span the chord", () => {
    expectBox(pathBox("M0 0A1 1 0 0 1 10 0"), [0, 10, -5, 0]);
    expectBox(pathBox("M0 0a1 1 0 0 1 10 0"), [0, 10, -5, 0]);
  });

  it("measures a large arc, which includes extremes of both axes", () => {
    // centre (5,0), r 5, from angle 180 to 450 degrees: reaches x = 10 and y = -5
    expectBox(pathBox("M0 0A5 5 0 1 1 5 5"), [0, 10, -5, 5]);
  });

  it("measures a small arc that reaches only one axis extreme", () => {
    // centre (0,5), r 5, from (0,0) to (5,5): the quarter circle's box is its two end points
    expectBox(pathBox("M0 0A5 5 0 0 1 5 5"), [0, 5, 0, 5]);
  });

  it("measures a sparkle-style arc whose extreme lies between a chord shorter than its diameter", () => {
    // r 1, chord 1.966: centre y = 2.814 + sqrt(1 - 0.983^2), top = centre - 1 = 1.9976
    const box = pathBox("M11.017 2.814a1 1 0 0 1 1.966 0");
    expect(box.minX).toBeCloseTo(11.017, 6);
    expect(box.maxX).toBeCloseTo(12.983, 6);
    expect(box.minY).toBeCloseTo(1.9976, 3);
    expect(box.maxY).toBeCloseTo(2.814, 6);
  });

  it("rotates an elliptical arc by x-axis-rotation", () => {
    // a rotated ellipse's box is bounded by its rotated extremes: a half ellipse 4 x 2 turned 90 degrees
    const upright = pathBox("M0 0A4 2 0 0 1 8 0");
    expectBox(upright, [0, 8, -2, 0]);
    // semi-axis 4 now runs along y, 2 along x; the centre works out to (-sqrt(3), 2) and the short arc bulges
    // right to x = 2 - sqrt(3), at its midpoint between the end points
    expectBox(pathBox("M0 0A4 2 90 0 1 0 4"), [0, 2 - Math.sqrt(3), 0, 4]);
  });

  it("reads packed arc flags the same as spaced ones", () => {
    const spaced = pathBox("M0 0a1 1 0 0 1 1 0");
    const packed = pathBox("M0 0a1 1 0 011 0");
    // r 1 over a chord of 1: centre y = sqrt(0.75), so the top of the small arc is sqrt(0.75) - 1 above the chord
    const top = Math.sqrt(0.75) - 1;
    expectBox(spaced, [0, 1, top, 0]);
    expectBox(packed, [0, 1, top, 0]);
    expectBox(pathBox("M0 0a1 1 0 01 1 0"), [0, 1, top, 0]);
  });

  it("reads a lucide-style relative arc with packed numbers", () => {
    // from the lucide icon data: `a2.4 2.4 0 0 1 1.704.706`
    const box = pathBox("M10 10a2.4 2.4 0 0 1 1.704.706");
    expect(box.minX).toBeCloseTo(10, 6);
    expect(box.maxX).toBeCloseTo(11.704, 6);
    expect(box.maxY).toBeCloseTo(10.706, 6);
  });

  it("treats a zero-radius arc as a straight line", () => {
    expectBox(pathBox("M0 0A0 0 0 0 1 10 5"), [0, 10, 0, 5]);
  });
});

describe("pathBox fails closed", () => {
  it("throws on an unknown path command", () => {
    expect(() => pathBox("M0 0X5 5")).toThrow(/unknown path command "X"/);
  });

  it("throws when a command lacks coordinates", () => {
    expect(() => pathBox("M0 0L1")).toThrow(/L/);
  });

  it("throws on a path that does not start with a move", () => {
    expect(() => pathBox("L1 1")).toThrow(/start with M/);
  });

  it("throws on an unparseable number", () => {
    expect(() => pathBox("M0 0L1 abc")).toThrow();
  });

  it("throws on an empty path", () => {
    expect(() => pathBox("")).toThrow();
  });
});

describe("shapeBox", () => {
  it("measures circle, ellipse, rect, line, polyline and polygon", () => {
    expectBox(shapeBox(el("circle", { cx: "12", cy: "12", r: "3" })), [9, 15, 9, 15]);
    expectBox(shapeBox(el("ellipse", { cx: "10", cy: "5", rx: "4", ry: "2" })), [6, 14, 3, 7]);
    // rx / ry round the corners and never change the box
    expectBox(
      shapeBox(el("rect", { x: "3", y: "4", width: "10", height: "6", rx: "2" })),
      [3, 13, 4, 10],
    );
    expectBox(shapeBox(el("line", { x1: "9", y1: "2", x2: "3", y2: "8" })), [3, 9, 2, 8]);
    expectBox(shapeBox(el("polyline", { points: "1,2 5,9 3,4" })), [1, 5, 2, 9]);
    expectBox(shapeBox(el("polygon", { points: "1 2 5 9 3 4" })), [1, 5, 2, 9]);
  });

  it("defaults an absent rect x, y, or circle centre to 0", () => {
    expectBox(shapeBox(el("rect", { width: "4", height: "2" })), [0, 4, 0, 2]);
    expectBox(shapeBox(el("circle", { r: "2" })), [-2, 2, -2, 2]);
  });

  it("measures a path element through its d attribute", () => {
    expectBox(shapeBox(el("path", { d: "M2 3L10 8" })), [2, 10, 3, 8]);
  });

  it("throws on an unknown element, a transform and a missing attribute", () => {
    expect(() => shapeBox(el("text", {}))).toThrow(/unsupported SVG element <text>/);
    expect(() => shapeBox(el("path", { d: "M0 0h1", transform: "rotate(10)" }))).toThrow(
      /transform/,
    );
    expect(() => shapeBox(el("circle", { cx: "1", cy: "1" }))).toThrow(/r/);
    expect(() => shapeBox(el("polyline", { points: "1,2 3" }))).toThrow(/points/);
    expect(() => shapeBox(el("rect", { width: "x", height: "2" }))).toThrow();
  });
});

describe("svgGeometryBox and svgInkBox", () => {
  const svg = svgOf({ "stroke-width": "2" }, [
    el("path", { d: "M3 5h10" }),
    el("circle", { cx: "20", cy: "12", r: "2" }),
  ]);

  it("unions every child's geometry", () => {
    expectBox(svgGeometryBox(svg), [3, 22, 5, 14]);
  });

  it("grows the geometry by half the rendered stroke width per side", () => {
    expectBox(svgInkBox(svg), [2, 23, 4, 15]);
    const thin = svgOf({ "stroke-width": "1" }, [el("path", { d: "M3 5h10" })]);
    expectBox(svgInkBox(thin), [2.5, 13.5, 4.5, 5.5]);
  });

  it("takes the SVG default stroke width of 1 when the attribute is absent", () => {
    expectBox(svgInkBox(svgOf({}, [el("path", { d: "M3 5h10" })])), [2.5, 13.5, 4.5, 5.5]);
  });

  it("throws on an svg with nothing to measure or a bad stroke width", () => {
    expect(() => svgInkBox(svgOf({ "stroke-width": "2" }, []))).toThrow(/no shapes/);
    expect(() =>
      svgInkBox(svgOf({ "stroke-width": "wide" }, [el("path", { d: "M0 0h1" })])),
    ).toThrow(/stroke-width/);
  });

  it("throws when a child shape carries its own stroke-width, which the svg-level measure would ignore", () => {
    const own = svgOf({ "stroke-width": "2" }, [el("path", { d: "M3 5h10", "stroke-width": "1" })]);
    expect(() => svgInkBox(own)).toThrow(/<path> has its own stroke-width/);
    const same = svgOf({ "stroke-width": "2" }, [
      el("path", { d: "M3 5h10", "stroke-width": "2" }),
    ]);
    expect(() => svgInkBox(same)).toThrow(/<path> has its own stroke-width/);
  });
});

describe("assertLucideGrid", () => {
  it("accepts lucide's 24-unit grid", () => {
    const grid = svgOf({ viewBox: "0 0 24 24", width: "24", height: "24" }, []);
    expect(() => assertLucideGrid(grid)).not.toThrow();
  });

  it("throws, naming the attribute, on another viewBox, width or height, or a missing one", () => {
    const bad = (attrs: Record<string, string>) => assertLucideGrid(svgOf(attrs, []));
    const ok = { viewBox: "0 0 24 24", width: "24", height: "24" };
    expect(() => bad({ ...ok, viewBox: "0 0 16 16" })).toThrow(/viewBox is "0 0 16 16"/);
    expect(() => bad({ width: "24", height: "24" })).toThrow(/viewBox is "\(missing\)"/);
    expect(() => bad({ ...ok, width: "16" })).toThrow(/width is "16"/);
    expect(() => bad({ ...ok, height: "32" })).toThrow(/height is "32"/);
  });
});

describe("inkBand", () => {
  it("is narrow within 2..22", () => {
    expect(inkBand(2, 22)).toBe("narrow");
    expect(inkBand(3, 21)).toBe("narrow");
    expect(inkBand(11, 13)).toBe("narrow");
  });

  it("is wide when it reaches past 2..22 but stays within 1..23", () => {
    expect(inkBand(1, 23)).toBe("wide");
    expect(inkBand(1, 22)).toBe("wide");
    expect(inkBand(2, 23)).toBe("wide");
    expect(inkBand(1.5, 22.5)).toBe("wide");
  });

  it("is unsupported when it reaches outside 1..23", () => {
    expect(inkBand(0.5, 23)).toBe("unsupported");
    expect(inkBand(1, 23.5)).toBe("unsupported");
    expect(inkBand(0, 24)).toBe("unsupported");
  });

  it("absorbs float noise of INK_EPS at each band edge and no more", () => {
    expect(INK_EPS).toBeGreaterThan(0);
    expect(INK_EPS).toBeLessThanOrEqual(0.05);
    expect(inkBand(2 - INK_EPS / 2, 22 + INK_EPS / 2)).toBe("narrow");
    expect(inkBand(2 - INK_EPS * 2, 22)).toBe("wide");
    expect(inkBand(1 - INK_EPS / 2, 23 + INK_EPS / 2)).toBe("wide");
    expect(inkBand(1 - INK_EPS * 2, 23)).toBe("unsupported");
    expect(inkBand(1, 23 + INK_EPS * 2)).toBe("unsupported");
  });
});
