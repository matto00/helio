import fs from "fs";
import path from "path";

import { readCssWithImports } from "../../../test/readCssWithImports";

// The base `.panel-content` rule (flex, centred, padded) is the floor every panel kind's own rule overrides. Each kind
// lives in its own stylesheet (`TimelineRenderer.css`, `CollectionRenderer.css`, ...), injected in whatever order the
// import graph yields, so a base rule with ordinary specificity beats a lone `.panel-content--x` rule that happens to
// load earlier. That is exactly how the chess dashboard's collection collapsed to one centred row and its timeline
// clipped its first entry (the body computed `display:flex; justify-content:center` over the variant's grid /
// flex-start). The base rule therefore has ZERO specificity (`:where`): every variant wins by intent, not sheet order.

const layoutCss = fs.readFileSync(path.join(__dirname, "PanelContent.layout.css"), "utf-8");
const stripped = (css: string) => css.replace(/\/\*[\s\S]*?\*\//g, "");

describe("PanelContent base rule has zero specificity", () => {
  it("is declared as `:where(.panel-content)` and never as a bare `.panel-content`", () => {
    const css = stripped(layoutCss);
    expect(css).toMatch(/(^|[;}])\s*:where\(\.panel-content\)\s*\{/);
    expect(css).not.toMatch(/(^|[;}])\s*\.panel-content\s*\{/);
  });

  it("no stylesheet in the panels folder sets layout on a bare `.panel-content` selector", () => {
    const dir = __dirname;
    const offenders: string[] = [];
    const walk = (d: string) => {
      for (const entry of fs.readdirSync(d, { withFileTypes: true })) {
        const full = path.join(d, entry.name);
        if (entry.isDirectory()) walk(full);
        else if (entry.name.endsWith(".css") && entry.name !== "PanelContent.css") {
          const css = stripped(readCssWithImports(full));
          if (/(^|[;}])\s*\.panel-content\s*\{/.test(css)) offenders.push(path.relative(dir, full));
        }
      }
    };
    walk(dir);
    expect(offenders).toEqual([]);
  });
});

describe("PanelContent base centring is overflow-safe", () => {
  // A kind that keeps the base centring (text does) would otherwise centre overflowing content past the top edge,
  // where scrolling can never reach it: a long text panel showed its middle with its first lines lost above.
  it("centres with `safe center` on both axes", () => {
    const css = stripped(layoutCss);
    const body = css.slice(
      css.indexOf(":where(.panel-content)"),
      css.indexOf("}", css.indexOf(":where(.panel-content)")),
    );
    expect(body).toMatch(/align-items:\s*safe center\s*;/);
    expect(body).toMatch(/justify-content:\s*safe center\s*;/);
  });
});

describe("kind stylesheets win with a single class", () => {
  for (const [file, cls] of [
    ["renderers/CollectionRenderer.css", "panel-content--collection"],
    ["renderers/TimelineRenderer.css", "panel-content--timeline"],
  ] as const) {
    it(`${file} styles its body as a lone .${cls}, not a doubled selector`, () => {
      const css = stripped(fs.readFileSync(path.join(__dirname, file), "utf-8"));
      expect(css).toMatch(new RegExp(`(^|[;}])\\s*\\.${cls}\\s*\\{`));
      expect(css).not.toMatch(new RegExp(`\\.panel-content\\.${cls}`));
    });
  }
});
