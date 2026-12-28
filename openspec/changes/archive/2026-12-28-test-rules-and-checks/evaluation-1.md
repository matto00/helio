## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: bc4eb6f30f878ba5e43a6fbfe429c9f5d3fe4fde, base 6c2a8d73f3579ed4ac456217ebba6676525a877a.
Raw probe output: `/home/matt/Development/helio/.concertino/runs/HEL-2305/evidence/evaluator-1-scala-truncated-body.txt`
and `evaluator-1-probes.txt` in the same folder.

### Phase 1: Spec Review — FAIL

- "CI fails on a removed test without a named survivor" does not hold for 92 backend tests (CR 1).
- "CI fails on a new browser test without a label" does not hold for two kinds of new spec file (CR 2, CR 3). C2 says a
  file the check can't read is a failure.
- The six rules match ticket.md: numbers, labels, exceptions and the protected list are unchanged. One example
  weakens rule 3 (CR 5).
- DESIGN.md and MISTAKES.md: searched for themes, Playwright, e2e and browser tests; nothing contradicts the rules.
- Task 3.5 is open on purpose and is not a finding. No e2e spec edits and no product code (C3). Red run committed
  first (C4).

### Phase 2: Code Review — FAIL

Gates: `gate-run.sh check` answers REUSE for lint, typecheck, format:check, the self-test, the parity check and
selftest:ci-main-reuse, all on bc4eb6f30 with exit 0. Read in the logs: self-test `# pass 75 / # fail 0`; hook log 141
suites / 1431 tests (root) and 1417 suites / 14128 tests (frontend), all passed. The counts in the evidence files match
their names (red 64 of 64 failing, each planted fault red, green 75).

What I ran myself:

- The self-test again on a clean detached worktree (pass), then with 16 deliberate faults: 12 red, 4 green (see
  suggestions).
- The check through a real commit hook: partial commit in both directions, `commit -a`, a conflicted merge of main, a
  linked worktree. All correct.
- A real `--depth 2` clone of a pull request merge commit: right finding, and main's own files not blamed. Depth 1 fails
  and names `fetch-depth: 2`.
- Every test file in the tree through the readers: none fails to parse; 25,119 tests read; 28 files with a test name
  read as empty.
- Replays of HEL-2298, HEL-542 and the 60 commits again: 61 and 69 findings, as stated in replay.md.

Issues: CR 1 to CR 6.

### Phase 3: UI Review — N/A

No UI in this ticket. The only `e2e/**` change is a README.

### Overall: FAIL

### Change Requests

1. **A removed backend test can vanish with no finding and no note.** `scripts/check-test-rules/scala-tests.mjs`,
   `bodyFrom` (`const last = ... partner.get(open)`) stops at the first bracket. For `"title" in withServer(x) { fake => ... }`
   the body it stores is only `withServer(x)`. Two unrelated tests with the same wrapper then have the "same body" and
   pair in the fifth round, in the same file or across files, before the 85% / 50% limits are used and without a note.
   - Shown on a real file: in `SqlTlsPostgresSpec.scala` I replaced "be refused with SqlTlsRefusedException and send no
     StartupMessage" by `"draw a border" in withServer(<same argument>) { _ => 1 shouldBe 1 }`. Result: OK, no finding, notes empty.
   - Size: 92 tests in 17 files, among them SqlTlsPostgresSpec, SqlTlsMysqlSpec, CspReportRoutesSpec,
     CspReportIpLimitApiTreeSpec and TwitchMessageSurfaceSpec. These are near rule 6's protected subjects.
   - Fix: while the next token after the matched bracket is `(` or `{`, extend the body over it. I tried this in a
     scratch copy: 75 of 75 self-tests still pass and all replays (HEL-2298, HEL-542, 60 commits) are unchanged.
   - Add self-test cases, red first: a test with a wrapper replaced by an unrelated one with the same wrapper, in the
     same file and in another file.
   - Also print a note when a pair has neither the same file nor the same title (`matching.mjs`, today only
     `!sameBody` prints one), so a chance match on a short body can be seen.

2. **New Playwright files that don't end in `.ts` are not looked at.** `kinds.mjs`, `BROWSER = /^e2e\/.*\.ts$/`.
   `playwright.config.ts` sets no `testMatch` for the `dev` project, so Playwright's default also runs `.spec.js`, `.jsx`, `.tsx`,
   `.mjs`, `.cjs`, `.mts` and `.cts`. An unlabelled `e2e/x.spec.js`, `.tsx`, `.mts` or `.mjs` gives "0 test file(s)
   compared", OK, no note. Make every such ending under `e2e/` the browser kind for files with a test name (keep
   `.ts` for helpers), and add a self-test case.

3. **A new browser file that only calls a shared suite passes the label rule.** `e2e/nav-dark.spec.ts` with
   `describeGlassNav("dark")` holds no test the reader sees. The check passes, and its note speaks only of removals.
   - This is this repository's usual way to add a theme or a size: 27 existing spec files, for example
     `hel1583-glass-nav-dark/-light` and `hel2034-add-source-spacing.phone/.desktop`; HEL-2034 and HEL-2120 added four
     in December. With an existing suite, such a file with a feature name meets no check at all: no label, no loop, no
     name. The same hole takes `const t = test`, `pw.test(...)` and an imported fixture name.
   - Fix: an added file under `e2e/` with a test name in which no test is read fails as `label`, unless a `describe` in
     it carries a listed label. Message: put the call in `test.describe("...", { tag: "@layout" }, () => { ... })`. Add
     red and green self-test cases, and one line in CONTRIBUTING.md under "Answering a finding".
   - Change the note in `collect.mjs` for changed files to say that new tests in it aren't seen either.

4. **The "What the check can't see" list misses gaps that I got through.** Add to CONTRIBUTING.md:
   - a new test that calls an existing helper with a theme or size loop in it;
   - a `while` loop, and a `.map` whose callback isn't written in place or has no `await`
     (`Promise.all(THEMES.map((t) => check(page, t)))`);
   - an existing test that loses its label;
   - a test file that isn't TypeScript, JavaScript or Scala (`backend/project/test_gen_test_suite_weights.py`).

5. **The example of rule 3 shows a way round the limit.** CONTRIBUTING.md:362-363: "one of them has to become a jest
   test or join an existing browser test". A step added to an existing browser test is still browser time that the ticket
   adds, so this softens the rule (C1). End the sentence at "has to become a jest test".

6. **The printed placeholder is accepted as a reason.** `loop-scan.mjs`, `hasReason`: copying the message's own
   `// sweep: <at least three words>` passes. The unfilled `fault` text is already refused; do the same here (refuse a
   reason that starts with `<`) and add a self-test case.

### Non-blocking Suggestions

- Four faults left the self-test green, so these have no case that would catch them:
  - `SAME_TITLE_WORDS` lowered to 0.5 (`similar.mjs`): add a case with half the lines and a title share of 0.5 to 0.8.
  - The survivor lookup in a file the change doesn't touch (`rule-removals.mjs`, `if (!read && kindOf(file) ...`). This
    is the most common real case. It works in my probe, but nothing guards it.
  - The unmerged index guard (`trees.mjs`) and the unreadable blob guard (`git.mjs`).
- A survivor that is itself `.skip`, `.fixme` or `ignore` is accepted. The reader knows the modifier, so this could be
  refused cheaply.
- The parse failure doesn't say whether the base or the head can't be read, and gives no next step. If the base is the
  unreadable side, a lane can't fix it. No file in the tree does this today.
- The gate isolation test (task 3.3) is only stated in a commit message; save its raw output with the evidence.
