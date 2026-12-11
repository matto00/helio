import fs from "fs";
import path from "path";

import {
  expectTapExpander,
  findMediaBlock,
  findRuleBody,
} from "../../../shared/ui/tapTargetTestUtils";

// DESIGN.md section 3 "Control metrics": a painted button keeps its `--control-*` height and reaches the 44 px floor
// through the `::after` expander (shared/ui/tapTarget.css), never `min-height: 44px`. jsdom has no layout, so this
// guards the stylesheet source; the measured heights are in e2e/hel2035-resource-folders-layout.spec.ts.
const css = fs.readFileSync(path.join(__dirname, "FolderCreateControl.css"), "utf-8");

describe("FolderCreateControl.css (HEL-2035)", () => {
  it("never inflates the painted button with min-height: 44px", () => {
    expect(css).not.toMatch(/min-height:\s*44px/);
  });

  it("reaches the 44 px touch floor through the gated ::after expander", () => {
    expectTapExpander(
      findMediaBlock(css, "max-width: 768px), (pointer: coarse"),
      ".folder-create-control__btn",
    );
  });

  it("has a medium variant at the page buttons' height and type size (Connectors)", () => {
    const body = findRuleBody(css, ".folder-create-control__btn--md");
    expect(body).toMatch(/height:\s*var\(--control-md\)\s*;/);
    expect(body).toMatch(/font-size:\s*var\(--text-sm\)\s*;/);
  });
});
