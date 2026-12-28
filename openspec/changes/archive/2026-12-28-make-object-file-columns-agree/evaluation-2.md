## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Second evaluation: the combination of HEL-2284, HEL-2266 and HEL-2300 on main 6240aa146 (PR #1608). The three tickets' own reviews are not redone.
Reviewed commit: aa718f6251472047632c24237f5a34c172885658. Since the tested code (156517170) only `changed-files.md` differs. Base resolved live: 6240aa146.

### Phase 1: Spec Review — PASS
Issues: none.

- **Merges.** Redoing each merge with git (`--remerge-diff`) gives the committed tree for `4f67eb444`, `e2c781eb6` and `156517170`, apart from the
  added `removed-tests.json`. `e9dcc42c0` differs only in the one conflict, `SourceReadLimits.isLimitError`: its result keeps
  `GoogleSheetsMessages.isMessage` (whose set still holds the Sheets off text) and `FileSourceMessages.isMessage`.
- **#1608.** Of its files, only the API contract skill and `e2e/README.md` differ from main, and both only gain this branch's lines. Its four source files are main's.
- **Specs.** The three changes validate with `--strict`. No two of them, nor #1608, change the same spec file.
- **Texts.** HEL-2266 matches its texts whole or by a fixed numbered form, and none equals a `FileSourceMessages` text. No contradiction found.

### Phase 2: Code Review — PASS
Issues: none blocking.

- **Suite.** `batch-full-0` to `batch-full-5` are REUSE on this code: 1,566 suites, 16,708 passed, 0 failed, 27 canceled. All gate records match their logs
  by sha256, and the other counts in `changed-files.md` match theirs (244 suites and 2,357 tests; 48; 19; 70 of 70 checks).
- **`check:test-rules`, as CI runs it.** I built the merge commit CI would see (main first, this branch second) in a throwaway worktree and ran the
  npm script with `CI=true`: OK, 102 files compared. With `removed-tests.json` taken out it fails with exactly the three removals, so the note is what
  satisfies it. The check, its settings, the hook, the workflow, `package.json` and `CONTRIBUTING.md` are unchanged from main.
- **`removed-tests.json`.** All three notes are true. I planted both named faults again on the merged code (S3 spec): fault 9 turns the same-hash and
  too-long survivors red, fault 6 turns the "past row 100" survivor red. Both reversed. Each survivor covers its removed case and more.

### Phase 3: UI Review — PASS (the unexplained browser failure)

**Not a race of the cookie sign-in. The machine's network changed while the page was loading.** What is shown and what is inferred:

- **Shown: the same symptom, with its cause.** I repeated "sign in, open `/sources`, click Add source" 120 times (60 by cookie, 60 by form, 2 workers).
  One failed: the page stayed blank at `/sources`, because Chromium aborted the dev server's module requests with `ERR_NETWORK_CHANGED`. The app never
  started, and nothing reloads it. No request answered 4xx or 5xx.
- **Shown: the sign-in method does not matter.** With one module request cut on purpose while `/sources` loads, the page stays blank and has no button after
  either sign-in.
- **Shown: the original failure coincides with such a change.** That test's user was created at 12:14:58.28. The system journal records an
  IPv6 address and route leaving `wlan0` at 12:15:00.29, while the first `/sources` load was due.
- **Inferred:** that the original run had the same browser error. Its trace was overwritten, so this rests on the timing and the identical symptom.
- **Not shown:** what triggered my own failure; the journal has no entry at that moment. It was in the cookie half, but one case in 120 says nothing
  about the method; the cut test does.

The failing command itself passed again on freshly started servers (14 of 14), and `hel564` beside the Sheets form spec passed 12 repeats
(84 of 84 in all). Database `helio_hel2284` throughout. The probe spec is removed, the servers are stopped, and the runs' throwaway users were deleted.

### Overall: PASS

### Non-blocking Suggestions
- `changed-files.md` says why `hel564` timed out "is not established". It can now say: most likely a network change on the machine
  (`ERR_NETWORK_CHANGED`), reproduced once with that error, not the sign-in.
- `MISTAKES.md` does not mention this trap: on this machine a Wi-Fi address change blanks a dev-server page for good and looks like a missing button.
  A line there would save the next lane the same hunt.
- Still open from evaluation 1, all minor: the two Parquet cases could share a file (about 4 s), and `fault-10` no longer applies.

Evidence (scratch `HEL-2284/`): `eval-pw-cold.txt`, `eval-pw-rep1.txt`, `eval-pw-probe.txt`, `eval-pw-cut.txt`, `pw-probe-shots/`, `eval2-fault-*.txt`.
