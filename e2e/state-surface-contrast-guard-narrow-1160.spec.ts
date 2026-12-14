import { test } from "@playwright/test";

import { narrowWidths, registerNarrowCells } from "./support/state-surface-contrast-guard-narrow";

// HEL-2119 -- the mid-width cell: pipeline detail at 1160 px (regular spine rows + the Output disclosure), both
// themes. One of the `state-surface-contrast-guard-*.spec.ts` parts (its own file so CI's file-level sharding can place
// it on any leg); the rationale lives in support/state-surface-contrast-guard-narrow.ts.

test.describe("HEL-866 state-surface contrast guard (mid-width disclosure at 1160px)", () => {
  test.describe.configure({ mode: "parallel" });
  test.setTimeout(120_000);
  registerNarrowCells(narrowWidths(1160));
});
