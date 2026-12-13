import fs from "fs";
import path from "path";

import {
  expectTapExpander,
  findMediaBlock,
  findRuleBody,
} from "../../../shared/ui/tapTargetTestUtils";

// HEL-2097. Jest stubs CSS, so this reads the source. The in-place table picker's compact options and Cancel meet the
// 44px floor by a centred `::after` expander under the touch gate (the real hit extent on both axes is bisected by
// `e2e/hel2097-move-picker-hit-areas.spec.ts`), and the phone sheet group is excluded from every one of those rules.
const css = fs
  .readFileSync(path.join(__dirname, "FolderedTableBodies.css"), "utf-8")
  .replace(/\/\*[\s\S]*?\*\//g, "")
  .replace(/\s+/g, " ");
const block = findMediaBlock(css, "max-width: 768px), (pointer: coarse");

const GROUP = ".folder-table__pin .dashboard-list__move:not(.move-picker__group--sheet)";
const OPTION = `${GROUP} .dashboard-list__move-option`;
const CANCEL = `${GROUP} .dashboard-list__delete-cancel-btn`;

describe("table picker hit areas (CSS source)", () => {
  it("options and Cancel carry the centred 44 x 44 expander", () => {
    expectTapExpander(block, OPTION, "square");
    expectTapExpander(block, CANCEL, "square");
  });

  it("never paints a 44px box on the compact controls", () => {
    expect(css).not.toMatch(/\.dashboard-list__move-option[^{]*\{[^}]*min-(width|height):\s*44px/);
    expect(css).not.toMatch(
      /\.dashboard-list__delete-cancel-btn[^{]*\{[^}]*min-(width|height):\s*44px/,
    );
  });

  it("raises the group's gap to the tiling point under the same gate", () => {
    expect(findRuleBody(block, GROUP)).toMatch(/gap:\s*var\(--space-5\)\s+var\(--space-3\)\s*;/);
  });

  it("excludes the phone sheet group from every compact rule", () => {
    for (const selector of block.match(/[^{}]+(?=\{)/g) ?? []) {
      if (selector.includes(".dashboard-list__move")) {
        expect(selector).toContain(":not(.move-picker__group--sheet)");
      }
    }
  });
});
