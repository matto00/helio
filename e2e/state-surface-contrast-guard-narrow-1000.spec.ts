import { test } from "@playwright/test";

import { narrowWidths, registerNarrowCells } from "./support/state-surface-contrast-guard-narrow";

// HEL-2110 -- the compact-spine cell: pipeline detail at 1000 px, both themes. One of the
// `state-surface-contrast-guard-*.spec.ts` parts (its own file so the heaviest narrow part does not grow and CI's
// file-level sharding can place it on any leg); the rationale lives in support/state-surface-contrast-guard-narrow.ts.

test.describe("HEL-866 state-surface contrast guard (compact spine at 1000px)", () => {
  test.describe.configure({ mode: "parallel" });
  test.setTimeout(120_000);
  registerNarrowCells(narrowWidths(1000));
});
