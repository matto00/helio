## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `f2874e2975d635e677d2537ed878bbe451f5a4d6`: the fix commit fc1b9107d plus a merge of origin/main
(f2874e297). The base `9795cc61ac7b5cf06ccfe0396edde32ef9783aa0` was resolved live by `resolve-review-base.sh`.

### Phase 1: Spec Review — PASS
Issues: none. Every cycle-1 finding still holds. The fix commit changes only error-path detection, the probe's
parameters, comments, and the seams' cleanup path. Every acceptance criterion and spec scenario is still met.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Pre-commit hook claim.** fc1b9107d was committed with `-n`. I checked the claim that the hook passes on the merged
tree by running `git hook run pre-commit` myself on HEAD f2874e297, with the C14 lane env, `nice -n 19`, and the
lane TMPDIR. It exited 0. Every check in it passed, including lint, typecheck, `check:e2e-types`,
`check:helio-mcp-types`, format:check, the e2e-user-cleanup checks and selftests, and the prune selftest. Root jest
ran 133 suites (1373 tests), all passing. Frontend jest ran 1199 suites (12224 tests), all passing. The `-n` bypass
is therefore covered.

**The five cycle-1 suggestions:**

1. **Raw-stderr refusal detection** (`db.cjs:141-146`).
   - The fixed message is now matched on the raw stderr. Only the scrubbed text is ever interpolated, so nothing
     leaks: the thrown message is the constant.
   - The new selftest case is `DB_USER: "database"`, which is a substring of the fixed message.
   - I checked that this case can fail with a mutation in scratch: detecting on the scrubbed stderr instead. Result:
     that case FAILs ("...not in this `<redacted>`..."), 15 passed and 1 failed. I removed the mutation afterwards.
   - Without the mutation the selftest is green: 16/16 with no URL exported, and 20/20 with `helio_hel2049`.
2. **Probe parameters.** `dbGuardProbe.mjs` now takes `<backend db name> <other db name>`. Missing arguments print
   usage and exit 2; I checked this live. No lane database name remains hard-coded; only the email prefix still
   carries `hel2049`. `e2e/README.md:220` documents the new arguments.
3. **Selftest comment.** `dbGuard.selftest.mjs:294-295` marks the read of the matching user from the database as
   selftest-only and says never to copy it.
4. **Seam proof call moved inside `try`** (`movePanelsSeam.ts`, `layoutPreconditionSeam.ts`).
   - **Exit status stays loud.** The proof `psql` throws inside `try`. The `finally` block has no `return` or
     `throw`, so the original error propagates after it runs. The `RESULT`/`process.exit(0|1)` lines are skipped,
     and `main().catch` prints "seam check crashed" and exits 2.
   - **The delete is skipped when the proof fails.** That is correct: the cleanup connection is the unproven one, so
     a delete through it could not reach the backend's user.
   - **Printing the id and email of the user left behind is acceptable.**
     - Both seams already print the same `user <id> <email> (throwaway)` line at startup.
     - The address is a synthetic `@example.test` throwaway, not a credential or connection detail.
     - Naming it is what makes a later removal by exact (id, email) possible, which matches C3.
   - I did not run this path live. Doing so needs a second database the seam can point at, plus cleanup of a
     throwaway user. The conclusion rests on JavaScript's `finally` semantics, which are not in doubt.
5. **`userCleanupRun.cjs:29`.** The long comment line is now wrapped.

**Merge and callers.**
- The merge brought one e2e file from main, `hel2096-shared-pipeline-schedule-sidelist.spec.ts`. Its one `psql`
  call still uses the anchored form (`anchorUserId: await currentUserId(owner)`, `:53`).
- A repo-wide grep of `psql(`, `runPsql(`, `db.cjs` and `userCleanupRun.cjs` finds no new caller and nothing on the
  old positional form. The probe's deliberate `old` branch is the only positional call left.
- The non-openspec file set of the branch is unchanged from cycle 1.

**Live e2e.** I started the servers myself (PIDs 249122 and 249381) with `start-servers.sh` and the C14 env, then
ran Playwright with 2 workers. The run covered `hel2096` (merged), `hel2075`, `hel1578` (homeSeed) and `hel1899`.
- Result: 9 passed, none skipped and none flaky.
- No line reported a 429.
- Teardown deleted 12 users.
- I then stopped the servers with `stop-servers.sh`, and both ports are free.

**File length.** `db.cjs` is 170 lines, `dbGuard.selftest.mjs` 313, `dbGuardProbe.mjs` 88, `movePanelsSeam.ts` 249
and `layoutPreconditionSeam.ts` 272. All are under the ~400-line binding limit.

### Phase 3: UI Review — N/A
None of the branch's own changes match the UI triggers. The merge brought in main's
`schemas/`/`openspec/specs/`/`frontend/` files, but those were reviewed in their own PRs (HEL-2115, HEL-2116).

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `dbGuardProbe.mjs:5` (the header comment) and `e2e/README.md:220` are now prose lines over 120 characters.
  Prettier accepts them; rewrap if you touch them again.
- `dbGuard.selftest.mjs` is 313 lines, over the ~250-line soft budget but under the ~400-line binding limit. If it
  grows, split the database-backed cases into their own file.
