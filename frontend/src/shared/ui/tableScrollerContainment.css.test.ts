import path from "path";

import { TABLE_SCROLLERS, NON_TABLE_SCROLLERS } from "./tableScrollerInventory";
import {
  discoverAll,
  discoverScrollers,
  parseDeclRules,
  stripComments,
  type ScrollerFinding,
} from "../../test/cssOverflowScrollers";

// HEL-1026: a table inside a horizontal scroller can still widen `main.app-content` and drag the whole page sideways
// unless the scroller establishes its own containing block (`position: relative`). This guard discovers EVERY CSS rule
// that makes a box scroll (any overflow axis, any selector list, any @media nesting) and requires each one to be
// classified in `tableScrollerInventory.ts`: a TABLE scroller must declare a containing-block `position`, a NON-TABLE
// scroller must say what it contains. A new scroller that is in neither list fails, naming file and selector.

const SRC = path.resolve(__dirname, "../..");
const key = (f: { file: string; selector: string }) => `${f.file}: ${f.selector}`;

const found = discoverAll(SRC);
const tableKeys = new Set(TABLE_SCROLLERS);
const nonTableKeys = new Set(Object.keys(NON_TABLE_SCROLLERS));

describe("table scroller containment (HEL-1026)", () => {
  it("discovers the scrollers (guard is not vacuous)", () => {
    expect(found.length).toBeGreaterThan(40);
  });

  it("classifies every discovered scroller as a table scroller or a non-table scroller", () => {
    const unclassified = found
      .filter((f) => !tableKeys.has(key(f)) && !nonTableKeys.has(key(f)))
      .map(key);
    expect(unclassified).toEqual([]);
  });

  it("lists no scroller twice, and no stale entry that discovery no longer finds", () => {
    const foundKeys = new Set(found.map(key));
    const both = TABLE_SCROLLERS.filter((k) => nonTableKeys.has(k));
    const stale = [...tableKeys, ...nonTableKeys].filter((k) => !foundKeys.has(k));
    expect({ both, stale, dupes: TABLE_SCROLLERS.length - tableKeys.size }).toEqual({
      both: [],
      stale: [],
      dupes: 0,
    });
  });

  it("gives every non-table scroller a reason that names what it contains", () => {
    const empty = Object.entries(NON_TABLE_SCROLLERS).filter(
      ([, reason]) => reason.trim().length < 12,
    );
    expect(empty.map(([k]) => k)).toEqual([]);
  });

  it("gives every table scroller its own containing block (position: relative | absolute | fixed | sticky)", () => {
    const uncontained: ScrollerFinding[] = found.filter(
      (f) => tableKeys.has(key(f)) && !f.contained,
    );
    expect(uncontained.map(key)).toEqual([]);
  });
});

describe("scroller discovery parser", () => {
  const scan = (css: string) => discoverScrollers("x.css", css);

  it("finds each selector of a comma list", () => {
    expect(scan(".a, .b { overflow-x: auto; }").map((s) => s.selector)).toEqual([".a", ".b"]);
  });

  it("finds a rule nested in @media", () => {
    expect(
      scan("@media (max-width: 600px) { .m { overflow: scroll; } }").map((s) => s.selector),
    ).toEqual([".m"]);
  });

  it("finds the two-value shorthand when either value scrolls", () => {
    expect(
      scan(".t { overflow: hidden auto; } .u { overflow: scroll hidden; }").map((s) => s.selector),
    ).toEqual([".t", ".u"]);
  });

  it("finds an overflow-y-only rule and the logical axes", () => {
    const sel = scan(
      ".y { overflow-y: auto; } .i { overflow-inline: auto; } .b { overflow-block: overlay; }",
    );
    expect(sel.map((s) => s.selector)).toEqual([".y", ".i", ".b"]);
  });

  it("ignores hidden/clip/visible, comments, and non-overflow properties", () => {
    const css =
      ".h { overflow: hidden; } .c { overflow: clip; } /* .z { overflow: auto; } */ .p { scroll-snap-type: x; }";
    expect(scan(css)).toEqual([]);
    expect(parseDeclRules(stripComments("/* a { x: y } */ .k { overflow: auto }")).length).toBe(1);
  });

  it("finds the first rule after an @import statement", () => {
    expect(
      scan('@import "../x.css";\n\n/* c */\n.after { overflow-y: auto; }').map((s) => s.selector),
    ).toEqual([".after"]);
  });

  it("reports containment from any rule of the same selector in the same file", () => {
    const css =
      ".w { overflow-x: auto; } @media (min-width: 1px) { .w { position: relative; } } .v { overflow: auto; }";
    expect(scan(css).map((s) => [s.selector, s.contained])).toEqual([
      [".w", true],
      [".v", false],
    ]);
  });

  it("treats any rule that switches the selector back to static as uncontained (a phone-width override)", () => {
    for (const reset of ["static", "initial", "unset", "revert"]) {
      const css = `.w { overflow-x: auto; position: relative; } @media (max-width: 600px) { .w { position: ${reset}; } }`;
      expect(scan(css).map((s) => [s.selector, s.contained])).toEqual([[".w", false]]);
    }
  });

  it("counts a comma-list rule's position for each of its selectors", () => {
    const css = ".p, .q { overflow-y: auto; } .q { position: relative; }";
    expect(scan(css).map((s) => [s.selector, s.contained])).toEqual([
      [".p", false],
      [".q", true],
    ]);
  });
});
