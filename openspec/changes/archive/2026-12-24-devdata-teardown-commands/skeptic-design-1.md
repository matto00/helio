## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

Own throwaway cluster (Postgres 18.7, port 55499, since stopped and deleted), migrated with this worktree's 161
migration files (V1..V169, 1.1 s). Reviewed at HEAD 3bb55c670.

- Foreign keys on `users`: 41 (11 NO ACTION, 27 CASCADE, 3 SET NULL). The design's numbers are right.
- `psql`: `\getenv id FID`, `SELECT ... $1::uuid \bind :id \g`, `set_config(..., $1, true) \bind`, then
  `current_setting` inside a `DO` block all work in one REPEATABLE READ transaction. A `RAISE` with `ON_ERROR_STOP`
  exits 3 with an `ERROR:  dev-data: ...` line. D5 and D9 are workable.
- D6's race claim holds: with a snapshot open, another session added a pipeline reading source S; deleting S then failed
  with `could not serialize access due to concurrent update` from the cascade.
- Contract at c31bb70 (`fixtures-ledger.cjs`): only exit 0 with exactly `present`/`absent` counts; newest first;
  repeats only while something comes away; the ticket id is upper-cased and exported; commands run in the worktree, else
  the main checkout. D1, D4 and the exit codes fit it.
- Production tunnel: a Cloud SQL login is never superuser, so it is refused by D3 however it is forwarded. The only
  passing tunnel is to another superuser Postgres, which the design discloses. Not an issue.
- Setting precedence matches `DevEnv.runEnv` (a present process key wins, even when empty).
  `docs/cloud-dev-setup.md:31` does create a SUPERUSER.
- CI: the `frontend` job has no `if`, and is in `ci-complete`'s `needs`. A CI-only step does not break
  `check-precommit-ci-parity` (it checks hook to CI). Not verified locally: that the runner image has `initdb`; task 4.3
  covers it.
- Shared dev database, read-only: V155; no non-uuid dashboard, pipeline or data-source id.

### Stated selection criterion

"Goals: never a false `absent`; never delete a row the run did not record; never print a connection value."

### Verdict: REFUTE

The safety half is sound. The refusal rules in D6 and D7 can lock a legitimate run in a cycle that no later pass clears,
which contradicts the design's own claim that such a run "ends clean".

### Change Requests

1. **D7 deadlocks on the ordinary write-back loop.** Take one account with: dataset source S, pipeline P on S with output
   O, dashboard D holding a form panel (which submitted a row to S) and a panel showing O. All recorded. I seeded exactly
   this and counted each rule's trigger:
   - D is refused: one `dataset_rows` row outside its closure would get `submit_panel_id` set to NULL;
   - P is refused: it reaches a `panels` row, which is not in its list;
   - S is refused: it reaches a `pipeline_roots` row, which is not in its list.

   No pass makes progress, so teardown always fails and the worktree is kept. A plain `DELETE` of D was harmless: the
   dataset row stayed, with the provenance column NULL, which V149's comment says is the purpose of that key.

   Required: a SET NULL change must not refuse in this case. Simplest, and preferred: drop the SET NULL refusal from D6
   and D7 altogether. All such keys are provenance or link annotations (`submit_*`, `triggered_by_*`,
   `access_credential_id`, `payload_id`), no row is deleted, and it is what the product does. If you keep it for rows of
   another owner, define how the owner of an owner-less row (`dataset_rows`) is found, and allow the same-owner case.
   Update the spec requirement ("or a row outside that set would be changed"), D6's last paragraph and task 3.3 to match.
   Add this seed as a selftest case: recorded in creation order, all of it is gone after the passes.

2. **D6's claim that two interlocked users "clear each other" is false when the interlock is mutual, and task 3.4 can be
   read as requiring it.** One direction works. If A has a row on B's dashboard and B has one on A's (a
   `user_dashboard_zoom` row or a panel each way), rule 3a refuses both, forever. The same happens with mutual SET NULL
   links if that rule stays. Either resolve it or state it: say in D6 and the doc that a mutual ownership interlock is a
   loud, permanent refusal and what the operator does. Reword 3.4 to the one-way interlock in both recording orders, and
   add a mutual case that asserts the chosen outcome.

3. **A pipeline with an alert rule can never be torn down.** `alert_rules.target_output_id` and
   `alert_events.target_output_id`/`alert_rule_id` cascade from the pipeline's outputs, are not in D7's `pipeline` list,
   and `alert-rule` is not a kind, so no later pass can help. The rule cannot outlive the run's own pipeline. Add both
   tables to the list (the owner check still applies), or record in D7 and the doc why this is refused and the way out.

4. **One reachable false `absent` is not disclosed.** The id names a database but not a server. The lane rules allow a
   run its own cluster on another port. A row recorded there as `helio_hel<N>/<uuid>` or `helio/<uuid>` is looked up on
   5432 and reads `absent`, while its row still exists. No mechanism is asked for: state in D1/D4, Risks and
   `docs/dev-data-teardown.md` that an id always means the server on localhost:5432, that rows in a cluster the run
   starts itself must not be recorded, and that the run deletes that cluster itself. Qualify the spec's "never answers a
   false absent" the same way.

### Non-blocking notes

- Task 4.1 should run once with the setting the lane really has (its `backend/.env`, loaded in-process by the script),
  not only a synthetic one. `helio-env-vars` documents credentials embedded in the URL, and D2 refuses a `password`
  parameter; if the real setting has that form, every teardown fails. Reporting accepted or refused is enough.
- `backend/.env.example` ships `DB_USER=` empty. Say that an empty `DB_USER` counts as none, so the URL's `user` applies.
- The per-table retry in D6 step 4 must catch only foreign-key and trigger failures, not serialization failures, lock
  timeouts or cancellation.
- The walk sees foreign keys, not triggers: deleting a panel strips its layout item from the dashboard row
  (`hel1456_strip_deleted_panel_layout_items`), even on another user's dashboard. That is correct cleanup, but word the
  spec as "through a foreign key" so it stays true.
- Risks say upload files and conversation folders stay. V128/V132 delete triggers queue those objects and a running
  backend removes them. Check before documenting it.
- Schema-qualify the tables (`public.users`), so a role-level `search_path` cannot matter. On the CI runner give the
  test server its own socket directory; the Debian default is not writable there.
- After the sync, a lane branched before this merge has no `scripts/dev-data.cjs`, and teardown runs in its worktree. It
  fails loudly. Tell the driver to sync when no such lane is open.
- The catalog walk is more than the present risk needs, but it is cheaper to maintain than a table list. Dropping the
  SET NULL rule (item 1) removes its least useful part.
