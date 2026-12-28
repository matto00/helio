## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed commit: 049aa92555eee184285e9c0d388c0937bad3b8cb, base c0708b141c015ce23e7e2d58ea8a79f15209826e (resolved live).
Raw output is in `/home/matt/Development/helio/.concertino/runs/HEL-2281/evidence/.concertino/scratch/HEL-2281/eval2/`:
`eval2-shards.txt`, `rerun-forbidden.txt`, `probes.txt`.

**HEL-2281: FAIL** (one backend test fails because of this ticket; change request 1)
**HEL-2305: FAIL** (the rule text allows a case that the owner did not name; change request 2)

### Phase 1: Spec Review — FAIL

Issues:

- HEL-2305: rule 6's note allows "a one-time migration finished". The owner's words in `ticket.md` cover "a feature that
  is deleted or a change that is reverted". `design.md` D8 gives the third case as the owner's. No source for it is in the
  ticket, the change folder or the run logs; I asked the orchestrator and had no answer when I wrote this. A finished
  migration has not removed a behaviour, so this is a third exemption and breaks constraint C1 ("no rule softened").

Checked and right:

- **The merge lost nothing from main.** I compared the committed merge with git's own redo of it. Only the two conflicts
  and one named argument differ. Outside the two change folders, every file that differs from main belongs to one of the tickets.
- **Writers of `data_sources.config` for an existing row on the merged tree:** `update` (token guard),
  `writeWebhookMode` (webhook sources only, under the source lock) and `updateConfigInternal` (boot migration). No other
  one, and no raw SQL. `rename` writes the name and time only, for all 13 kinds including Snowflake.
- **Rename against a webhook mode switch**, on the running backend: a rename that waited for a switch kept the new mode;
  a switch that waited for a rename kept the new name; 20 pairs sent at the same time all ended with both changes.
- A Snowflake rename left the stored config as it was. A session can still turn TLS verification off (`200`).
- Task 3.5 is done: `check:test-rules` stands above the report-only exit, is in `ALWAYS_RUN`, and has its case.
- The rest of `## Test rules` agrees with the owner's words: same numbers, labels, exceptions and six protected subjects.

### Phase 2: Code Review — FAIL

Issues:

- HEL-2281: `ExistenceNotLeakedRoutesSpec`, "pin the per-file count of ServiceError.Forbidden producers so none ships
  unclassified", fails. This ticket adds a `ServiceError.Forbidden(` in `SourceConfigEditService.scala`, which the list
  does not have. It failed again when run alone, so it is not a flake. The refusal came with 1f1bb40bb; evaluation 1 ran
  only the affected suites and missed it. CI would be red.

**Full backend suite on this commit**, 12 shards by the repository's own partition, 218 to 349 s each, one at a time:
16,633 passed, 1 failed, 26 cancelled (opt-in measurements). 1,558 suites ran, each in exactly one shard, and the list is
the same as sbt's list of defined suites.

**Other gates:** lint, typecheck, format, helio-mcp and e2e types, schemas, Scala quality, spec structure, OpenSpec with
`validate --strict` on both changes, credential leak, tokens and temp dirs all exit 0. Parity self-test 31, hook-scope
self-test 30, CI-reuse self-test 131, helio-mcp jest 1,375: all passed.

**HEL-2305's new parts, own probes:**

- One entry, one excuse: two new files, or one entry listed twice, fail as they should. One shape still gets through
  (first suggestion).
- Scala bodies: `with`, `.run`, `try/finally`, and four variants are read to the end, and the next test stays separate.
- Notes: a valid one passes and is printed, also from the archive path. Empty, blank, both answers, neither, an extra key,
  a misspelt key, a list, an unnamed test and an untouched old list all fail.
- CI: with depth 2 the check judges a pull request's merge commit, and a commit on main, against its first parent.
  Depth 1, or a pull request without a merge commit, fails and names the fix.
- Time: check 0.5 s and self-test 6.6 s (124 cases) while tests ran on the machine. The limit is 10 s.

**The renamed repository test is honestly the same test.** It still updates an unknown id and still fails if `update`
reports success. The new assertion is as strong (`Left(NotFound)` for `None`). "returns" is the original verb, and the
check still prints the pair for reviewers. Nothing was hidden to get past the check, which passes with that one note.

### Phase 3: UI Review — N/A

No UI change. The **token** half of the HTTP probe was not run: the agent guard refused the step that saved the token, so I
parked it. The token rules are covered by `SqlTlsTokenEditRoutesSpec` and `SqlTlsTokenEditRaceSpec` (a real token and
session through the full routes), which passed. Servers stopped, `helio_hel2281` dropped.

### Overall: FAIL

### Change Requests

1. **HEL-2281.** In `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala`, add
   `"SourceConfigEditService.scala" -> 1` to `expectedForbiddenProducers`, with a comment that says why the `403` reveals
   nothing: it is reached only after the owner-scoped read, so another user's id and an absent id are the same `404`. Add
   the matching note to `openspec/changes/archive/2026-10-02-collapse-owner-only-existence-leak/forbidden-classification.md`,
   as HEL-2274 and HEL-2271 did. Then run `ExistenceNotLeakedRoutesSpec`.
2. **HEL-2305.** Remove "a one-time migration finished" from `CONTRIBUTING.md:393`,
   `scripts/check-test-rules/rule-removals.mjs` (lines 8 and 98), `note.cases.mjs` (lines 32 and 68) and `design.md` D8.
   If the owner did approve it, quote that decision in `ticket.md` instead.

### Non-blocking Suggestions

- `rule-suites.mjs`, `movedLines`: when lists are written over several lines, one entry can still excuse two new files.
  If `"mfa"` leaves the `light` list, one new file with `suite("light", [` and one with `suite("dark", [` both pass, as
  long as both header lines were in a touched file. That differs from the spec's "One entry claimed twice". It is a rare
  shape. Check the budget for these files too, or add it to the "can't see" list.
- A note that holds only a zero-width character is accepted.
- `WebhookIncrementalSwitchSpec`, "survive a rename that read the source before the switch", still calls
  `repo.update`, but a rename now goes through `repo.rename`. Calling `rename` there would test the real path.
