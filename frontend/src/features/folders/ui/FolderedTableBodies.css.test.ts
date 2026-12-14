import fs from "fs";
import path from "path";

import { findRuleBody } from "../../../shared/ui/tapTargetTestUtils";

// HEL-2078: the folder header of an overview table is pinned to the scroll container's visible width, so its disclosure,
// name, count and actions menu never need a sideways scroll at 390 px. jsdom has no layout, so these guard the
// stylesheet source; the measured positions at both scroll ends are in e2e/hel2078-folder-header-pinned.spec.ts.
const read = (...parts: string[]) =>
  fs.readFileSync(path.join(__dirname, ...parts), "utf-8").replace(/\/\*[\s\S]*?\*\//g, "");

const css = read("FolderedTableBodies.css");

describe("FolderedTableBodies.css pinning (HEL-2078)", () => {
  it("pins the header content to the scroller's left edge at its visible width", () => {
    const body = findRuleBody(css, ".folder-table__pin");
    expect(body).toMatch(/position:\s*sticky\s*;/);
    expect(body).toMatch(/left:\s*0\s*;/);
    expect(body).toMatch(/width:\s*100cqi\s*;/);
    expect(body).toMatch(/box-sizing:\s*border-box\s*;/);
  });

  it("moves the header cell's padding onto the pinned wrapper so it does not drift", () => {
    // Two classes deep, so it also beats a table's own `td` rule (the sources table sets one).
    expect(findRuleBody(css, ".folder-table__header-row > .folder-table__header-cell")).toMatch(
      /padding:\s*0\s*;/,
    );
    expect(findRuleBody(css, ".folder-table__pin")).toMatch(
      /padding:\s*var\(--density-row-pad-y\)\s+var\(--folder-pin-pad-x,\s*var\(--space-3\)\)\s*;/,
    );
  });

  it("makes the fixed-layout sources table scroll as one box, so a pinned header has room to move within its cell", () => {
    const sources = read("../../sources/ui/SourceListTable.css");
    expect(findRuleBody(sources, ".source-list-table")).toMatch(/table-layout:\s*fixed\s*;/);
    // Phone-sized scrollers and a table with folders only: every other table is laid out exactly as before (HEL-2078
    // review; a table with no folders must keep its row heights, which HEL-1605's page-scroll geometry depends on).
    expect(sources).toMatch(
      /@media\s*\(max-width:\s*640px\)\s*\{\s*\.source-list-table--foldered\s*\{\s*min-width:\s*840px\s*;\s*\}\s*\}/,
    );
    expect(findRuleBody(sources, ".source-list-table")).not.toMatch(/min-width/);
  });

  it.each([
    ["../../sources/ui/SourceListTable.css", ".source-list-table__scroll"],
    ["../../pipelines/ui/PipelineListTable.css", ".pipeline-list-table__scroll"],
  ])(
    "gives %s's scroller its own containing block so a wide table cannot make the page scroll",
    (file, selector) => {
      expect(findRuleBody(read(file), selector)).toMatch(/position:\s*relative\s*;/);
    },
  );

  it("keeps the sources table's own cell inset on the pinned header, so 1280 px renders as before", () => {
    const sources = read("../../sources/ui/SourceListTable.css");
    // HEL-2107: the vertical padding is the shared default (density), so every table's header has one height.
    expect(sources).not.toMatch(/--folder-pin-pad-y:/);
    expect(sources).toMatch(/--folder-pin-pad-x:\s*var\(--space-2\)\s*;/);
  });

  it("insets the pinned picker and message rows with the default or the table's own extra padding variables", () => {
    expect(findRuleBody(css, ".folder-table__pin--extra")).toMatch(
      /padding:\s*var\(--folder-pin-extra-pad-top,\s*0\)\s+var\(--folder-pin-pad-x,\s*var\(--space-3\)\)\s+var\(--folder-pin-extra-pad-bottom,\s*var\(--space-2\)\)\s*;/,
    );
  });

  it("gives the sources scroller the row padding its cells gave the picker and message rows before they were pinned", () => {
    // Durable guard for the sources 1280 px render: dropping these makes the picker's inset differ from the density
    // token (also measured by e2e/hel2078-move-picker-pinned.spec.ts in both densities).
    const sources = read("../../sources/ui/SourceListTable.css");
    expect(sources).toMatch(/--folder-pin-extra-pad-top:\s*var\(--density-row-pad-y\)\s*;/);
    expect(sources).toMatch(/--folder-pin-extra-pad-bottom:\s*var\(--density-row-pad-y\)\s*;/);
  });

  it("meets the touch floor of the pinned table picker under the shared touch gate (HEL-2097: an expander, see FolderedTablePicker.css.test.ts)", () => {
    expect(css).toMatch(/@media\s*\(max-width:\s*768px\),\s*\(pointer:\s*coarse\)\s*\{/);
    const gate = css.slice(css.indexOf("@media (max-width: 768px), (pointer: coarse)"));
    expect(gate).toContain(".dashboard-list__move-option");
    expect(gate).toContain(".dashboard-list__delete-cancel-btn");
    expect(gate).toMatch(/(^|[\s;{])width:\s*44px\s*;/);
    expect(gate).toMatch(/(^|[\s;{])height:\s*44px\s*;/);
  });

  it("drops the density padding under the touch gate on the header pin only, not on the extra rows (HEL-2127)", () => {
    const gate = css.slice(css.indexOf("@media (max-width: 768px), (pointer: coarse)"));
    // The base rule is still the first `.folder-table__pin` rule, so the tests above read the right body.
    expect(findRuleBody(css, ".folder-table__pin")).toMatch(
      /padding:\s*var\(--density-row-pad-y\)/,
    );
    // Every gated rule that sets vertical padding is named through the header row; a bare `.folder-table__pin` (or one
    // that also matches `.folder-table__pin--extra`) would zero the extra rows' `--folder-pin-extra-pad-*` insets.
    const paddingRules = [...gate.matchAll(/([^{}]+)\{([^{}]*padding-block[^{}]*)\}/g)];
    expect(paddingRules).toHaveLength(1);
    // Resting header only: the rename input and delete confirm states keep the density inset.
    expect(paddingRules[0][1].trim().replace(/\s+/g, " ")).toBe(
      ".folder-table__header-row .folder-table__pin:not(:has(.dashboard-list__folder-confirm, .dashboard-list__rename-input))",
    );
    // 0 above, half the 1px collapsed row border below (see the rule's comment).
    expect(paddingRules[0][2]).toMatch(/padding-block:\s*0\s+0\.5px\s*;/);
    expect(paddingRules[0][1]).not.toContain("--extra");
  });

  it("gives the overview Unfiled title the control height, and the 44px row under the touch gate (HEL-2127)", () => {
    const gate = css.slice(css.indexOf("@media (max-width: 768px), (pointer: coarse)"));
    const selector = ".folder-table__pin .dashboard-list__folder-static-title";
    expect(findRuleBody(css, selector)).toMatch(/min-height:\s*var\(--control-sm\)\s*;/);
    expect(findRuleBody(gate, selector)).toMatch(/min-height:\s*44px\s*;/);
    // Scoped to the overview pin: the side list's static title is not touched.
    expect(css).not.toMatch(/(^|\n)\.dashboard-list__folder-static-title/);
  });

  it("does not reach the side-list or dashboards-list pickers (HEL-2097)", () => {
    expect(css).not.toMatch(/(^|\n)\.dashboard-list__move/);
  });

  it.each([
    ["../../sources/ui/SourceListTable.css", ".source-list-table__scroll"],
    ["../../pipelines/ui/PipelineListTable.css", ".pipeline-list-table__scroll"],
    ["../../connectors/ui/ConnectorsPage.css", ".connectors-page__scroll"],
  ])(
    "%s makes the scroll wrapper an inline-size container so 100cqi is its visible width",
    (file, selector) => {
      const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
      const rules = [...read(file).matchAll(new RegExp(`${escaped}\\s*\\{([^}]*)\\}`, "g"))].map(
        (m) => m[1],
      );
      expect(rules.some((body) => /container-type:\s*inline-size\s*;/.test(body))).toBe(true);
    },
  );
});
