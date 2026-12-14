import fs from "fs";
import path from "path";

import { expectTapExpander, findMediaBlock } from "../../../shared/ui/tapTargetTestUtils";

// HEL-2042 D6 -- the "Show details" toggle clears the 44px touch floor through the shared expander pattern (jsdom has no
// layout; rendered geometry is asserted in e2e/hel2042-proposal-review-summary.spec.ts).
const css = fs.readFileSync(path.join(__dirname, "ReviewDetails.css"), "utf-8");

describe("ReviewDetails.css", () => {
  it("gives the toggle a 44px ::after expander on touch viewports", () => {
    expectTapExpander(
      findMediaBlock(css, "max-width: 768px), (pointer: coarse"),
      ".review-details__toggle",
    );
  });

  it("styles keyboard focus with :focus-visible", () => {
    expect(css).toMatch(/\.review-details__toggle:focus-visible\s*\{/);
  });

  it("scrolls the raw JSON inside the modal instead of widening it", () => {
    expect(css).toMatch(/overflow-x:\s*auto/);
  });
});
