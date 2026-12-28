## Standing Constraints

- [C1] The rules text is the owner's: no number changed, no rule added, no rule softened.
- [C2] The check never passes silently: a diff, file or setting it can't read is a failure that names the fix.
- [C3] No e2e spec edits, no product code, no enforcement of the two time limits, no empty settings for later.
- [C4] Red first: commit the raw self-test output of the failing state (as .txt) before the code that makes it green.

## 1. ### Backend (tooling)

- [x] 1.1 Add the self-test cases for trees, matching and the four rules; save the red run as evidence (C4)
- [x] 1.2 Add `test-rules.json` and the settings reader, with the CONTRIBUTING.md agreement check (D2)
- [x] 1.3 Add the tree selection: CI, main, local index, merge in progress, `--base/--head` (D3)
- [x] 1.4 Add the TypeScript and Scala test readers and the matching of moved and reworded tests (D4)
- [x] 1.5 Add the four rules: labels, file names, loops, removals, with messages that say how to answer (D5-D8)
- [x] 1.6 Add the npm scripts, the two hook lines and the CI wiring with `fetch-depth: 2` (D10)

## 2. ### Frontend (texts)

- [x] 2.1 Write `## Test rules` in CONTRIBUTING.md: six rules, six examples, what is new, how to answer, limits (D1, D8)
- [x] 2.2 Correct the contradicting texts: `@prod-build` section, `e2e/README.md`, the comment at `playwright.config.ts:34`, the Pre-Commit list; read DESIGN.md and MISTAKES.md for others and list what was searched

## 3. ### Tests

- [x] 3.1 Run the self-test green, and one planted fault per check red; save the raw output
- [x] 3.2 Replay HEL-2299, HEL-542, HEL-2288, HEL-2298 and the last 60 commits of main; read and sort every finding (D9)
- [x] 3.3 Time the check and the self-test together (under 10 s) and run the gate isolation test (D10)
- [x] 3.4 Run lint, format, `check:precommit-ci-parity`, `selftest:ci-main-reuse` and `check:ci-complete-needs`; commit with the hook on
- [x] 3.5 In the merge from main that brings HEL-2298: keep `check:test-rules` above the report-only exit, add it to `ALWAYS_RUN` with its self-test case, and re-run the parity check and self-test (done when the driver gives the slot)

## 4. Owner decision: the `behaviour removed` note

- [x] 4.1 Add the self-test cases for the note, red first; save the red run (`evidence/red-note.txt`)
- [x] 4.2 Accept `behaviour removed` entries, print every accepted one, offer both answers in the failure message (D8)
- [x] 4.3 Plant one fault each for the printed note, the empty note and the unanswered removal; save the red runs (`evidence/fault-note-*.txt`)
- [x] 4.4 Say it under rule 6 and in the notes of CONTRIBUTING.md; update ticket, design, proposal and spec delta
