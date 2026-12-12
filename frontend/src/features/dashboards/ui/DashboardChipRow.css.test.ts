import fs from "fs";
import path from "path";

import { readCssWithImports } from "../../../test/readCssWithImports";

// HEL-1583 D3/D4 — static guards for the chip row geometry (rendered pixels: e2e/hel1583-mobile-dashboard.spec.ts).
const css = fs.readFileSync(path.join(__dirname, "DashboardChipRow.css"), "utf-8");

function ruleBody(selector: string): string {
  const at = css.indexOf(`${selector} {`);
  if (at === -1) throw new Error(`rule ${selector} not found`);
  return css.slice(css.indexOf("{", at) + 1, css.indexOf("}", at));
}

describe("DashboardChipRow.css", () => {
  it("is a horizontally scrolling flow row that bleeds to the screen edges and starts chips 12px in", () => {
    const row = ruleBody(".dashboard-chip-row");
    expect(row).toMatch(/overflow-x:\s*auto\s*;/);
    expect(row).toMatch(/margin-inline:\s*calc\(-1 \* var\(--space-3\)\)\s*;/);
    expect(row).toMatch(/padding-inline:\s*var\(--space-3\)\s*;/);
    expect(row).toMatch(/scroll-padding-inline:\s*var\(--space-3\)\s*;/);
    expect(row).not.toMatch(/position:\s*(sticky|fixed|absolute)/);
  });

  it("paints a 32px pill and expands the hit area to 44px with the tapTarget ::after pattern", () => {
    expect(ruleBody(".dashboard-chip")).toMatch(/height:\s*var\(--control-md\)\s*;/);
    expect(ruleBody(".dashboard-chip")).toMatch(/position:\s*relative\s*;/);
    const after = ruleBody(".dashboard-chip::after");
    expect(after).toMatch(/height:\s*44px\s*;/);
    expect(after).toMatch(/left:\s*0\s*;/);
    expect(after).toMatch(/right:\s*0\s*;/);
    // The 44px expander must fit the row's own box or the scroller would clip it.
    expect(ruleBody(".dashboard-chip-row")).toMatch(/min-height:\s*44px\s*;/);
  });

  it("floors every chip at 44px wide so a short name still meets the touch-target floor", () => {
    expect(ruleBody(".dashboard-chip")).toMatch(/min-width:\s*44px\s*;/);
  });

  it("takes its transition from the motion scale, not --app-transition", () => {
    const chip = ruleBody(".dashboard-chip");
    expect(chip).toMatch(/var\(--motion-duration-quick\)\s+var\(--motion-ease-standard\)/);
    expect(css).not.toMatch(/--app-transition/);
  });

  it("fills the active chip with inverted ink, never the accent", () => {
    const active = ruleBody(".dashboard-chip--active");
    expect(active).toMatch(/background:\s*var\(--app-text\)\s*;/);
    expect(active).toMatch(/color:\s*var\(--app-surface\)\s*;/);
    // HEL-1782: the "Shared" badge (the one deliberate accent use, matching the sidebar's) is the only rule that names it.
    expect(css.replace(/\.dashboard-chip__shared \{[^}]*\}/, "")).not.toMatch(/--app-accent/);
  });
});

// HEL-1782 D5: one "Shared" badge style across the phone chip, the sidebar list and the Home card.
describe("the Shared badge declarations (HEL-1782)", () => {
  const body = (file: string, selector: string): string[] => {
    const text = readCssWithImports(path.join(__dirname, file));
    const at = text.indexOf(`${selector} {`);
    if (at === -1) throw new Error(`rule ${selector} not found in ${file}`);
    const inner = text.slice(text.indexOf("{", at) + 1, text.indexOf("}", at));
    return (
      inner
        .replace(/\/\*[\s\S]*?\*\//g, "")
        .split(";")
        .map((d) => d.trim().replace(/\s+/g, " "))
        // Layout is per host (a flex child, an inline pill after a table-cell name); the visual declarations are compared.
        .filter((d) => d.length > 0 && !LAYOUT_ONLY.some((prefix) => d.startsWith(prefix)))
        .sort()
    );
  };
  const LAYOUT_ONLY = ["flex-shrink", "margin", "display", "vertical-align"];

  it("gives the chip the same type, padding, radius and colours as the sidebar and Home badges", () => {
    const chip = body("DashboardChipRow.css", ".dashboard-chip__shared");
    expect(chip).toEqual(body("DashboardList.css", ".dashboard-list__shared-badge"));
    expect(chip).toEqual(body("../../home/ui/HomePage.css", ".home-card__shared"));
  });

  // HEL-2077: the pipelines table's "Shared" pill is the same pill, so it cannot drift from the dashboard badges.
  it("gives the pipeline list's Shared pill the same visual declarations as the dashboard badges", () => {
    const pill = body(
      "../../pipelines/ui/PipelineListTable.css",
      ".pipeline-list-table__shared-badge",
    );
    expect(pill).toEqual(body("DashboardList.css", ".dashboard-list__shared-badge"));
  });

  it("inverts the badge on the active chip so it stays legible on the ink background", () => {
    const active = ruleBody(".dashboard-chip--active .dashboard-chip__shared");
    expect(active).toMatch(/background:\s*var\(--app-surface\)\s*;/);
    expect(active).toMatch(/color:\s*var\(--app-text\)\s*;/);
  });
});
