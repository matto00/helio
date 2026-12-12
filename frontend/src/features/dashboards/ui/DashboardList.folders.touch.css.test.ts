import fs from "fs";
import path from "path";

import { findMediaBlock, findRuleBody } from "../../../shared/ui/tapTargetTestUtils";

// HEL-2078: the shared folder header's disclosure row reaches the DESIGN.md §3 44px touch floor under a coarse pointer
// or at phone width, on the overview tables and the side lists alike (the actions menu already has its expander in
// ActionsMenu.css). A full-width labelled row takes `min-height: 44px`, like the sheet's rows, so it needs no expander
// that could overlap the rows beneath it. Fine-pointer 1280 px is untouched: the rule is gated. jsdom has no layout;
// the measured targets are in e2e/hel2078-folder-header-pinned.spec.ts.
const css = fs
  .readFileSync(path.join(__dirname, "DashboardList.folders.css"), "utf-8")
  .replace(/\/\*[\s\S]*?\*\//g, "");

describe("DashboardList.folders.css touch floor (HEL-2078)", () => {
  it("lifts the folder disclosure row to 44px under the shared touch gate", () => {
    const gated = findMediaBlock(css, "max-width: 768px), (pointer: coarse");
    expect(findRuleBody(gated, ".dashboard-list__folder-toggle")).toMatch(/min-height:\s*44px\s*;/);
  });

  it("leaves the base disclosure row unchanged for a fine pointer", () => {
    expect(findRuleBody(css, ".dashboard-list__folder-toggle")).not.toMatch(/min-height/);
  });

  it("lifts the rename input and the folder delete confirm's buttons to 44px too", () => {
    const gated = findMediaBlock(css, "max-width: 768px), (pointer: coarse");
    expect(
      findRuleBody(gated, ".dashboard-list__folder-header .dashboard-list__rename-input"),
    ).toMatch(/min-height:\s*44px\s*;/);
    const confirm = findRuleBody(
      gated,
      ".dashboard-list__folder-confirm .dashboard-list__delete-confirm-btn",
    );
    expect(confirm).toMatch(/height:\s*44px\s*;/);
    expect(
      findRuleBody(gated, ".dashboard-list__folder-confirm .dashboard-list__delete-cancel-btn"),
    ).toMatch(/height:\s*44px\s*;/);
  });

  it("gives the static Unfiled title the same floor so the groups line up", () => {
    const gated = findMediaBlock(css, "max-width: 768px), (pointer: coarse");
    expect(findRuleBody(gated, ".dashboard-list__folder-static-title")).toMatch(
      /min-height:\s*44px\s*;/,
    );
  });
});
