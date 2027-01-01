import { readFileSync } from "fs";
import { join } from "path";

import {
  expectTapExpander,
  findMediaBlock,
  findRuleBody,
} from "../../../shared/ui/tapTargetTestUtils";

const css = readFileSync(join(__dirname, "AlertsPage.css"), "utf8");
const touch = findMediaBlock(css, "max-width: 768px), (pointer: coarse");

describe("AlertsPage touch targets (DESIGN.md §3)", () => {
  it("gives the buttons and the rule-name link a 44 px target, the link in both directions", () => {
    expectTapExpander(touch, ".alerts-page__button");
    expectTapExpander(touch, ".alert-row__name--link");
    const expander = findRuleBody(touch, ".alert-row__name--link::after");
    // At least 44 px each way, and never smaller than a wrapped name.
    expect(expander).toMatch(/width:\s*max\(100%,\s*44px\)/);
    expect(expander).toMatch(/min-height:\s*100%/);
  });
});
