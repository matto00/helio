/**
 * HEL-2116: the glyph ink model (svgInkBox: exact geometry grown by half the stroke width) is exact only for round line
 * caps and round line joins. A butt/square cap or a miter/bevel join reaches a different distance from the geometry, so
 * the measurement would be wrong and still pass. This precondition refuses any shape whose effective cap or join is not
 * "round", the way assertLucideGrid refuses a foreign grid.
 *
 * Effective value per direct child shape: the child's own attribute, else the <svg>'s, else absent. Absent means the SVG
 * initial value (butt / miter), which is not round; so do `inherit` and every other keyword. CSS is not parsed, so a
 * `style` attribute naming a cap or join, and any `vector-effect` (lucide's nonScalingStroke emits one per child, and it
 * breaks the "half the stroke in grid units" model), fail closed.
 */

const ATTRIBUTES = ["stroke-linecap", "stroke-linejoin"] as const;

function describeElement(el: Element): string {
  return el.localName === "svg" ? "svg" : `<${el.localName}>`;
}

function assertNoStyleOrVectorEffect(el: Element): void {
  if (el.hasAttribute("vector-effect")) {
    throw new Error(
      `${describeElement(el)} has a vector-effect ("${el.getAttribute("vector-effect")}"), which breaks the ink measurement's stroke width in grid units`,
    );
  }
  const style = el.getAttribute("style");
  if (style === null) return;
  for (const attribute of ATTRIBUTES) {
    if (style.includes(attribute)) {
      throw new Error(
        `${describeElement(el)} has a style attribute that mentions ${attribute}, which the ink measurement does not parse (it needs round)`,
      );
    }
  }
}

export function assertRoundStrokes(svg: Element): void {
  assertNoStyleOrVectorEffect(svg);
  for (const child of Array.from(svg.children)) {
    assertNoStyleOrVectorEffect(child);
    for (const attribute of ATTRIBUTES) {
      const own = child.getAttribute(attribute);
      const effective = own ?? svg.getAttribute(attribute);
      if (effective === null || effective.trim() !== "round") {
        const owner = own !== null ? describeElement(child) : describeElement(svg);
        throw new Error(
          `${owner} ${attribute} is ${effective === null ? "(absent)" : `"${effective}"`} on ${describeElement(child)}, but the ink measurement needs "round"`,
        );
      }
    }
  }
}
