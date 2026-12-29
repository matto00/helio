## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed commit bdc7096a2b9d1567059197d3525d5502d983ecbd against live base 960eaee0063e26b36db848b0b3b7bb0917d80b76 (`main` has not moved since the merge). Job logs were read from GitHub, read-only.

### What I verified (with evidence)

**Changes since round 2 (34b9f5dce)**

- `git diff 34b9f5dce 298117ca5` outside `openspec/` is empty: squash and archive changed no code.
- The merge of `main` brought in only the dependency bump: `package.json`, `frontend/package.json` and three lock files. The Playwright version is the same.
- 51db4dfd8 changes a time limit, a budget, a message, the docs and their selftests. bdc7096a2 adds only evaluation-5.md.
- No `permissions` line in `.github` differs from `main`.

**The real run, 52526080763**

- It tested 69d818ca, the merge of 298117ca5 into 960eaee00, so it includes the dependency bump. The three `sweep` jobs passed 86 + 84 + 81 = 251 tests, and the guard says 0 skipped in each.
- **Token.** `decide` and both `gather` steps say `access: token`. The client answers `token` only when no request fell back to anonymous, so all 85 annotation reads worked with the job's own token and no wider permission. The token is masked in the logs.
- **Cost.** GitHub's job times are 0.3, 16.6, 11.3, 9.5, 0.05 and 4.4 minutes, 42.2 together. The docs table matches, and so do its browser times (14.4, 8.9 and 7.1 minutes). `sweep (3)` waited until 13:12:21. The result came at 13:21:53, 21 minutes after the start.
- **Counting.** The step ran from 13:22:10 to 13:26:15, 245 s. The old 300 s limit was tight. The new 600 s plus 180 s is 13 minutes, under the job's 20, and a selftest ties them together.
- **Hand-over file.** I downloaded the run's `nightly-findings` and gave it to `tickets.mjs` without a key: "nothing to report", exit 0. It holds run numbers and job names only.

**Checks on this commit**

- `selftest:nightly`: run by me, 108 of 108. It also ran in the `frontend` job of CI run 52526080864, which passed.
- Mutations: evaluator's log read, 80 of 80 shown red. The recorded `lint` and `check:openspec` runs exit 0 on this code.
- Release check: this commit is refused from the `frontend` folder (exit 1, naming the commit, the command, the time and the override). `origin/main` passes as older than the check. The override prints what was skipped and the reason. I did not run `cut-release.sh`.

**The two failed backend tests of run 52526080864 are not from this change** (it touches nothing under `backend/`)

- `SchemaHoldSpec`, "should stay Chunked ...": a listed flake.
- `OutboundHeadersNotQuotedSpec`, "the Google sign-in exchange": the log line it caught is about an illegal `location` header, written at 13:16:19.233, just as the "malformed Location" cases ended. It is a late line from the test before, as evaluation-5 says.

**Ticket**

| Line | Evidence |
| --- | --- |
| Nightly run with the copies, skipped when `main` is unchanged | Real run above; `decide` selftests; round 2's live reads |
| A red night opens or extends one ticket | Selftests against the fake Linear server; round 2's 150 made-up weeks |
| The release script refuses, explains, can be overridden | Run above |
| Two fail-then-pass events open a repair ticket | Selftests and mutations; the real reads above |
| Nightly cost written down | `docs/nightly-browser-checks.md`, checked above (see note 1) |
| No key value in logs | Only the `tickets` job uses the key, and it was skipped on the pull request, as it must be |

The four parts under "Checked after the merge" are open by the owner's decision and are not counted here.

**UI:** no product UI file changed.

### Verdict: CONFIRM

No blocking finding. The merge still needs a green CI run on the pushed commit: GitHub has 298117ca5, whose `ci-complete` is red.

### Non-blocking notes

None of these is worth another round before the merge.

1. **The written cost leaves out the spare start.** A normal night has two scheduled starts. The skipped second one still runs `decide` and `gather`, about 5 more runner minutes, so a night costs about 47, not 42. Smallest fix, one sentence under the cost table: "The second, skipped start adds about 5 minutes."
2. **Three starts within an hour come close to GitHub's request limit.** One `gather` makes at least 313 requests (223 job lists, 85 annotation reads, the run lists). GitHub documents 1,000 an hour per repository for the job token, and `ci.yml`'s reuse check draws on the same number. The planting steps in the docs need up to three starts.
   - Past the limit, `gather` fails with a message. The red-night part runs first and still files at least the run's link. CI on `main` would do its full work instead of reusing a result.
   - I did not measure this. Smallest fix: one line in the planting steps, "leave an hour between the second and third start".
3. **No real annotation of ours exists yet.** Every browser job of both runs passed, so the reporter printed nothing on GitHub. The real reads prove access, not that GitHub returns our title and message unchanged. The planted failure is the first proof: check that its ticket names the test, not only the job.
4. **From round 2, still to do after the merge:** re-run the `tickets` job once after the planted failure. It must say "this run is already recorded".
5. **For the driver:** `OutboundHeadersNotQuotedSpec` is not on the flake list. It needs an entry or a repair, outside this ticket.
