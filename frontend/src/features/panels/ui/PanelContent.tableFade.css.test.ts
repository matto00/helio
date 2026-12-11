import { readFileSync } from "node:fs";
import { join } from "node:path";

// HEL-2029 (owner ruling 2026-12-11): a table panel's scroller has no scroll-fade mask. A `mask-image` makes the scroller a
// Backdrop Root, and a `backdrop-filter` on a sticky or pinned table cell inside it does not blur what scrolls beneath, so
// the table scroller must keep `mask-image: none` (the shared rule for text and form keeps theirs).

const css = readFileSync(join(__dirname, "PanelContent.layout.css"), "utf8");

function ruleBody(selector: string): string {
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const match = new RegExp(`(?:^|\\n)${escaped}\\s*\\{([^}]*)\\}`).exec(css);
  if (match === null) throw new Error(`no standalone rule for ${selector}`);
  return match[1];
}

describe("table panel scroller", () => {
  it("has no scroll-fade mask and no scroll-driven fade animation", () => {
    const body = ruleBody(".panel-content--table");
    expect(body).toMatch(/mask-image:\s*none/);
    expect(body).toMatch(/animation:\s*none/);
  });

  it("the shared text and form rule still fades", () => {
    expect(css).toMatch(
      /\.panel-content--text,\s*\.panel-content--table,\s*\.panel-content--form\s*\{[^}]*mask-image:\s*linear-gradient/,
    );
  });
});
