import { test } from "@playwright/test";
import { type SweepKind, type Viewport } from "./floor";
import { registerC8Test } from "./c8";
import { registerMaximalTest } from "./maximal";

/** Registers the two heavy sweeps (the every-step-kind C8 hit-area sweep and the MAXIMAL sweep) for one viewport. The
 *  `hel1582-sweep-390.spec.ts` and `-768` files call it with their own size so CI's file-level sharding can place them
 *  apart. At 375 pull requests run only the MAXIMAL sweep (HEL-2299: it opens the same editors with long names, and
 *  the 390 sweep keeps the short ones); the C8 sweep at 375 is nightly (HEL-2306). */
export function registerHeavySweeps(size: Viewport) {
  registerSweeps(size, ["c8", "maximal"]);
}

/** The every-step-kind C8 hit-area sweep alone (the nightly 375 cell). */
export function registerC8Sweep(size: Viewport) {
  registerSweeps(size, ["c8"]);
}

/** The MAXIMAL sweep alone (`hel1582-sweep-375-maximal.spec.ts`). */
export function registerMaximalSweep(size: Viewport) {
  registerSweeps(size, ["maximal"]);
}

function registerSweeps(size: Viewport, kinds: readonly SweepKind[]) {
  test.use({
    viewport: { width: 375, height: 812 },
    isMobile: true,
    hasTouch: true,
    deviceScaleFactor: 2,
  });
  test.describe("HEL-1582 phone pipeline page (live)", () => {
    if (kinds.includes("c8")) {
      registerC8Test(size);
    }

    if (kinds.includes("maximal")) {
      registerMaximalTest(size);
    }
  });
}
