## Evaluation Report — EVAL_CYCLES=1 (evaluation-5.md)

Reviewed commit 51db4dfd8e09a7834f64c68362d538ae76d443b7 against merge base 960eaee0063e26b36db848b0b3b7bb0917d80b76. This round reviews everything since evaluation-4 (5613d1a32): the squash, the archive, the merge of main, and the last commit.

### Phase 1: Spec Review — PASS

- **Squash.** fddbc8ff9 differs from 5613d1a32 only in four files of the change folder. The code is the same.
- **Archive.** All files moved unchanged. The archived specs match `openspec/specs`, apart from the headings: the two new specs word for word, and in `e2e-slow-lane` the weekly requirement is gone, the nightly ones are in, and "The slow lane fails when the gated tests did not run" stayed.
- **Merge of main.** Our patch and main's patch are the same before and after it. `package.json` holds main's js-yaml bump and our `selftest:nightly` line.
- **Permissions.** No permission line changed in `.github` against main.
- **Task 5.4 is done.** Read from run 52526080763 myself:

| Figure | Docs | GitHub |
| --- | --- | --- |
| `sweep` 1 / 2 / 3 | 16.6 / 11.3 / 9.5 min | 16.63 / 11.33 / 9.45 min |
| `decide`, `nightly-result`, `gather` | 0.3, under 0.1, 4.4 min | 0.3, 0.05, 4.4 min |
| Total | about 42 min | 42.2 min |
| Tests | 251, all green | 86 + 84 + 81 passed, none skipped (guard line of each leg) |
| Start to result | 21 min, one leg waited 10 | 13:01:09 to 13:21:53; `sweep (3)` started at 13:12:21 |
| Counting | 223 job lists, 85 annotation reads | the same, in the job's log |

- **Token.** Both `gather` lines and `decide` say `access: token`, with 85 annotation reads. The condition of design D3.4 is met. `tickets` was skipped on the pull request, as it must be.

### Phase 2: Code Review — PASS

- **Counting budget.** 600 s plus 180 s for the first step is 13 minutes, under the job's 20. A selftest ties the two together.
- **"about 20 minutes, longer when runners are busy"** fits the measured 21 minutes with a waiting leg, and 17 to 18 without.
- **Recorded runs on exactly this code** (REUSE for each, logs read): `selftest:nightly` 108 of 108, `lint`, `format:check`, `check:openspec`, `check:test-rules`.
- **Run by me:** mutations, 80 of 80 shown red; `selftest:ci-main-reuse`, 131 of 131; the release check on this commit from `frontend`: refused.

**The two failures of CI run 52526080864 are not caused by this change.** It changes no file under `backend/` or `frontend/`, and nothing the backend jobs run: in `ci.yml` only two comments and one step of the `frontend` job.

- `SchemaHoldSpec` "should stay Chunked, keep the charge until the last chunk ..." in `backend (4)`: a listed flake.
- `OutboundHeadersNotQuotedSpec` "should never quote a reply header in the log: the Google sign-in exchange" in `backend (0)`: not listed, but the log shows a timing fault in the test. That case sends a bad `WWW-Authenticate` header, while the line it caught is about an illegal `location` header. The `location` cases ran just before it, so their late warning landed in this case's capture.

Issues: none.

### Phase 3: UI Review — N/A

### Overall: PASS

### Non-blocking Suggestions

- No CI run exists yet for this commit. The push starts both workflows again; `gather` then runs with its new limits for the first time.
- Tell the driver about the `OutboundHeadersNotQuotedSpec` case, so it can go on the flake list or get a repair. It is outside this ticket.
- After the merge, with the planted failure: re-run the `tickets` job once. It must say "this run is already recorded" (evaluation-4).
