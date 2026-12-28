## Skeptic Report — final gate (round 0, skeptic-final-3.md)

Reviewed commit: b50dc71677d8eca39cd75b255dfef5c92c2c8358. Merge base 7b1a74a061641683373758ae65d856381e41b2f6, resolved live.
Covers both tickets of PR #1608.

**HEL-2281: CONFIRM. HEL-2305: CONFIRM.**

### What I verified (with evidence)

**1. The merges of main.** `git merge-tree` of the two parents of 14c643b29, d69c542d7 and c06952e7d gives each merge's own
tree, so nothing was changed by hand while merging.

**2. HEL-2281 on the merged tree.**
- From c0708b141 to 7b1a74a06 main changed no file under `backend/src/main`; in the backend it changed only a snappy version
  and tests. So main brought no new writer of a source's config and no new caller of `update`.
- Writers of `data_sources.config` at this head: `update` (holds the rule, on the locked row), the webhook mode switch
  (webhook sources only) and `updateConfigInternal` (startup migration of REST sources). `rename` writes the name and time.
- Only the token login sets `tokenId` in `AuthDirectives`; a session clears it.
- The new route specs start their database with the default `start` and stage no migration, which is right under HEL-2301.
  `ResourceTagMigrationSpec` uses `startEmpty` and is in `EmptyClusterList`.
- One `testOnly` run here: 11 suites, 161 tests, 0 failed, 0 canceled, 0 ignored. It held the two token specs, the TLS mode
  spec, both database start guards, and the specs whose calls to `update` or `rename` changed.
- The MCP text, schema, 403 text and specs still agree with the behaviour.

**3. HEL-2305 against main's changes.**
- `ci.yml` keeps `fetch-depth: 2` in the `frontend` job next to main's edits. The hook runs five checks for a report-only
  commit, and `CONTRIBUTING.md` says five. The rules don't contradict main's new text on jest types, copied databases or the
  weekly slow run.
- Exit 0 here: `check:test-rules`, its self-test (130 of 130), the hook/CI parity check and its self-test,
  `check:ci-complete-needs`, `check:ci-sbt-guard` and its self-test, `check:openspec`, `check:spec-structure`,
  `check:schemas`, `check:scala-quality`, `check:no-credential-leak`, `check:repo-integrity`, `check:e2e-types`,
  `check:helio-mcp-types`, `check:e2e-shard:selftest`, `check-dependabot-groups.mjs`, `lint`, `format:check`.
  The two `check:test-rules` steps took about 7 s together (limit 10 s).
- main moved to 556bfecd2 (@types/react, #1612) during this review. It merges without conflict. I built that merge commit,
  cloned it at depth 2 and ran the check with CI's pull request variables: exit 0, right base, 12 test files. Control: with
  one test file deleted in that clone, it exits 1 and names all six tests.
- Main's own five commits, judged as one change: one finding, the removed bottom-clearance jest test. That one is right.

**4. Can the new pairing hide a removal without a note?** No.
- The changed code only decides whether a pair counts as edited. `matchTests` adds a note for every pair that round makes, and
  `run.mjs` prints every note, also when the check passes.
- My own probes, through the real check:

| Case | Result |
| --- | --- |
| old test deleted, nothing similar | fails |
| 8 lines kept, 6 added, new title | pairs, note |
| 7 of 8 kept, 6 added (one assertion dropped) | pairs, note |
| 7 shared setup lines, the one real assertion replaced | pairs, note |
| two old tests merged into one | one pairs with a note, the other fails |
| old test deleted, an identical sibling stays | fails |
| 8 lines inside a test six times as long | fails |

- Rows 3 and 4 are real removals that only the note shows. `CONTRIBUTING.md` says so under "What the check can't see", and
  asks the reader to check each note. That fits the owner's rule: the check can't judge truth, reviewers do.
- One pair prints nothing: the same file and title with a new body. It is older than this fix, and it is an edited test, not
  a removed one.
- On this PR the check prints one note, `DataSourceRepositorySpec` "returns None" to "returns NotFound". I read both versions:
  same fault, sharper assertion.

**5. Criteria.** The criteria of both tickets were traced in skeptic-final-1 and -2. The code behind them is unchanged since
69157a6de except `similar.mjs`, `matching.mjs` and their self-test, judged above. I read the product diff again and found
nothing new. No UI file is changed by this branch, so there is no visual review.

### Verdict: CONFIRM

### Non-blocking notes

- **The PR on GitHub is not this commit.** PR #1608 is still at d893273a1 and shows as clean and mergeable. Push this head
  and merge only after a full green run on it.
- MINOR: the comment at `scripts/check-test-rules-selftest/edited.cases.mjs:53` says "under half"; the case below it shares
  71%. It should say "under 85%".
- Not run here, left to CI as instructed: the full backend, jest and browser suites.
