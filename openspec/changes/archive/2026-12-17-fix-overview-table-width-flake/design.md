## Context

See proposal.md (Why). The failing test (`e2e/hel2078-overview-widths.spec.ts`, "each table keeps its base geometry",
HEL-2097 owner item 3) guards one thing: with no folders, a folder-only rule must not leak into the sources, pipelines
or connectors table at 375/390 px. It reads `table.offsetWidth` (an integer, rounded) and compares the pipelines table
with an exact `700`.

Facts read from the tree (orchestrator, before planning):

- `frontend/src/features/pipelines/ui/PipelinesPage.css`: `.pipeline-list-table { width: 100% }` and
  `white-space: nowrap` on columns 3-6 (Status / Last Run At / Rows Written / Updated). There is no `min-width: 700px`
  anywhere in `frontend/src` (only the connectors table has `min-width: 880px`, `ConnectorsPage.css:42`). So the
  spec's comment calling 700 a "base min-width" is wrong: 700 is the table's intrinsic (content) width.
- `PipelineListTable.tsx:217-243` renders "Last Run At" and "Updated" with `formatRelativeTime(..., now)`, which
  returns wall-clock text ("just now", "N seconds ago", "1 minute ago").
- HEL-1026 (adf06228a) changed only a comment in `PipelineListTable.css` (`position: relative` was already there), so
  it cannot be the pipelines cause; the first failures (12-13) predate it.

## Goals / Non-Goals

**Goals:** a named, measured cause; a fix at the cause; the spec passes `--repeat-each=20` at 375 and 390 px with 2
workers; the test still fails on a real geometry leak (mutation shown).

**Non-Goals:** other flaky tests; changing the relative-time wording or the column set.

## Decisions

### D1. Probe before fixing (systematic-debugging law)

Hypothesis H1 (leading): the table's intrinsic width depends on the relative-time text, which depends on how many
seconds passed between seeding and measuring ("just now" vs "5 seconds ago" vs "12 seconds ago"), and on proportional
digit widths. Alternatives to rule in or out with evidence: H2 a sub-pixel scrollbar gutter on the scroller; H3 a
fractional scroller/content width from padding or rem maths; H4 web-font load timing (fallback font measured before
the real font arrives).

Probe: log, per measurement, the table's `getBoundingClientRect().width` (unrounded), the scroller's
`getBoundingClientRect().width` and `clientWidth`, the text of every nowrap cell in the first row,
`document.fonts.status`, and the computed `font-family` actually used. Then a direct experiment: render the same page
with the clock pinned (Playwright `page.clock`) to two different elapsed times (e.g. 1 s and 12 s after the seeded
timestamps) and show the width changes with the text alone. The red run is the unmodified spec at
`--repeat-each` high enough to fail locally, saved whole by the runner and committed as `.txt` before any fix.

### D2. Fix at the cause, chosen by the probe result

- If H1 holds: the table is content-sized by design (nowrap columns + horizontal scroller is the intended phone
  behaviour, F-134), so no product CSS is wrong. The cause is the test's non-deterministic input: wall-clock text.
  Fix: make the measured content deterministic in the test, by pinning the page clock to a fixed instant relative to
  the seeded rows before the pipelines page renders (Playwright's `page.clock.setFixedTime` / `install`), and
  correct the comment that calls 700 a min-width. The expected value is then re-measured under that fixed clock
  (it may not be exactly 700) and stated with its derivation. `offsetWidth` stays an exact compare only if the
  pinned width is shown to be stable across the repeat run; otherwise compare the unrounded
  `getBoundingClientRect().width` with a stated tolerance (D3).
  Rejected alternative: giving the pipelines table a `min-width: 700px` in product CSS. It would change product
  geometry to fit a test, and could hide a real leak (a rule shrinking content would no longer show).
  Rejected alternative: a blanket `toBeCloseTo` on the existing wall-clock measurement. It masks the cause and a
  wider text change ("59 seconds ago" vs "just now") can exceed any tight tolerance anyway.
- If H2/H3/H4 holds instead: the executor stops, records the evidence, and the orchestrator revises this design (a
  product CSS fix needs its own decision and possibly a spec delta) before any implementation code.

### D3. Tolerance only if the fraction is inherent

If a residual sub-pixel fraction remains with deterministic content, use the unrounded width with a tolerance of
`<= 1 px` and state why. Mutation proof either way: apply a real geometry change (e.g. a temporary rule widening the
pipelines table, as the folder-only 840 px leak did, and one narrowing it by a few px) and show the assertion fails;
revert the mutation.

### D4. Probe outcome (recorded in cycle 2)

- H1 holds and is the main cause: the label sets the width. CI's 699 is the "7 seconds ago" label (evaluator probe;
  single-digit labels are not all 700). The executor's first probe never measured 4 or 7 s.
- H4 (font load state) is a second contributor and was NOT ruled out by the first probe, which measured only after the
  font had loaded: in the fallback face "5 seconds ago" is 705 px, in the web font 700. The test therefore also waits for
  the table's primary web font to be loaded (`document.fonts.check` on the cell's first family; the `... Fallback`
  metric faces stay "unloaded" by design, so the whole stack cannot be checked) before reading any width. Proof: with
  font requests aborted the wait fails (evidence/mutation-block-fonts.txt).
- H2 and H3 are ruled out (scroller rect, clientWidth and scrollWidth stable).

## Risks / Trade-offs

- [Pinning the clock affects other page timers (polling, `useNow`)] → install the clock only in this no-folder test,
  use a fixed time (not a paused clock) if pausing timers stalls loading, and confirm rows still render.
- [The expected width changes from 700] → state the new number and how it was measured; the sources (`= wrapper`)
  and connectors (`880`) expectations stay unchanged unless the probe shows they share the cause.
- [Local runs never fail] → fall back to direct unrounded measurement across elapsed times (D1 experiment) as the
  red evidence, and say so.

## Planner Notes

- Self-approved: test-only fix if H1 holds (no spec delta, `skip_specs: true`). Anything touching product CSS
  re-opens the plan.
- Driver claims checked: HEL-1026 is not the pipelines cause (comment-only change there); "700 base min-width" is a
  wrong comment.
