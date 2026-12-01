# HEL-1908: Flaky e2e: hel1587-public-viewer-layout sub-pixel x assertions (:211, :259)

## Description

`e2e/hel1587-public-viewer-layout.spec.ts` has failed on PRs that changed no frontend or backend code:

* `:211` (light theme) on HEL-1163, PR matto00/helio#1296. `expect(md.x).toBeGreaterThan(out.x + out.width - 2)`
  received 729.23 but needed more than 729.625.
* `:259` (dark theme) earlier in the same batch.

Both are position checks, which points to layout timing or rounding, not a product defect. Lanes treat both lines as
known flake candidates.

Premise correction (orchestrator, premise validation): line 211 is the `test(...)` declaration both theme variants
share; line 259 is the md-breakpoint assertion inside it (CI stack `:259:18`). The lg assertion at line 303 has the same
shape and the same risk. The failing value is NOT a sub-pixel miss of the at-rest geometry: md.x was 2.4 px LEFT of the
output cell's right edge, where at rest it sits one grid gutter to the right of it, so the measurement was ~one gutter
away from the settled position.

## Acceptance criteria

* Find out why the measured x differs between runs (for example a measurement taken before layout settles, or
  fractional grid widths), with a probe that confirms the cause (systematic-debugging law).
* Make the assertions deterministic without weakening what they prove. No tolerance widened to hide a real overlap; a
  tolerance only if justified from the layout math. Prove it with repeated runs at CI's worker count (2 Playwright
  workers).
* Remove the two lines from the lanes' flake list once fixed (the PR description states they are cleared).
* If the cause is a real product layout defect (cells overlap at rest), escalate it as a product call instead of
  changing the test.
