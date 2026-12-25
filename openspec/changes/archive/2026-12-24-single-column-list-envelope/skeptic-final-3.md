## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed head `e398cbfbec179d6480a0b38da946a96c0c1eecfd`, base `e401f67d52ca020068380a2b207eea1065a3bda0` (resolved live; equal to `origin/main` after a fetch).

### What I verified (with evidence)

**The merge kept both sides.** `git show --remerge-diff 3d40b0de5` prints no hunks, so git merged it without a hand resolution. In the tree, `CreateSourceEnvelope` holds HEL-583's `schema.readNotice.orElse(rowCapNotice(...))`, `create-source-response.schema.json` holds `readNotice` beside this change's `if`/`then`, and all five create branches use `answerCreate`.

**A prefix create still sends its notice as `rowCapNotice`.** `SchemaShells.created` replaces only the two lists, so the field passes through. The new GCS and S3 route tests assert the exact text on the raw body beside a single list, and passed in my run. `r3-mutation-notice-dropped.txt` shows both failing when the notice is dropped (read, not re-run). A glob create is not driven through the route; it uses the same `readNotice` field.

**The CI failure came from this PR's own test, and is fixed.**
- CI log: `SourceConfigEditRoutesSpec` starts at 06:26:02 and `WideSchemaStepClaimSpec` fails 4 tests at 06:27:18, inside the unit's 80 s limit.
- `r3-shard-probe.txt`: same 4 failures, with 2,097,792 bytes held in the shared pool. The holder's stack is on a `SourceConfigEditRoutesSpec` thread, through `SourceConfigEditService.reinfer`.
- `r3-shard-fixed.txt`: 0 bytes held, 4,145 passed, 0 failed. `r3-shard-base.txt` (base): 0 held, 0 failed.
- My run put both specs in one JVM (`HEL924_TEST_GROUP_COUNT=1`), the edit spec first and `WideSchemaStepClaimSpec` last, 54 s in all: no failure.

**No other new test leaves a streamed body unread.** I read every request in the added and changed specs. Each new create or config-edit answer is read with `responseAs`. The one status-only 200 is a rename that was there before this PR.

**One copy on the wire, still streamed.** `created` places one marker: `inferredSchema.fields` when that object is present, otherwise `source.inferredSchema`. No other route in `backend/src/main` answers with `CreateSourceResponse`. `SchemaHold` streams it with a counted `Content-Length`.

**Web client.** Every `POST /api/sources` create service and `patchSourceConfig` still go through `withSourceColumns` after the merge.

**Unchanged parts.** No migration in the diff. The apply, list and refresh code is not touched; the apply guard test passes. The synced specs match the behaviour.

**Deployed helio-mcp.** This round's delta does not touch it. Rounds 1 and 2 read the mapping in the older versions; I did not repeat that or the probe.

Runs by me on this head:

| Run | Result |
| --- | --- |
| `sbt testOnly`, 15 suites: this diff's specs, the schema-hold specs, GCS/S3 service and multi-object specs, `WideSchemaStepClaimSpec` | 112 passed, 0 failed, 0 canceled |
| frontend jest, `features/sources` | 89 suites, 841 passed |
| helio-mcp jest, `src/tools` | 66 suites, 600 passed |
| `check:schemas`, `check:openspec` | clean |

Live app on this head (lane database, round 1's script):

| Step | Wire | Page |
| --- | --- | --- |
| REST create | 201, 638 bytes = `Content-Length`, source list 0, 4 fields | columns listed |
| Endpoint edit | 200, 704 = body, source list 0, 5 fields | new columns listed |
| Row cap edit | 200, source list 5, no `inferredSchema` | columns kept |
| Edit to a 404 endpoint | 200, `fetchError`, source list 5 | error text, columns kept |

No console errors, no overflow at 1100, 768 and 390 px. The change adds no markup or styles; I viewed the edited page in the dark theme only. Servers stopped.

### Not covered here
- Full backend suite, e2e and lint were not run by me. When I last looked, CI's `backend (0-3)`, `frontend` and all 14 `e2e` legs were still pending on this head; the jest, prod-build e2e, docker, compile and CodeQL jobs had passed. The merge must wait for them.
- The GCS and S3 multi-file forms were not exercised in the browser.

### Verdict: CONFIRM

### Non-blocking notes
- The PR body is out of date. "After the first final review, only the doc comment ... was corrected" is no longer true: main (HEL-583) was merged and the test fix and two notice guards were added. The "24 suites" line describes the earlier merge. HEL-583 is listed as still to come. Update it before the merge.
- `evaluation-3.md` and this report are untracked. Committing them moves the head past the reviewed SHA.
