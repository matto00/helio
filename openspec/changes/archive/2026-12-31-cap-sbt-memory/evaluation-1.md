## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed at cac8d0b70f83cf455dbee95bf202abd1a22c6e41, against base 1ca8d3fcd2171c60f0629a7d2b13ef58d5bf698f.

### Phase 1: Spec Review — PASS

| Criterion | Result |
| --- | --- |
| A plain `sbt` in `backend/` has a cap set in the repo, with measurements for the compile and the full suite | Met. Four plain sbt runs of mine printed `6442450944`. Compile and suite figures are in D2. |
| A one-off override works and is documented | Met: `-J-Xmx` and `JAVA_TOOL_OPTIONS`, for all four runner versions in the matrix |
| `CLAUDE.md`, `CONTRIBUTING.md` and `MISTAKES.md` are true | Met, see Phase 2 |
| The webhook spec no longer fails on a slow database | **Partly met, and stated honestly.** The three cases the owner named are done. "5,000 chunked bytes" can still fail. |

- **Criterion 4:** the limit is written in `ticket.md` (as an open question), `proposal.md`, design D5 and the spec's own comment. None of them claims an owner answer. The PR text must say it too.
- **C1 (no fourth tolerated case):** honoured. `mayClose` is false by default and is set only on the three entries of `closable`. The committed mutation that holds the database for the fourth case fails with `Connection reset`, so it is still strict.
- **"Only a fourth case has the fault":** I checked this. With the database also held for the 4,097-byte, one-megabyte and GitHub 5,000-byte declared bodies, all 14 tests pass (`e1`). There is no unreported fifth case among them.
- **`CLAUDE.md`:** exactly one row changed (1 added, 1 removed), with the text of D6.
- **Must-nots:** no workflow, Dockerfile or product code changed. Every CI and image-build row of the matrix is the same before and after.

Issues: none.

### Phase 2: Code Review — PASS

**Gate.** `run-gate.sh HEL-2337 backend-test` answered `REUSED` (passed on commit eb2a77f72). Nothing ran again.
- Log: `/home/matt/Development/helio/.concertino/runs/HEL-2337/gate-logs/backend-test-1798719679144-704707.log`. Its checksum matches the recorded event.
- It shows 17,126 tests passed, 0 failed, 27 canceled, 1,612 suites, 0 aborted, exit status 0. Both changed specs are in it.
- `git diff eb2a77f72 HEAD -- backend` is empty.

**Other checks run now, all exit 0:** Scala quality, test rules, OpenSpec hygiene, strict OpenSpec validation, temp-dir hygiene, pre-commit/CI parity, and Prettier on the three documents. No frontend file changed, so the frontend gates do not apply.

**My own mutations of the webhook spec**, in a detached copy that is now removed:

| Change | Result |
| --- | --- |
| `e2`: an unreadable body fails the route (500) | 10 of 14 red. The three held cases are red through the lock check, because the route no longer reaches the database. |
| `e3`: the 400 answer repeats the marker in a header only | 10 red at the marker check, the three held cases included |
| `e4`: `no-store` dropped | 14 of 14 red |

The committed mutations are red for the right reason. The stored body fails at the row count, including when only the held cases run. The logged body fails at the marker check, and 500 and 408 fail at the status check. The three cases still prove "nothing stored, repeated or logged" and "400".

Raw output and patches: `/home/matt/Development/helio/.concertino/runs/HEL-2337/evidence/.concertino/scratch/HEL-2337/eval/`

**Documentation, per runner.** I ran the runner matrix again on the committed files. The output is identical to `evidence/heap-matrix-after.txt`. Only two rows differ from the before file, both sbt-extras without a working option.
- The 2.0.9 runner's checksum matches the one pinned in `docker-install-sbt.sh`.
- The CI values in the table match `ci.yml`, `e2e-backend.sh` and `docker-sbt-update.sh`.
- `MaxRAMPercentage` does not override the file: checked with a real JVM.
- The background-server sentence rests on the design review's thin-client probe. I did not repeat that one.

**Evidence figures.** The raw samples and GC log give 593 MB peak heap, 258 MB after a collection, 1,034 MB resident for sbt, and 2,274 MB for the largest test JVM. All match D2. The compile came from cache in the suite run, and the files say so.

Issues: none.

### Phase 3: UI Review — N/A

No changed file matches a trigger.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `evidence/mutations-webhook.txt` (17 MB) and `evidence/webhook-repeats.txt` (11 MB) are the two largest files under `openspec/changes`; the next is 7.7 MB. They are mostly DEBUG log lines and stay in the history for good. Saving a run with a quieter log level would prove the same.
- The PR description should repeat that "5,000 chunked bytes" can still fail on a slow database, and that the owner's answer is open.
