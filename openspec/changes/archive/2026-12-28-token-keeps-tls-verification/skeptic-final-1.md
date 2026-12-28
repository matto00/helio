## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed commit: a27683e140f81778c6866c23fcb3921b4c5b3f3e. Base c0708b141c015ce23e7e2d58ea8a79f15209826e, resolved live;
origin/main is still there. Covers both tickets of the PR.

**HEL-2281: CONFIRM. HEL-2305: CONFIRM.**

### What I verified (with evidence)

**HEL-2281**

1. *A token can't weaken.* `DataSourceWriteOps.update` locks the row (`forUpdate`), decodes the stored config, and refuses
   when a caller with a `tokenId` weakens the mode and the stored password isn't empty. `DbContext.withUserContext` runs
   the whole action `.transactionally`, so the lock holds until the write. I listed the writers of
   `data_sources.config` in `backend/src/main`: `update` (guarded), the webhook mode switch (webhook sources only) and
   `updateConfigInternal` (boot-time REST migration). `rename`, the path of a name-only PATCH and of patch sets, writes the
   name and time only. The 403 text says to change it in the app. A refusal writes nothing.
2. *A session still can.* The guard is only taken when `tokenId` is set, and `AuthDirectives` sets that for tokens and
   clears it for sessions. Covered by a test.
3. *Strengthening, unchanged value, other edits.* Covered through the full routes with a real token.
4. *Rows from before V155.* A stored `insecure` can be re-sent; a missing key counts as `verify` and is protected.
5. *Docs.* The API skill, the PATCH schema, the helio-mcp tool text and both spec deltas say the same. No migration.

- The race: `SqlTlsTokenEditRaceSpec` holds the row lock on another connection, waits until the request is seen waiting,
  and then commits. The answers are right: rename kept, 409 for an edit that doesn't name `tlsMode`, 403 for one that does.
  The committed mutation runs m2, m6 and m7 turn these cases red, so they can fail.
- Fresh run of five suites (the three new specs, `DataSourceRepositorySpec`, `ExistenceNotLeakedRoutesSpec`): exit 0,
  5 suites, 107 passed, 0 failed. Raw output: `.concertino/scratch/HEL-2281/skeptic-specs.txt` in the main checkout.
- No backend production file changed since the full run at 049aa9255.

**HEL-2305**

1. *The rules.* The six rules in `CONTRIBUTING.md` are the owner's sentences, each with an example. I found no changed
   number and no added or softened rule. My search of `DESIGN.md` and `MISTAKES.md` for browser tests, themes and sizes
   found nothing that contradicts them.
2. *Settings.* 45 and 350 are in `test-rules.json`. The check fails if the section states other numbers.
3. *CI fails when it should.* In a scratch clone I made the merge commit GitHub would make:
   - this branch: passes, right base, 12 test files compared;
   - depth 2: the same result;
   - depth 1, as a pull request and as a push: exit 1, names `fetch-depth: 2`. It doesn't pass silently;
   - a later PR with an unlabelled, ticket-named browser test with a theme loop, and one deleted Scala spec: exit 1 with
     exactly the four findings label, name, loop and removal;
   - a later PR that only rewords one jest title: passes.
   Both steps are in the required `frontend` job. The hook runs the check before the report-only exit; the parity check
   (exit 0) and its self-test (31 of 31) hold it there.
4. *Self-test.* 127 of 127. It took 7.1 s, and 7.3 s with `GITHUB_ACTIONS=true` and a pull request event set, so CI's
   variables don't leak into the fixtures. The check itself takes 0.46 s. Together under 10 s at a load of 5 to 8.
5. *The owner's note.* The text and messages allow `behaviour removed: <what>` only for a deleted feature or a reverted
   change. They say reviewers must check it, and that the six protected subjects still need the owner's yes.

Also exit 0: `check:openspec`, `check:spec-structure`, `check:repo-integrity`, `check:no-credential-leak`,
`check:schemas`, `check:scala-quality`.

**Rule 6 on this PR: were removed tests honestly answered?** Yes. No test was removed, so there is no `removed-tests.json`.
- `DataSourceRepositorySpec` "update returns None for unknown id" became "update returns NotFound for unknown id". It is the
  same case, and it still fails if `update` reports success for an unknown id. The check prints the pair.
- The webhook "survive a rename" case now calls the real `rename`; the old whole-row case is kept beside it.
- The helio-mcp TLS case now edits `rowCap` on an `insecure` source, because a token can't turn verification off any more. A
  new case covers the refusal text.

### Verdict: CONFIRM

### Non-blocking notes

- Read the time of the two CI steps in the first run. The evaluator measured 8.6 to 11.2 s on a busier machine, and most of
  the time is git process start-up. If it is near 10 s, share repositories between cases.
- The check will be felt: in the lane's own replay 27 of the last 60 commits on main had at least one finding, and 3 of the
  60 had a false one. Each takes one line or one JSON entry to answer. Running lanes should be told before they merge main.
- A test replaced by a very similar one passes with only a printed note (2 real cases in the replay). The document says so;
  reviewers must read the notes.
- I did not repeat the full backend run, and the evaluator's parked HTTP probe with a token stays parked. The route specs
  use a real token through the full routes.
