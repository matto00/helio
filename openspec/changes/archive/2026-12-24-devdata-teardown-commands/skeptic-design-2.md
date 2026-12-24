## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)

Reviewed at HEAD 3bb55c670 (the plan files are uncommitted). I used my own throwaway cluster (port 55498, migrated with
this worktree's V*.sql, one transaction per file), now stopped and deleted. I ran read-only queries on the shared `helio`.

- Foreign keys: I listed all 82 in `public`. `users` has 41 inbound (11 NO ACTION, 27 CASCADE, 3 SET NULL), as stated.
- D7's lists against the catalog's cascade tree:
  - `pipeline`: every reachable table is listed except `panels`, which is refused on purpose.
  - `dashboard`: complete.
  - `data-source`: complete except `pipeline_roots`, which is refused on purpose.
- The exempt pair `pipeline_roots.data_source_id` is sound. Seen from the source side, the same row still hangs from an
  unreached pipeline, so it is refused.
- Every SET NULL key is a provenance or link annotation, and no CHECK constraint blocks the NULL.
- I seeded the ordinary run: source S, pipeline P with output O, an alert rule and event on O, dashboard D with a form
  panel and an output panel, and a dataset row submitted from the form panel.
  - Deleting S first failed on the zero-root trigger. Deleting the user first failed on a NO ACTION key. D6 step 4's
    retry of trigger and foreign-key errors is therefore needed and sufficient for this seed.
  - Deleting D, then P, then S in REPEATABLE READ succeeded. The dataset row survived D with `submit_panel_id` NULL, and
    everything was gone at the end.
- D3 on this machine: a login to localhost:5432 is a superuser session with server address `::1`, so the checks can pass.
  I logged in as the OS user, not with the lane's own setting; task 4.1 covers that.
- `runs-on: ubuntu-latest` for the CI jobs. Not verified here: that the image has `initdb`. Task 4.3 covers it.

### Stated selection criterion

"Goals: never a false `absent`; never delete a row the run did not record; never print a connection value."

### Prior change requests

- skeptic-design-1.md #1: "D7 deadlocks on the ordinary write-back loop. [...] Required: a SET NULL change must not refuse
  in this case. Simplest, and preferred: drop the SET NULL refusal from D6 and D7 altogether. [...] Update the spec
  requirement ("or a row outside that set would be changed"), D6's last paragraph and task 3.3 to match. Add this seed as
  a selftest case: recorded in creation order, all of it is gone after the passes."
  - Drop the refusal: RESOLVED (D6 step 3, "A SET NULL key never refuses"; the seed above comes away).
  - Spec, D6 and task 3.3: RESOLVED (the spec now names only removed rows and has a "come away in passes" scenario; 3.3
    lists cascade refusals only).
  - Selftest case: RESOLVED (task 3.4 (a)).
- skeptic-design-1.md #2: "D6's claim that two interlocked users "clear each other" is false when the interlock is mutual,
  and task 3.4 can be read as requiring it. [...] Either resolve it or state it: say in D6 and the doc that a mutual
  ownership interlock is a loud, permanent refusal and what the operator does. Reword 3.4 to the one-way interlock in both
  recording orders, and add a mutual case that asserts the chosen outcome."
  - State it: RESOLVED (D6, last paragraph, with the operator's step). The doc is written in task 2.7; see the notes.
  - Task 3.4: RESOLVED (3.4 (b) and (c)).
- skeptic-design-1.md #3: "A pipeline with an alert rule can never be torn down. [...] Add both tables to the list (the
  owner check still applies), or record in D7 and the doc why this is refused and the way out." RESOLVED (both tables are
  in D7's `pipeline` list; task 3.4 (d); my seed confirms the cascade).
- skeptic-design-1.md #4: "One reachable false `absent` is not disclosed. [...] state in D1/D4, Risks and
  `docs/dev-data-teardown.md` that an id always means the server on localhost:5432, that rows in a cluster the run starts
  itself must not be recorded, and that the run deletes that cluster itself. Qualify the spec's "never answers a false
  absent" the same way."
  - D1 and the spec: RESOLVED (both say it, the spec as a SHALL NOT).
  - Risks: RESOLVED (not repeated there, but D1 states the limit in full, so the disclosure exists).
  - The doc: RESOLVED at plan level, because the spec binds it. See the notes.

### Criterion drift

Unchanged.

### Verdict: CONFIRM

### Non-blocking notes

- Task 2.7 does not list what the doc must say. It is the only text other agents will read, so it needs: the id form; the
  localhost:5432-only rule and "do not record rows of a cluster you start"; the mutual interlock and its way out; the
  leftovers (grants, files); why there is no `probe`. The final gate will check these.
- Task 4.1: if the lane's real setting is refused, every teardown would fail. That result must reopen D2, not only be
  reported.
- `owner_id` is nullable on `panels`, `dashboards` and `pipelines`. D6 step 3 covers "names another user" and "has no owner
  column", not a NULL owner. The shared database has none today. Compare with `IS DISTINCT FROM`, so that a NULL owner is
  refused.
- `dashboards`, `pipelines` and `data_sources` ids are `text`; only `users.id` is `uuid`. Take the bind cast from the kind
  map.
- Two foreign keys are composite (`dashboard_folder_assignments`, `resource_folder_assignments`). The catalog walk must
  join on all key columns.
- D6 says "all six" SET NULL keys. There are seven constraints under six column names.
- The migrations must be applied one transaction per file (`psql -1`). V94 fails without it, because it uses
  `ON COMMIT DROP` style temporary tables.
