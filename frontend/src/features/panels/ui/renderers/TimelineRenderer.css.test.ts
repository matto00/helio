import fs from "fs";
import path from "path";

// Guard for the timeline body's layout and scroll reach. jsdom has no layout, so this reads the stylesheet.
//
// Probe (chess dashboard, 1900px, dark): the body computed `justify-content: center` + `overflow-y: auto`, so content
// taller than the body overflowed equally at top and bottom and the first entry was unreachable. Cause: the base
// `.panel-content` rule tied this sheet's rule on specificity and loaded after it. The base rule is now
// `:where(.panel-content)` (`../PanelContent.base.css.test.ts` guards that), so the lone `.panel-content--timeline`
// rule below wins by intent. These tests pin what that rule must keep saying.

const css = fs.readFileSync(path.join(__dirname, "TimelineRenderer.css"), "utf-8");

/** Every `selector { body }` pair of the flat (non-@media) rules whose body matches `bodyPattern`. */
function rulesWithBody(source: string, bodyPattern: RegExp): { selector: string; body: string }[] {
  const out: { selector: string; body: string }[] = [];
  for (const m of source
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/@import[^;]*;/g, "")
    .matchAll(/(^|\})\s*([^{}@]+?)\s*\{([^{}]*)\}/g)) {
    if (bodyPattern.test(m[3])) out.push({ selector: m[2].trim(), body: m[3] });
  }
  return out;
}

describe("TimelineRenderer.css -- the body flows from the top and scrolls", () => {
  it("aligns content to the top on the timeline body rule (never centred)", () => {
    const rules = rulesWithBody(css, /justify-content:\s*flex-start/);
    expect(rules.length).toBeGreaterThan(0);
    for (const { selector } of rules) {
      expect(selector).toBe(".panel-content--timeline");
    }
  });

  it("scrolls vertically inside the panel and fades the edges while more content lies past them", () => {
    const [rule] = rulesWithBody(css, /overflow-y:\s*auto/);
    expect(rule.selector).toBe(".panel-content--timeline");
    expect(rule.body).toMatch(/animation-timeline:\s*scroll\(self\)\s*;/);
    expect(rule.body).toMatch(/mask-image:[^;]*var\(--scroll-fade-top\)/);
  });

  it("imports the shared scroll-fade recipe", () => {
    expect(css).toMatch(/@import\s+"\.\.\/panelScrollFade\.css";/);
  });
});
