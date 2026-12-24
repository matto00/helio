## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `26f9f1e3185801ade82c2545f37032fbb8c4c407`, against base `3bb55c6700161bbf4714f38dbf31b568900c1cbf`
(resolved live).

### Phase 1: Spec Review — PASS

Issues: none.

- `devData.delete` and `devData.exists` are set and backed by a tracked script. Kind and id come only from the two
  fixture variables; the id is bound (`\bind`), and the delete targets one exact row.
- Foreign keys: my own dump of the migrated schema has 41 inbound keys on `users` (11 NO ACTION, 27 CASCADE, 3 SET
  NULL), as the design says.
- `probe` is left out, with the reason in `docs/dev-data-teardown.md`.
- Docs and spec compared with the code: id form, kinds and reach lists, accepted setting, server checks, name-only
  messages, `absent` rules and leftovers all match. `node_snapshots` and `resource_permissions.resource_id` do lack a
  foreign key.
- Task 4.3 (the CI log) is open, correctly: it can only be done after the push.
- `CONSTRAINTS` is empty.

### Phase 2: Code Review — PASS

Issues: none blocking.

Run by me in the worktree:

| Gate | Result |
| --- | --- |
| `npm run selftest:dev-data` | exit 0, 95 pass, 0 fail, 0 skipped, 102 s |
| `npm run lint`, `npm run format:check` | exit 0 |
| `check:precommit-ci-parity` and its selftest, `check:ci-complete-needs`, `check:ci-sbt-guard`, `check:workflow-tag-namespaces` | exit 0 |
| `check:repo-integrity`, `check:spec-structure`, `check:openspec`, `check:schemas`, `check:test-temp-dir-hygiene`, `check:e2e-user-cleanup`, `check:e2e-user-cleanup-core:selftest`, `check:no-credential-leak`, `check:e2e-evidence-paths` | exit 0 |
| `openspec validate --strict` | valid |

Not run: Jest, sbt, frontend build. The diff has no `frontend/**` or `backend/**` file.

**Attempts to break it** (my own throwaway cluster, the harness's `main` with a port):

- A user with a row in every owned table plus full dashboard, pipeline and source graphs, beside a person with the
  same: after the delete, every table's fingerprint equals the one from before the user was created, except
  `stored_object_deletions` (the documented queue).
- A dashboard, pipeline and data source under a shared account leave only the folders (and the source) that were
  created separately.
- Another user's zoom row on the dashboard: refused. A user's submission in someone else's dataset: that row stays.
- `ALTER ROLE ... SET search_path` to a schema with a decoy `dashboards` table and `count()`, `row_security=off` and
  FORCE RLS: still `present`, still the right row.
- Row locked by another session: `exists` says `present`; `delete` fails after 10 s and the row stays.
- Database with connections disabled: error, not `absent`.
- E-mails with a trailing newline, an upper-case domain or a subdomain: refused.
- Nine more hostile settings (`#` tail, `&&`, zone id, `05432`, a password holding `&NAME=`, NUL): no value shown.
- Scale (13,000 users, 65,000 panels, 200,000 neighbour rows): small user 35 ms, source with 100,000 rows 612 ms, user
  with 100,000 rows and 20,000 runs 746 ms. The limit is 90 s.
- `exists` with this lane's real setting, read-only on `helio`: random ids give `absent` for all four kinds, the system
  user gives `present`.

**Mutations re-run.** 16, applied in memory by a Node preload hook, so no file was edited; four runs of four:

- Red, each in the case expected: `pipeline_roots` exemption widened; no `cloudsqladmin` check; READ COMMITTED; missing
  `helio` reads absent; one delete pass; no `-X`; ownerless root allowed; no system-user guard; no other-owner check;
  `PG*` inherited; any database in the id; any server address accepted.
- Survived, all secondary safeguards: `PGHOSTADDR` unset, `IF v_new <> 1`, `FOR UPDATE` on the user row, and the
  `0`/`1` check in `oneOrNone`. Neither `PGHOSTADDR` nor `v_new` guards a case that is reachable today.

The tree was clean before this report was written and my clusters are gone.

### Phase 3: UI Review — N/A

`openspec/specs/**` and the other triggers are untouched (only a change-directory spec delta); tooling only.

### Overall: PASS

### Non-blocking Suggestions

- MINOR: a row recorded under the wrong kind (a pipeline's id as `dashboard`), or with `helio/` when it is in the lane
  database, reads `absent`, so teardown passes and the row stays. The answer is correct for what was asked, but one
  sentence in the "Recording a row" section would warn agents.
- MINOR: the doc does not say that SET NULL links are cleared in rows that stay (for example `submit_user_id` on
  another person's dataset row), or that submissions other users made into a deleted dataset go with it. Both are design
  D6 decisions.
- MINOR: list the four surviving mutations above under "Not mutated" in `measurements.md`.
