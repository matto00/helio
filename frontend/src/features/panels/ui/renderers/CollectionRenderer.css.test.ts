import fs from "fs";
import path from "path";

// Regression guard for the collection-tile value-overflow fix. jsdom implements
// no real layout, so no DOM-rendering Jest test can observe a nowrap metric
// value overflowing its grid track and overlapping neighboring tiles. This test
// statically asserts the CSS source keeps the collection-scoped overrides that
// (a) let each tile's metric shrink with its track (`min-width: 0`) and (b)
// re-enable wrapping over the standalone metric's `white-space: nowrap`
// (PanelContent.css W4.4, sized for one-line numeric values only). See
// `EmptyState.css.test.ts` for the static-CSS-assertion precedent this reuses.

const CSS_PATH = path.join(__dirname, "CollectionRenderer.css");
const css = fs.readFileSync(CSS_PATH, "utf-8");

/** Body of the first flat rule whose selector contains `selectorSubstring`. */
function findRuleBody(source: string, selectorSubstring: string): string {
  const selectorIndex = source.indexOf(selectorSubstring);
  if (selectorIndex === -1) {
    throw new Error(`Selector containing "${selectorSubstring}" not found in ${CSS_PATH}`);
  }
  const openBrace = source.indexOf("{", selectorIndex);
  const closeBrace = source.indexOf("}", openBrace);
  return source.slice(openBrace + 1, closeBrace);
}

describe("CollectionRenderer.css — tile values wrap instead of overlapping neighbors", () => {
  it("the tile metric can shrink with its grid track", () => {
    const body = findRuleBody(css, ".panel-content__collection-item .panel-content--metric");
    expect(body).toMatch(/min-width:\s*0\s*;/);
  });

  it("the tile value overrides the standalone metric's nowrap so its row can wrap", () => {
    const body = findRuleBody(css, ".panel-content__collection-item .panel-content__metric-value");
    expect(body).toMatch(/white-space:\s*normal\s*;/);
  });
});

// Regression guard for F-038: the collection body scrolls internally
// (`overflow-y: auto`) with zero visual hint that more content exists below.
// jsdom implements no real layout, so this statically asserts the CSS source
// keeps the shared scroll-affordance recipe (see the long comment above
// `.panel-content--collection` for the full rationale): a themed thin
// scrollbar plus the position-aware "scroll shadow" background layers.
describe("CollectionRenderer.css — F-038 scroll affordance", () => {
  it("styles a themed thin scrollbar on the scrolling element", () => {
    const body = findRuleBody(css, ".panel-content--collection {");
    expect(body).toMatch(/scrollbar-width:\s*thin\s*;/);
  });

  it("fades content edges with a scroll-driven mask, only while there is more to scroll", () => {
    const body = findRuleBody(css, ".panel-content--collection {");
    expect(body).toMatch(/animation-timeline:\s*scroll\(self\)\s*;/);
    expect(body).toMatch(
      /mask-image:[^;]*var\(--scroll-fade-top\)[^;]*var\(--scroll-fade-bottom\)/,
    );
  });

  it("paints no surface-coloured covers (they showed as bands over non-matching backgrounds)", () => {
    const body = findRuleBody(css, ".panel-content--collection {");
    expect(body).not.toMatch(/background-attachment/);
    expect(body).not.toMatch(/--panel-surface/);
  });
});

// Cascade + wrapping guard (chess dashboard, "Who moved on the December list"). Probe at 1900px: the body computed
// `display: flex; justify-content: center; align-items: center` although `.panel-content--collection-grid` says
// `display: grid`: the base `.panel-content` rule tied on specificity and loaded after this sheet, so it won. The
// base rule is now `:where(.panel-content)` (`../PanelContent.base.css.test.ts` guards that); the lone-class rules
// below must keep owning display and alignment.
describe("CollectionRenderer.css -- the body owns its layout", () => {
  it("the grid layout sets display:grid with responsive auto-fill columns", () => {
    const body = findRuleBody(css, ".panel-content--collection-grid {");
    expect(body).toMatch(/display:\s*grid\s*;/);
    expect(body).toMatch(/auto-fill/);
  });

  it("the body aligns content to the top (never centred)", () => {
    const body = findRuleBody(css, ".panel-content--collection {");
    expect(body).toMatch(/justify-content:\s*flex-start\s*;/);
    expect(body).toMatch(/overflow-y:\s*auto\s*;/);
  });
});

describe("CollectionRenderer.css -- a tile never breaks inside a word or a number", () => {
  it("keeps the value figure on one line and wraps the unit by whole words", () => {
    const value = findRuleBody(css, ".panel-content__collection-item .panel-content__metric-value");
    expect(value).not.toMatch(/overflow-wrap:\s*anywhere/);
    expect(value).toMatch(/flex-wrap:\s*wrap\s*;/);
    const figure = findRuleBody(
      css,
      ".panel-content__collection-item .panel-content__metric-figure",
    );
    expect(figure).toMatch(/white-space:\s*nowrap\s*;/);
    const unit = findRuleBody(css, ".panel-content__collection-item .panel-content__metric-unit");
    expect(unit).toMatch(/overflow-wrap:\s*break-word\s*;/);
    expect(unit).not.toMatch(/anywhere|break-all/);
  });

  it("wraps the sub-label by whole words too", () => {
    const label = findRuleBody(css, ".panel-content__collection-item .panel-content__metric-label");
    expect(label).toMatch(/overflow-wrap:\s*break-word\s*;/);
  });
});
