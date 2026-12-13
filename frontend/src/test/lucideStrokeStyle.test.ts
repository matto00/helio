import { assertRoundStrokes } from "./lucideStrokeStyle";

// HEL-2116: the ink model (geometry + half the stroke) is exact only for round caps and joins, so the helper refuses
// any shape whose effective cap or join is not "round" (a shape's own attribute beats the <svg>'s; absent is not round).

function svgOf(rootAttrs: string, children: string): Element {
  const host = document.createElement("div");
  host.innerHTML = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" ${rootAttrs}>${children}</svg>`;
  return host.querySelector("svg") as Element;
}

const ROUND = 'stroke-linecap="round" stroke-linejoin="round"';

describe("assertRoundStrokes", () => {
  it("passes when the <svg> is round and no shape overrides it", () => {
    expect(() =>
      assertRoundStrokes(svgOf(ROUND, '<path d="M4 12h16"/><circle r="2"/>')),
    ).not.toThrow();
  });

  it("passes when every shape sets round itself and the <svg> sets neither", () => {
    const shape = '<path d="M4 12h16" stroke-linecap="round" stroke-linejoin="round"/>';
    expect(() => assertRoundStrokes(svgOf("", shape))).not.toThrow();
  });

  it("passes when a shape re-states round over a round <svg>", () => {
    const shape = '<path d="M4 12h16" stroke-linecap=" round "/>';
    expect(() => assertRoundStrokes(svgOf(ROUND, shape))).not.toThrow();
  });

  it.each(["butt", "square", "inherit"])("refuses a root stroke-linecap of %s", (value) => {
    const svg = svgOf(`stroke-linecap="${value}" stroke-linejoin="round"`, '<path d="M4 12h16"/>');
    expect(() => assertRoundStrokes(svg)).toThrow(new RegExp(`stroke-linecap is "${value}"`));
  });

  it.each(["miter", "miter-clip", "arcs", "bevel", "inherit"])(
    "refuses a root stroke-linejoin of %s",
    (value) => {
      const svg = svgOf(
        `stroke-linecap="round" stroke-linejoin="${value}"`,
        '<path d="M4 12h16"/>',
      );
      expect(() => assertRoundStrokes(svg)).toThrow(/stroke-linejoin/);
    },
  );

  it("refuses a shape that overrides a round <svg> cap", () => {
    const svg = svgOf(ROUND, '<path d="M4 12h16"/><path d="M4 4h16" stroke-linecap="square"/>');
    expect(() => assertRoundStrokes(svg)).toThrow(/<path> stroke-linecap is "square"/);
  });

  it("refuses a shape that overrides a round <svg> join", () => {
    const svg = svgOf(ROUND, '<rect width="4" height="4" stroke-linejoin="bevel"/>');
    expect(() => assertRoundStrokes(svg)).toThrow(/<rect> stroke-linejoin is "bevel"/);
  });

  it("refuses a missing cap or join, naming the attribute and that it is absent", () => {
    expect(() =>
      assertRoundStrokes(svgOf('stroke-linejoin="round"', '<path d="M4 12h16"/>')),
    ).toThrow(/stroke-linecap is \(absent\)/);
    expect(() =>
      assertRoundStrokes(svgOf('stroke-linecap="round"', '<path d="M4 12h16"/>')),
    ).toThrow(/stroke-linejoin is \(absent\)/);
  });

  it("refuses a style attribute that mentions a cap or join, on the <svg> or a shape", () => {
    expect(() =>
      assertRoundStrokes(svgOf(`${ROUND} style="stroke-linecap: butt"`, '<path d="M4 12h16"/>')),
    ).toThrow(/style.*stroke-linecap/);
    expect(() =>
      assertRoundStrokes(svgOf(ROUND, '<path d="M4 12h16" style="stroke-linejoin:miter"/>')),
    ).toThrow(/style.*stroke-linejoin/);
  });

  it("ignores a style attribute that never mentions a cap or join", () => {
    expect(() =>
      assertRoundStrokes(svgOf(`${ROUND} style="color: red"`, '<path d="M4 12h16"/>')),
    ).not.toThrow();
  });

  it("refuses a vector-effect on the <svg> or a shape (it breaks the grid-unit stroke model)", () => {
    expect(() =>
      assertRoundStrokes(
        svgOf(`${ROUND} vector-effect="non-scaling-stroke"`, '<path d="M4 12h16"/>'),
      ),
    ).toThrow(/vector-effect/);
    expect(() =>
      assertRoundStrokes(svgOf(ROUND, '<path d="M4 12h16" vector-effect="non-scaling-stroke"/>')),
    ).toThrow(/<path> has a vector-effect/);
  });
});
