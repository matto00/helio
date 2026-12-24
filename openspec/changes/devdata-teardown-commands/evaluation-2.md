## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed commit: `4e1150840d291a7c505cd0efdf6e561941726bbf`, against base `3bb55c6700161bbf4714f38dbf31b568900c1cbf`
(resolved live). No merge of main. The delta since evaluation-1 is one commit: the lookup in `exists`, new cases, the
harness hang fix, and the documents.

### Phase 1: Spec Review — PASS

Issues: none. Design D4, the new spec scenario, task 3.8a, the doc and `measurements.md` match the code. The doc now
covers cleared SET NULL links and other users' submissions. Task 4.3 (the CI log) stays open until the push.

### Phase 2: Code Review — PASS

Issues: none blocking.

Run by me in the worktree:

| Gate | Result |
| --- | --- |
| `npm run selftest:dev-data` | exit 0, 111 pass, 0 fail, 0 skipped, 101 s |
| `lint`, `format:check` | exit 0 |
| `check:` precommit-ci-parity, ci-complete-needs, repo-integrity, spec-structure, openspec, test-temp-dir-hygiene, e2e-user-cleanup, no-credential-leak, e2e-evidence-paths | exit 0 |
| `openspec validate --strict` | valid |

Not run: Jest, sbt, frontend build. The diff has no `frontend/**` or `backend/**` file.

**Looking for a false `absent`** (my own throwaway cluster):

- Every wrong combination: 4 kinds in 2 databases, each looked up under the 7 other kind and database pairs, 56 in
  all. Each one was an error with empty stdout that named the right kind and database.
- `helio` missing, right item in the lane database: `present`. Wrong kind: an error.
- `helio` there but not connectable: an error.
- One path left, not reachable through concertino: with `CONCERTINO_TICKET_ID` unset, a lane row recorded as
  `helio/<id>` reads `absent`, because the lane database's name is unknown. `fixtures-ledger.cjs` at c31bb70 always
  sets that variable.

**Looking for a false error that blocks a legitimate teardown:**

- Delete then `exists` for all 4 kinds in both databases: `absent` each time, about 50 ms.
- Lane database gone, or `helio` gone, with the id nowhere: `absent`.
- `helio` on another schema (a table outside the four dropped): `absent`, since the lookup reads only the four tables.
- This lane's real setting, read-only: a random lane id gives `absent` in 43 ms, with `helio` as it is on this machine
  and no lane database. The system user's id under the lane name is found in `helio`, as intended.
- Main backend code derives no uuid from a name (`nameUUIDFromBytes`: no use), so one id under two kinds is not expected.
- A lane database cloned from `helio` does end in an error. This is documented and needs a person, which is right.

**Mutations re-run** (in memory, no file edited; four at once): READ COMMITTED, no `v_new` check, no lookup when the lane
database is gone, an unreadable other database ignored. Each was red in its own case, 7 failures in all. The run
exited by itself with the concurrency case failing, which is what the harness fix is for.

The tree was clean before this report was written and my clusters are gone.

### Phase 3: UI Review — N/A

Tooling only.

### Overall: PASS

### Non-blocking Suggestions

- MINOR: `exists` could refuse when `CONCERTINO_TICKET_ID` is missing or malformed, instead of looking only in `helio`.
  That closes the one path above for someone running the script by hand.
