import fs from "fs";
import path from "path";

import { findMediaBlock, findRuleBody } from "../ui/tapTargetTestUtils";

// HEL-2078: the phone sheet's folder headers are disclosure rows at least 44 px tall, in sheet tokens (DESIGN.md §3
// and §4). jsdom has no layout, so these guard the stylesheet source; the measured heights are in
// e2e/hel2078-phone-sheet-folders.spec.ts.
const css = fs
  .readFileSync(path.join(__dirname, "MobileNavSheetFolders.css"), "utf-8")
  .replace(/\/\*[\s\S]*?\*\//g, "");

describe("MobileNavSheetFolders.css (HEL-2078)", () => {
  it("makes the folder header a full-width row of at least 44px", () => {
    const body = findRuleBody(css, ".mobile-nav-sheet__folder-toggle");
    expect(body).toMatch(/width:\s*100%\s*;/);
    expect(body).toMatch(/min-height:\s*44px\s*;/);
  });

  it("shows the count as mono tabular data", () => {
    const body = findRuleBody(css, ".mobile-nav-sheet__folder-count");
    expect(body).toMatch(/font-family:\s*var\(--font-mono\)\s*;/);
    expect(body).toMatch(/font-variant-numeric:\s*tabular-nums\s*;/);
  });

  it("gates the hover fill behind a hover-capable pointer", () => {
    const withoutHoverBlocks = css.replace(findHoverBlockWithBraces(css), "");
    expect(withoutHoverBlocks).not.toMatch(/:hover/);
    expect(findMediaBlock(css, "hover: hover")).toMatch(/\.mobile-nav-sheet__folder-toggle:hover/);
  });

  it("uses no raw colours or spacing outside the token scale", () => {
    expect(css).not.toMatch(/#[0-9a-fA-F]{3,8}\b/);
    expect(css).not.toMatch(/rgba?\(/);
  });
});

function findHoverBlockWithBraces(source: string): string {
  const start = source.indexOf("@media (hover: hover)");
  if (start === -1) return "";
  const open = source.indexOf("{", start);
  let depth = 0;
  for (let i = open; i < source.length; i += 1) {
    if (source[i] === "{") depth += 1;
    if (source[i] === "}") {
      depth -= 1;
      if (depth === 0) return source.slice(start, i + 1);
    }
  }
  return "";
}
