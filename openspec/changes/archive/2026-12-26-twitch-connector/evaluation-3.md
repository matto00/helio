## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: `fb7045a51d5bb83026c253cde3d60bc24d25c5d2`, against base `92dcc42bf` (resolved live; still the head of origin/main when I finished). Scope: everything since the PASS at `381ec4a64` and what it can affect, HEL-2265, HEL-604, HEL-2264, HEL-2267 and HEL-2269 included.

Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2257/evidence/.concertino/scratch/HEL-2257/eval/`, called `E/` below.

### Phase 1: Spec Review — PASS

Issues: none.

- **Tasks:** every box is ticked. I checked the two that were open:
  - 5.12: `TwitchAccountDeletionSpec` makes real runs that save follower names in snapshots and payload history, deletes the pipelines through their route, then the user row, and finds nothing left. It checks that the rows exist first. `mut-account-deletion.txt` shows it red.
  - 6.2: the `connector-registry` and `connector-brands` deltas include `webhook`.
- **Texts:** the form, docs/feature-flags.md and the design promise deletion only with the whole pipeline (or the dataset) and name HEL-2272. The owner's steps require a release with HEL-2265 first, and account deletion and export (HEL-562) before the flag goes on for users.
- **Migration:** V171's type list is V170's plus `twitch`, in the same order. origin/main ends at V170. `V171TwitchGrantNonSuperuserSpec` migrates to 169 and then to the latest as a non-superuser, and pins both the order and the list.
- **C10** still holds, in its updated wording.

### Phase 2: Code Review — PASS

Gates I ran myself on this commit:

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, frontend build | pass |
| jest | 1,427 root and 13,923 frontend tests, all pass |
| `sbt testFull`, all 10 shards | 1,488 suites; 15,868 passed, 0 failed, 26 canceled |
| schemas, openspec, spec-structure, scala-quality, e2e-cleanup, precommit-ci-parity, migration-versions | pass |
| e2e hel2257, hel604, hel587, hel2181, hel2216, hel514, hel2269 | 37 passed |

Issues: none.

**1. The PKCE verifier.** The plain JDBC statements are sound, and better than the log pin they replace.

- They run inside `withUserContext`, on the same connection and in the same transaction as the user setting. The SQL is the same as before.
- My probe ran against both the Sheets and the Twitch table (`E/EvalProbe3.scala.txt`, `E/probe3.txt`). Another user cannot spend a state. Of 12 simultaneous callbacks exactly one gets the verifier. Expired states are refused and pruned for that user only. After 30 failing statements on a pool of 6 connections, the store still works.
- At Slick DEBUG no line holds the verifier, while a control value does appear.
- With the old store put back, `TwitchTokenLeakSpec` goes red on the verifier (`E/mut3.txt`), so the committed spec guards this.
- That spec found no other secret with Slick at DEBUG. Tokens reach the database only after encryption.
- No Google Sheets spec changed except the flag map, and all 14 suites named `GoogleSheets...` pass.

**2. The merge.** Nothing of the other changes is lost.

- I read every line this branch removes from main's files, apart from the Google Sheets files extracted earlier. All are extended lists, imports or corrected comments.
- Every place that handles `webhook` also handles `twitch`, except where only stored rows are read before a run, which does not apply to Twitch. The tile order is `webhook`, `twitch`, `google_sheets`.
- `backend/project` (the suite weights included), `logback.xml` and the CI workflows are identical to main's.

**3. Hostile text.** `TwitchHostileTextSpec` covers what was asked: preview, two real runs, saved rows, history rows, step preview and sample. `hostile-red.txt` shows the text cases failing before the change.

- I added values that are valid but extreme: the largest 64-bit count, and years of plus and minus 999,999,999. Each runs and reads back with status 200.
- **The channel login:** leaving it out is acceptable. It is an account name that Twitch issues, not a viewer's free text; from my knowledge, letters, digits and underscores only. With U+0000 in it, connecting answers `storage_unavailable` and stores nothing.

**4. Messages.** `TwitchMessageSurfaceSpec` is unchanged and passes: each message reaches the run's stored error, with 422 and 503 as before.

### Phase 3: UI Review — PASS

Issues: none.

I repeated my earlier browser checks with stubbed replies, in light at 1440 px and dark at 390 px: connected, created but not read, reconnect, disconnect, list, detail, return landing, Twitch preview and S3 "newest" preview. All pass without overflow. The longer privacy note fits the phone form. The only console errors were the session check's 401 before sign-in and the 503 I stubbed.

### Overall: PASS

### Non-blocking Suggestions

- `changed-files.md` line 6 still says the `slick` logger is pinned to INFO; line 68 says it is back to main's. Remove line 6.
- A background or on-read validation that cannot write its result (for example a login the database refuses) leaves its claim until it expires, up to 60 s, and reads needing a check fail meanwhile. The grant is kept and it recovers by itself.
