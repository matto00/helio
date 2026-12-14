import fs from "fs";
import path from "path";

import { expectTapExpander, findMediaBlock } from "../../../shared/ui/tapTargetTestUtils";

// HEL-2041 D4 -- the Details toggle clears the 44px touch floor through the shared expander pattern (jsdom has no
// layout; rendered geometry is asserted in e2e/hel2041-tool-step-sentences.spec.ts).
const css = fs.readFileSync(path.join(__dirname, "ToolCallIndicator.css"), "utf-8");

describe("ToolCallIndicator.css", () => {
  it("gives the Details toggle a 44px ::after expander on touch viewports", () => {
    expectTapExpander(
      findMediaBlock(css, "max-width: 768px), (pointer: coarse"),
      ".tool-call-indicator__toggle",
    );
  });

  it("styles keyboard focus with :focus-visible", () => {
    expect(css).toMatch(/\.tool-call-indicator__toggle:focus-visible\s*\{/);
  });

  it("sets the sentence in the body font, not mono", () => {
    const at = css.indexOf(".tool-call-indicator__label {");
    const body = css.slice(css.indexOf("{", at) + 1, css.indexOf("}", at));
    expect(body).not.toMatch(/font-mono/);
  });
});
