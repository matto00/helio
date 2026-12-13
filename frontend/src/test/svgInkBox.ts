// Test-only: the exact geometric box of the SVG shapes lucide emits (path, circle, ellipse, rect, line, polyline,
// polygon), and the "ink" box (geometry grown by half the stroke width). jsdom has no getBBox, so the guard in
// `IconThumbnail.inkBands.test.tsx` (HEL-2098) measures with this. It fails closed: an element, path command, transform
// or number it cannot measure throws, naming it, so a lucide shape change the helper cannot read fails CI loudly.

export interface Box {
  minX: number;
  maxX: number;
  minY: number;
  maxY: number;
}

export type InkBand = "narrow" | "wide" | "unsupported";

/** Float noise only (arc maths): 0.05 unit is 0.033 px at 16 px, far below the 1-unit band step, and under the CSS
 *  thresholds' own margins (13.33 -> 13.5 px, 14.67 -> 15 px), so ink up to 0.05 past a band edge still counts as inside it.
 *  Sparkles sits 0.0024 past the 1..23 edge today (ink 0.9976), i.e. about 0.048 inside this tolerance: a lucide nudge
 *  of under 0.05 there is a judgement call about the glyph, not a reason to bump this constant. */
export const INK_EPS = 0.05;

/** `narrow`: ink within 2..22 of lucide's 24-unit grid; `wide`: within 1..23 but past 2..22; else `unsupported`. */
export function inkBand(min: number, max: number): InkBand {
  if (min >= 2 - INK_EPS && max <= 22 + INK_EPS) return "narrow";
  if (min >= 1 - INK_EPS && max <= 23 + INK_EPS) return "wide";
  return "unsupported";
}

class Acc {
  minX = Infinity;
  maxX = -Infinity;
  minY = Infinity;
  maxY = -Infinity;
  add(x: number, y: number) {
    this.minX = Math.min(this.minX, x);
    this.maxX = Math.max(this.maxX, x);
    this.minY = Math.min(this.minY, y);
    this.maxY = Math.max(this.maxY, y);
  }
  box(): Box {
    return { minX: this.minX, maxX: this.maxX, minY: this.minY, maxY: this.maxY };
  }
}

const NUMBER = /[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?/y;
const STRICT_NUMBER = /^[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?$/;

function strictNumber(text: string, what: string): number {
  const trimmed = text.trim();
  if (!STRICT_NUMBER.test(trimmed)) throw new Error(`${what} is not a number: "${text}"`);
  return Number(trimmed);
}

const ARGS: Record<string, number> = { m: 2, l: 2, h: 1, v: 1, c: 6, s: 4, q: 4, t: 2, a: 7, z: 0 };

function cubic(a: number, b: number, c: number, d: number, t: number): number {
  const u = 1 - t;
  return u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d;
}

function quad(a: number, b: number, c: number, t: number): number {
  const u = 1 - t;
  return u * u * a + 2 * u * t * b + t * t * c;
}

function addCubic(acc: Acc, p: number[]) {
  const [x0, y0, x1, y1, x2, y2, x3, y3] = p;
  const ts = [0, 1];
  for (const [a, b, c, d] of [
    [x0, x1, x2, x3],
    [y0, y1, y2, y3],
  ]) {
    // derivative / 3: (-a + 3b - 3c + d) t^2 + 2 (a - 2b + c) t + (b - a)
    const qa = -a + 3 * b - 3 * c + d;
    const qb = 2 * (a - 2 * b + c);
    const qc = b - a;
    if (Math.abs(qa) < 1e-12) {
      if (Math.abs(qb) > 1e-12) ts.push(-qc / qb);
    } else {
      const disc = qb * qb - 4 * qa * qc;
      if (disc >= 0) {
        const root = Math.sqrt(disc);
        ts.push((-qb + root) / (2 * qa), (-qb - root) / (2 * qa));
      }
    }
  }
  for (const t of ts) {
    if (t >= 0 && t <= 1) acc.add(cubic(x0, x1, x2, x3, t), cubic(y0, y1, y2, y3, t));
  }
}

function addQuad(acc: Acc, p: number[]) {
  const [x0, y0, x1, y1, x2, y2] = p;
  const ts = [0, 1];
  for (const [a, b, c] of [
    [x0, x1, x2],
    [y0, y1, y2],
  ]) {
    const denom = a - 2 * b + c;
    if (Math.abs(denom) > 1e-12) ts.push((a - b) / denom);
  }
  for (const t of ts) {
    if (t >= 0 && t <= 1) acc.add(quad(x0, x1, x2, t), quad(y0, y1, y2, t));
  }
}

/** SVG implementation notes F.6.5: endpoint to centre parameterisation, radius scale-up, then the angle extremes
 *  that lie inside the swept range. */
function addArc(acc: Acc, v: number[]) {
  const [x1, y1, rxIn, ryIn, deg, fa, fs, x2, y2] = v;
  acc.add(x1, y1);
  acc.add(x2, y2);
  if (x1 === x2 && y1 === y2) return;
  let rx = Math.abs(rxIn);
  let ry = Math.abs(ryIn);
  if (rx === 0 || ry === 0) return;
  const phi = (deg * Math.PI) / 180;
  const cosP = Math.cos(phi);
  const sinP = Math.sin(phi);
  const dx = (x1 - x2) / 2;
  const dy = (y1 - y2) / 2;
  const x1p = cosP * dx + sinP * dy;
  const y1p = -sinP * dx + cosP * dy;
  const lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry);
  if (lambda > 1) {
    const s = Math.sqrt(lambda);
    rx *= s;
    ry *= s;
  }
  const num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p;
  const den = rx * rx * y1p * y1p + ry * ry * x1p * x1p;
  const coef = (fa === fs ? -1 : 1) * Math.sqrt(Math.max(0, num / den));
  const cxp = (coef * rx * y1p) / ry;
  const cyp = (-coef * ry * x1p) / rx;
  const cx = cosP * cxp - sinP * cyp + (x1 + x2) / 2;
  const cy = sinP * cxp + cosP * cyp + (y1 + y2) / 2;
  const theta1 = Math.atan2((y1p - cyp) / ry, (x1p - cxp) / rx);
  const theta2 = Math.atan2((-y1p - cyp) / ry, (-x1p - cxp) / rx);
  let delta = theta2 - theta1;
  if (fs === 1 && delta < 0) delta += 2 * Math.PI;
  if (fs === 0 && delta > 0) delta -= 2 * Math.PI;
  const TAU = 2 * Math.PI;
  const inSweep = (theta: number): boolean => {
    const along = delta >= 0 ? theta - theta1 : theta1 - theta;
    const wrapped = ((along % TAU) + TAU) % TAU;
    return wrapped <= Math.abs(delta);
  };
  const candidates = [Math.atan2(-ry * sinP, rx * cosP), Math.atan2(ry * cosP, rx * sinP)];
  for (const base of candidates) {
    for (let k = 0; k < 2; k++) {
      const theta = base + k * Math.PI;
      if (!inSweep(theta)) continue;
      acc.add(
        cx + rx * Math.cos(theta) * cosP - ry * Math.sin(theta) * sinP,
        cy + rx * Math.cos(theta) * sinP + ry * Math.sin(theta) * cosP,
      );
    }
  }
}

/** The exact geometric (centreline) box of an SVG path `d`. */
export function pathBox(d: string): Box {
  const acc = new Acc();
  const n = d.length;
  let i = 0;
  let cx = 0;
  let cy = 0;
  let sx = 0;
  let sy = 0;
  let cubicCtrl: [number, number] | null = null;
  let quadCtrl: [number, number] | null = null;
  let started = false;

  const skipSep = () => {
    while (i < n && /[\s,]/.test(d[i])) i++;
  };
  const readNumber = (cmd: string): number => {
    skipSep();
    NUMBER.lastIndex = i;
    const m = NUMBER.exec(d);
    if (m === null) throw new Error(`path command ${cmd} expects a number at index ${i} of "${d}"`);
    i += m[0].length;
    return Number(m[0]);
  };
  const readFlag = (cmd: string): number => {
    skipSep();
    const c = d[i];
    if (c !== "0" && c !== "1")
      throw new Error(`path command ${cmd} expects an arc flag at index ${i} of "${d}"`);
    i++;
    return Number(c);
  };

  skipSep();
  if (i >= n) throw new Error("empty path");
  while (true) {
    skipSep();
    if (i >= n) break;
    const cmd = d[i];
    if (!/[A-Za-z]/.test(cmd) || ARGS[cmd.toLowerCase()] === undefined) {
      throw new Error(`unknown path command "${cmd}" in "${d}"`);
    }
    i++;
    const rel = cmd === cmd.toLowerCase();
    const kind = cmd.toLowerCase();
    if (!started && kind !== "m") throw new Error(`path must start with M, got "${cmd}" in "${d}"`);
    if (kind === "z") {
      cx = sx;
      cy = sy;
      cubicCtrl = quadCtrl = null;
      continue;
    }
    let groups = 0;
    while (true) {
      skipSep();
      if (groups > 0 && (i >= n || /[A-Za-z]/.test(d[i]))) break;
      if (kind === "a") {
        const rx = readNumber(cmd);
        const ry = readNumber(cmd);
        const rot = readNumber(cmd);
        const fa = readFlag(cmd);
        const fs = readFlag(cmd);
        const ex = readNumber(cmd) + (rel ? cx : 0);
        const ey = readNumber(cmd) + (rel ? cy : 0);
        addArc(acc, [cx, cy, rx, ry, rot, fa, fs, ex, ey]);
        cx = ex;
        cy = ey;
        cubicCtrl = quadCtrl = null;
      } else if (kind === "h" || kind === "v") {
        const value = readNumber(cmd);
        if (kind === "h") cx = rel ? cx + value : value;
        else cy = rel ? cy + value : value;
        acc.add(cx, cy);
        cubicCtrl = quadCtrl = null;
      } else {
        const nums: number[] = [];
        for (let k = 0; k < ARGS[kind]; k++) nums.push(readNumber(cmd));
        const abs = nums.map((v, k) => (rel ? v + (k % 2 === 0 ? cx : cy) : v));
        const ex = abs[abs.length - 2];
        const ey = abs[abs.length - 1];
        if (kind === "m" || kind === "l") {
          acc.add(ex, ey);
          if (kind === "m" && groups === 0) {
            sx = ex;
            sy = ey;
            started = true;
          }
          cubicCtrl = quadCtrl = null;
        } else if (kind === "c" || kind === "s") {
          const c1: [number, number] =
            kind === "c"
              ? [abs[0], abs[1]]
              : cubicCtrl === null
                ? [cx, cy]
                : [2 * cx - cubicCtrl[0], 2 * cy - cubicCtrl[1]];
          const c2: [number, number] = kind === "c" ? [abs[2], abs[3]] : [abs[0], abs[1]];
          addCubic(acc, [cx, cy, c1[0], c1[1], c2[0], c2[1], ex, ey]);
          cubicCtrl = c2;
          quadCtrl = null;
        } else {
          const c1: [number, number] =
            kind === "q"
              ? [abs[0], abs[1]]
              : quadCtrl === null
                ? [cx, cy]
                : [2 * cx - quadCtrl[0], 2 * cy - quadCtrl[1]];
          addQuad(acc, [cx, cy, c1[0], c1[1], ex, ey]);
          quadCtrl = c1;
          cubicCtrl = null;
        }
        cx = ex;
        cy = ey;
      }
      // coordinate pairs after the first of a moveto are implicit linetos (the `groups === 0` guard above)
      groups++;
    }
  }
  return acc.box();
}

function attr(el: Element, name: string, fallback?: number): number {
  const raw = el.getAttribute(name);
  if (raw === null) {
    if (fallback !== undefined) return fallback;
    throw new Error(`<${el.localName}> is missing attribute "${name}"`);
  }
  return strictNumber(raw, `<${el.localName}> attribute "${name}"`);
}

function pointsBox(el: Element): Box {
  const raw = el.getAttribute("points");
  if (raw === null) throw new Error(`<${el.localName}> is missing attribute "points"`);
  const nums = raw
    .trim()
    .split(/[\s,]+/)
    .map((t) => strictNumber(t, `<${el.localName}> attribute "points"`));
  if (nums.length < 2 || nums.length % 2 !== 0) {
    throw new Error(`<${el.localName}> attribute "points" needs coordinate pairs: "${raw}"`);
  }
  const acc = new Acc();
  for (let k = 0; k < nums.length; k += 2) acc.add(nums[k], nums[k + 1]);
  return acc.box();
}

/** The geometric box of one SVG shape element; throws for an element or attribute it cannot measure. */
export function shapeBox(el: Element): Box {
  if (el.hasAttribute("transform")) {
    throw new Error(
      `<${el.localName}> has a transform, which the ink measurement does not support`,
    );
  }
  switch (el.localName) {
    case "path": {
      const d = el.getAttribute("d");
      if (d === null) throw new Error('<path> is missing attribute "d"');
      return pathBox(d);
    }
    case "circle": {
      const cx = attr(el, "cx", 0);
      const cy = attr(el, "cy", 0);
      const r = attr(el, "r");
      return { minX: cx - r, maxX: cx + r, minY: cy - r, maxY: cy + r };
    }
    case "ellipse": {
      const cx = attr(el, "cx", 0);
      const cy = attr(el, "cy", 0);
      const rx = attr(el, "rx");
      const ry = attr(el, "ry");
      return { minX: cx - rx, maxX: cx + rx, minY: cy - ry, maxY: cy + ry };
    }
    case "rect": {
      const x = attr(el, "x", 0);
      const y = attr(el, "y", 0);
      return { minX: x, maxX: x + attr(el, "width"), minY: y, maxY: y + attr(el, "height") };
    }
    case "line": {
      const [x1, y1, x2, y2] = ["x1", "y1", "x2", "y2"].map((n) => attr(el, n, 0));
      return {
        minX: Math.min(x1, x2),
        maxX: Math.max(x1, x2),
        minY: Math.min(y1, y2),
        maxY: Math.max(y1, y2),
      };
    }
    case "polyline":
    case "polygon":
      return pointsBox(el);
    default:
      throw new Error(`unsupported SVG element <${el.localName}> in the ink measurement`);
  }
}

/** The union of every child shape's geometry. */
export function svgGeometryBox(svg: Element): Box {
  const acc = new Acc();
  const children = Array.from(svg.children);
  if (children.length === 0) throw new Error("svg has no shapes to measure");
  for (const child of children) {
    const b = shapeBox(child);
    acc.add(b.minX, b.minY);
    acc.add(b.maxX, b.maxY);
  }
  return acc.box();
}

/** The ink bands (2..22, 1..23) are in lucide's 24-unit grid: throws, naming the attribute, on any other grid. */
export function assertLucideGrid(svg: Element): void {
  for (const [name, expected] of [
    ["viewBox", "0 0 24 24"],
    ["width", "24"],
    ["height", "24"],
  ]) {
    const actual = svg.getAttribute(name);
    if (actual !== expected) {
      throw new Error(
        `svg ${name} is "${actual ?? "(missing)"}" but the ink bands assume "${expected}"`,
      );
    }
  }
}

/** Geometry grown by half the rendered stroke width per side (the SVG default of 1 when the attribute is absent). */
export function svgInkBox(svg: Element): Box {
  const raw = svg.getAttribute("stroke-width");
  const stroke = raw === null ? 1 : strictNumber(raw, "svg attribute stroke-width");
  if (stroke < 0) throw new Error(`svg attribute stroke-width is negative: "${raw}"`);
  for (const child of Array.from(svg.children)) {
    // fail closed: the one svg-level width below would silently ignore a child's own
    if (child.hasAttribute("stroke-width")) {
      throw new Error(
        `<${child.localName}> has its own stroke-width, which the ink measurement does not support`,
      );
    }
  }
  const g = svgGeometryBox(svg);
  const h = stroke / 2;
  return { minX: g.minX - h, maxX: g.maxX + h, minY: g.minY - h, maxY: g.maxY + h };
}
