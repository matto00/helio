# HEL-2143: e2e flake: hel2078-overview-widths:162 measures the pipelines table at 699 px instead of 700

## Description

`e2e/hel2078-overview-widths.spec.ts:162`, "each table keeps its base geometry", failed at least 5 times on 2026-12-13
and 12-14, at 375 and 390 px, on PR and main CI. Every time it passed on rerun.

The failing check: `pipelines table width relative to its scroller`, `expect(...).toBe(700)`, received `699`. Main run
49274492371 (ac5ad0d1b), job 151600964821, failed it at both widths.

An exact `toBe` on a pixel width fails whenever layout lands on a fractional pixel.

The owner unparked it on 2026-12-17 to fix before the release cut: it now fails on most e2e runs (main after HEL-2172,
HEL-1875's PR twice, HEL-450's PR twice).

## Acceptance criteria

- Find why the width is sometimes fractional, for example a sub-pixel scrollbar or a fractional container width, and
  say which it is.
- Fix the cause. If the fraction is inherent, compare with a stated tolerance that still fails on a real geometry
  change, and show that with a mutation.
- The spec passes `--repeat-each=20` at 375 and 390 px with 2 workers.
