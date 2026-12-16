// HEL-1715: static source guards for the banner's CSS (jsdom evaluates no layout or media queries, so these read the
// source, like the other `*.css.test.ts` guards). DESIGN.md §3: the 32px buttons clear the 44px touch floor through the
// sized ::after expander, and the touch-gated gaps reach the tiling point (2 x 6px = 12px) so hit regions never overlap.

import fs from "fs";
import path from "path";

import {
  expectTapExpander,
  findMediaBlock,
  findRuleBody,
} from "../../../shared/ui/tapTargetTestUtils";

const css = fs.readFileSync(path.join(__dirname, "EmailVerificationBanner.css"), "utf-8");

describe("EmailVerificationBanner.css", () => {
  const touch = findMediaBlock(css, "max-width: 768px), (pointer: coarse");

  it("gives both buttons the sized ::after expander under the touch gate", () => {
    expectTapExpander(touch, ".email-verification-banner__send");
    expectTapExpander(touch, ".email-verification-banner__dismiss");
  });

  it("reaches the tiling gap between the buttons and between wrapped rows", () => {
    expect(findRuleBody(touch, ".email-verification-banner__actions")).toMatch(
      /gap:\s*var\(--space-3\)/,
    );
    expect(findRuleBody(touch, ".email-verification-banner")).toMatch(
      /row-gap:\s*var\(--space-3\)/,
    );
  });

  it("wraps a long address instead of widening the row", () => {
    expect(findRuleBody(css, ".email-verification-banner__address")).toMatch(
      /overflow-wrap:\s*anywhere/,
    );
  });
});
