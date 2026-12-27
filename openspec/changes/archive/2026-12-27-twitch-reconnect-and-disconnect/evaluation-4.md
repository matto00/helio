## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Delta check at 99141a91ea9b49e03a242b34d9b711280fcf7194, against ed5594dec (evaluation 3, PASS). Base resolved live: 8c5e5b1c267dcdfaa2b130608f77cb998232343e.
Under the owner's rule of one run per code version, I read the executor's saved runs and repeated none of them. Evidence folder:
`/home/matt/Development/helio/.concertino/runs/HEL-2283/evidence/`.

### Phase 1: Spec Review — PASS
Issues: none.

- The squash and archive (571491712) changed no file outside `openspec/`.
- Both main specs hold all six requirements of the deltas, and the old line that listed the status among the refused routes is gone. The archived design carries the new
  Settings text. "Every path" in `changed-files.md` equals the branch's file list outside `openspec/` exactly.
- C1 to C5 still hold.

### Phase 2: Code Review — PASS
Issues: none.

**No modal lost its cover.** `mfa-enroll` moved from the "shell" list to the new `e2e/hel1774-modal-scroll-settings.spec.ts`, and nothing else in the guard changed (no file
under `e2e/support/` is in the diff).

- The seven group files together still list all 22 cases of `cases.ts`, each once.
- `scroll-after.txt` holds a natural and an injected measurement of `mfa-enroll` and of each of the six remaining "shell" cases for all six combinations: 375x812, 390x844
  and 1280x800, light and dark.
- `mfa-enroll` opens Settings by itself, so it needs nothing from the cases that ran before it.

**The budget is unchanged**: 90 requests against a limit of 120.

| Group at 1280x800 | Before (`scroll-before.txt`) | After (`scroll-after.txt`) |
| --- | --- | --- |
| shell, light and dark | 92, both failed | 75, passed |
| settings, light and dark | in shell | 29, passed |

**The other two edits are right.** The `AuthRefusal.scala` edit is a comment only, and it now matches the routes. The new Settings line is true: Add source does offer
Reconnect while the flag is on. It has a red run first (`red-run/reconnect-hint.txt`, 1 failed of 10).

| Saved run, read | Result |
| --- | --- |
| `scroll-after.txt`: both modal groups and the whole hel2283 spec | 30 passed |
| `green-r4.txt`: affected jest | 22 suites, 207 passed |
| `commit6.txt`: the commit hook's full jest on this commit | 1431 + 14088 passed |
| `twitch-r4.txt`: `*Twitch*` backend specs | 14 suites, 110 passed |

Spot check, mine, through `gate-run.sh`: the two revoked-grant tests of hel2283 on this exact commit against the real backend, 2 passed. They read the new Settings line in
light and dark, at 1280 and 390 px. Log: `/home/matt/Development/helio/.concertino/runs/HEL-2283/gate-records/e2e-revoked-1227-114800-1784956.txt`.

Limit: the saved runs predate `gate-run.sh`, so they carry no code hash. That `scroll-after.txt` ran on the final text rests on file times (edits 11:28, run finished 11:31);
my spot check confirms the text itself. `testFull` was not run at this head; the only backend edit since the last one is the comment and the merged main code.

### Phase 3: UI Review — PASS
Issues: none. The one visible change is the longer line, covered by the spot check, which also asserts no horizontal overflow.

### Overall: PASS

### Non-blocking Suggestions
- `e2e/shard-weights.tsv` has no row for the new spec, so it counts as the median, and "shell" keeps its old weight. The next regeneration corrects both.
