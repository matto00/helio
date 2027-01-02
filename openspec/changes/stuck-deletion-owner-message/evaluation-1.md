## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed `c377e3dfc...5a89f16558f62a6d8df4aeb72540c0d7a4c0a1ca`. Base resolved live; `origin/main` is still `c377e3dfc`, so V183 is free there.

### Phase 1: Spec Review — PASS
Issues: none.

- **Owner's answers.** `concertino verify HEL-2351-1798873257864-0ca77c` exits 0 with status `owner`: owner list, 24 hours, text as shown. The code matches. `StuckDeletionNotice.message` gives the approved text, and the unit spec compares it word for word.
- **Message for a failing or unfinished deletion.** `claimNotices` selects on `requested_at` only, so failing, hanging and never started jobs are all found. Covered by the "keeps failing" and "hangs without failing" cases.
- **Job, step, waiting time.** All three are in the text. `renew` now writes the step when it begins; `run` sets `step` before it renews.
- **Once a day, several instances.** The limit is in the job row and is taken in one statement. Proved by mutation, see Phase 2.
- **Failed send.** The send is detached from the pass. Refused, no sender, no address, unknown, failed Future, throw and never answering each have a case in which the deletion goes on.
- **No user data.** `StuckJob` holds no user id. The provider's refusal reason holds only the HTTP status (`HttpResendEmailSender`), never the response body. The specs check emails and log lines for user id, address, name and owner addresses, and first assert that lines were captured.
- **Deletion and retries unchanged.** Claim, lease and pause logic are untouched. `last_step` is read only by the log line and the notice.
- **No unwritten production step.** No new setting. The three existing ones are wired in the deploy files or recorded in `docs/secrets-inventory.md`, and the docs name the new use. I did not check production itself.
- Tasks are all done and match the code. No scope creep. `CONSTRAINTS` is empty. `plan-fixes.cjs list` prints nothing (exit 0), so there are no plan fixes to answer.

### Phase 2: Code Review — PASS
Issues: none.

- **Gate `backend-test`:** REUSED, same code and commit. I read the log: `sbt testFull`, exit status 0, 17707 succeeded, 0 failed, 35 canceled, 1667 suites, none aborted. `AccountDeletionStuckNoticeSpec` ran in it.
- **Static checks I ran:** scala-quality, schemas, openspec, spec-structure, test-rules, migration-versions, test-temp-dir-hygiene and node-root-encoding pass.
- **The executor's open point: does the two-instance spec catch a claim that is not atomic?** It matters, because "once a day, also with several instances" is an acceptance criterion and nothing else tests it. I tried two mutations, three runs each:
  - `7a`, only `FOR UPDATE SKIP LOCKED` removed: red 3 of 3.
  - `7b`, a plain SELECT followed by an UPDATE without the condition: red 3 of 3.

  Each time only "get one email when two instances ask at the same moment" failed, in round 2 or 3, with one email too many. So the spec does catch it, and the five rounds are needed. The tree was restored (`git status` clean); the two notice specs and the retry spec then passed, 22 of 22. Patches and raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2351/evidence/eval-1/`.
- **The executor's six mutations:** I read the patches and the outputs; each is red in the case it targets.
- **No real mail from specs:** the harness passes a `RecordingEmailSender`, and every spec that builds the job goes through the harness.
- Standards: no inline qualified names, files within the limits, comments say why. Errors are logged at each boundary and never fail the pass. No skipped hook was disclosed to me, and I found no sign of one.
- Test rules: backend tests only, no browser test.

### Phase 3: UI Review — N/A
No frontend, schema or canonical spec file changed, and no route changed.

### Overall: PASS

### Non-blocking Suggestions
- `AccountDeletionHarness.deletionJob`: no caller passes the `owners` parameter; it can go.
- `AccountDeletionStuckNoticeSpec`, "keep the next email of a later claim": `Thread.sleep(500)` is a fixed wait. A slow machine could only hide a fault there, not cause a false red. Acceptable, as mutation 3 was red.
- The atomic-claim mutations are not in `red-run/`. They are kept in the run's evidence folder above, so nobody needs to repeat them.
