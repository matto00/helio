## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: df371331fd0eeed81a3080175bb5fcb146a51996, base 6c2a8d73f3579ed4ac456217ebba6676525a877a.
Raw probe output: `/home/matt/Development/helio/.concertino/runs/HEL-2305/evidence/evaluator-2-probes.txt`.

### Phase 1: Spec Review — PASS

- The six rules in CONTRIBUTING.md match ticket.md: same numbers, labels, exceptions and protected subjects. The only
  change inside the rules is the end of rule 3's example, as asked in evaluation 1.
- The spec, design and "can't see" list describe the new behaviour. Task 3.5 is open on purpose.

### Phase 2: Code Review — PASS

Change requests of evaluation 1, each checked with my own probes:

1. Scala bodies: fixed. The TLS and tenant examples now fail as removals, in the same file and in another file. Of the
   12,774 tests in the tree with a string title, no body is cut short any more. A pair that shares neither file nor title prints a note.
2. Playwright endings: fixed. `.js`, `.tsx`, `.mts` and `.mjs` specs without a label fail.
3. Suite-calling specs: fixed. An added spec in which no test is read fails as `label`, and the message shows the
   `describe` that answers it. `const t = test`, `pw.test` and an imported fixture name are caught too.
4. The "can't see" list names all the gaps I had listed.
5. Rule 3's example: fixed.
6. The copied `// sweep: <at least three words>` is refused.

The suggestions are done as well: a skipped survivor is refused, a base file that can't be read warns instead of locking
the lane out, and the four faults that left the self-test green now have cases. The evidence files show each fault red.

Gates on df371331f: lint, format:check, typecheck, the self-test, the parity check with its self-test and
selftest:ci-main-reuse all exit 0. The hook log shows 107 self-test cases, 1431 root and 14128 frontend jest tests, all
passed. I re-ran the check and its self-test: 107 of 107, 5.7 s together (limit 10 s).

Replays, run again: HEL-2298 61, HEL-542 69, HEL-2288 6, HEL-2299 2. The last 60 commits of main give the same 142
findings as before, line for line.

Issues: none.

### Phase 3: UI Review — N/A

No UI in this ticket.

### Overall: PASS

### Non-blocking Suggestions

- `rule-suites.mjs`, `movedEntries`: an entry that left a file can be claimed by more than one new file, and the other
  arguments aren't compared. Moving `"mfa"` out of one group into both `suite("light", ["mfa"])` and
  `suite("dark", ["mfa"])` passes, so a second theme can be added this way. Let each entry that left excuse one new
  entry only, or list the gap.
- `scala-tests.mjs`, `bodyEnd`: three forms are still cut short: `in new Fixture with Other { ... }`,
  `in withServer(x).run { ... }` and `in try { ... } finally { ... }`. No test in the tree has one today, but a new one
  would bring the silent pairing back. Going on while the next token is on the same line would close it.
- CONTRIBUTING.md says "A moved or split file is left alone". A split that moves the tests into a new shared suite is
  still asked for a label (87cf01a5f: 5 files, d8cdfb460: 2). One `describe` line answers it, but "usually left alone"
  would be more exact.
