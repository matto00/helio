## Standing Constraints

- [C1] Red first: the failing browser check runs on today's code and its raw output is committed as `.txt` before any implementation code.
- [C2] No real Snowflake or BigQuery call; no flag turned on in a committed file; `/sample` is answered by the test.
- [C3] At most 45 seconds of new browser test time; no new e2e file; one theme, one width in the permanent check.

## 1. Reproduce (before any code change)

- [x] 1.1 In the running app at 390x844 and 320x568, on a pipeline with a joined BigQuery source, measure the "Read a sample" and pill rectangles over the scroll range; save the numbers and one screenshot per size. Confirm or correct the root cause in design.md.
- [x] 1.2 List the other body controls that pass under the pills on the three tabs and in the draft state; note overlaps seen on other pages without fixing them.
- [x] 1.3 Extend the 390px test in `e2e/hel2288-billed-samples-on-request.spec.ts` per D3; run it on today's code; commit the raw red output as `.txt` under `evidence/` in this change.

## 2. Fix

- [x] 2.1 D1: put the bar in the layout (`PipelineMobile.rows.css`, `PipelineMobile.layout.css`) and correct every comment that calls it floating or measured (`MobilePipelineActions.tsx` header, the CSS headers, the draft-slot and HEL-1661 "pending" comments, the hel1582 and hel1685 specs).
- [x] 2.2 D2: remove the height plumbing from `MobilePipelineActions.tsx`, its allowlist entry in `scripts/check-tokens.mjs` and its two jest checks; replace the hel1582 clearance test's mutation and show the new one fails that test's assertion.
- [x] 2.3 Update the phone pipeline entry in DESIGN.md, replacing the old text.
- [x] 2.4 D5: move the phone status strip inside the tab body; keep or extend the existing jest coverage of the strip on the phone (mounted once, on every tab, before the tab content).
- [x] 2.5 D6: the bar as a wrapping, end-aligned row, so the draft chip shares the pills' line at 667px and stays above them at 430px and below.
- [x] 2.6 D4: the two helio-mcp texts; re-check for a third.

## 3. Verify

- [x] 3.1 The extended check is green; a mutation that makes the bar absolute again turns it red; a mutation that hides a pill or the button turns the non-vacuous checks red.
- [x] 3.2 The e2e specs named in design.md's risks pass, and the frontend and helio-mcp jest suites, lint, type checks and formatting.
- [x] 3.3 Look at Steps, Preview and Runs, idle, with a draft, and as a viewer, at 390 and 320 in both themes, with a billed pipeline that shows the status strip; check D6's acceptance (which covers D1 and D5) (body height, each "Read a sample" fully visible at some position, bar bottom at or above nav top) at 390x844, 320x568 and 667x375, with and without a draft; save screenshots and numbers in the ticket's scratch folder.
- [x] 3.4 Delete the rows the hand checks created, by exact id.
