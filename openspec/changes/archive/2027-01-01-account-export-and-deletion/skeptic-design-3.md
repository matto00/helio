## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at `000886961ba1c90a8f67a532a3a9f72e94007623` (plan files uncommitted in the worktree). `BE` below = `backend/src/main/scala/com/helio`.

### What I verified (with evidence)

- `prior-reports.sh`: `READY count=2`; I read both reports in full, and every plan file.
- Schema of `helio_hel562` (V180): every foreign key, every `text`/`jsonb`/array column, every trigger and every policy read from the catalog and compared with D2, D7, D8 and D16. `origin/main` still ends at V180.
- D8, D9, D10 probed in a rolled-back transaction as `helio_privileged`: insert the placeholder owned by A, repoint A's only root, hand U's Output on A's pipeline to A, delete U's source, delete U. All succeeded, A's Output survived with the new owner, U's file key was queued once. Nothing left behind (user count unchanged).
- Grants: `helio_privileged` has SELECT, INSERT, UPDATE and DELETE on every table that the privileged steps touch, and only SELECT and INSERT on `audit_events`. Every privileged step of D3, D7 and D10 is possible without a superuser.
- D13 against `StoredObjectDeletionRepository.classify` and `StoredObjectDeletionService.process`: an `Authoritative` key is dequeued, and that holder's own delete queues it again, so the "file stays while A's dataset row names it, then goes" rule works. `DerivedOnly` is deferred today, which `owner_gone` closes. The dataset trigger queues only `form-uploads/` keys, and A's own copies are authoritative, so U's deletion cannot remove A's file. Keys `images/<id>` and `form-uploads/<uuid>` hold no user id; transcript keys do, as D13 says. Both file stores can list a prefix.
- D8 and form panels: a form submit writes in the context of `panel.ownerId`. A handed-over form panel therefore acts as A, and its `dataSourceId` can only name a source that the person who set it owned (`FormBindingValidator`, `PanelUpdateValidation`). A gets nothing of U.
- D7: audit entries are written by services, not by the repositories the job calls, so the job adds only its two entries.
- User id in rows that stay: `connectors.completed_by` can only be the connector's owner or `anonymous` (`ConnectorCompletionService.resolveValidToken`), so it goes with the connector. D16's closing sentence holds for the stored columns I traced.
- Driver's checks: failing job (D12: error at the third failure, at the claim, and hourly after 24 h), blanked values (end of D3), freed address (D5), hand-over (D8), placeholder (D9). All answered.

### Stated selection criterion
none stated

### Prior change requests

From skeptic-design-1.md (items it already shows as resolved in round 2 were checked again against the current text):
- #1 "**D9 rests on a false premise, and the page is untrue because of it.**"
  - "correct D9 and the inventory (task 5.1)" — RESOLVED (D9 "This is an ordinary case"; task 5.1)
  - "correct `texts.md`" — RESOLVED ("Other people" bullet)
  - "the \"explains the deletion\" requirement and a jest text check must cover both facts" — RESOLVED (last spec requirement; task 4.5)
  - "list \"rows already saved in other people's pipelines are kept\" with the user-visible choices for the owner" — RESOLVED (Planner Notes)
  - "test D9 with the root added through the API by an editor" — RESOLVED (task 4.4)
- #2 "**Sources used other than as a root are not covered.** ... State what happens to each" — RESOLVED (D9a, spec scenario, D16, task 4.4)
- #3 "**D9 and D13 together keep the deleted user's file for ever.** ... Decide and write down one rule ... Add a test" — RESOLVED (D13, spec scenario, task 4.4)
- #4 "Give ONE explicit list of allowed leftovers (table, column, why), use it in the spec scenario and in the test as the only allowance, and seed each entry." — RESOLVED (D16, rebuilt from the schema; D15; spec requirement uses the same groups. Remaining column detail: first note below)
- #4 "\"Other users keep what is theirs\" lists the exceptions as complete, but misses ... State clearly whether `OtherUsersPanels` covers A's panels showing A's own Output on U's pipeline." — RESOLVED (spec requirement; D11)
- #5 "**D4 is incomplete: \"One hole remains\" is wrong.**" — RESOLVED, all three points: challenge and exchange, Google update, share link and grant (D4, task 4.2)
- #6 "Delete the rows with `grantee_id` = the user in the request transaction as well" — RESOLVED (D3.4)
- #6 "correct the sentence in D7" — RESOLVED (D7 last paragraph now states why no grant exists: request, D4 refusal, `hand-over` in every attempt)
- #6 "keep the explicit owner predicate in every step. Task 4.4's mutation must include a source that A has shared" — RESOLVED (D7; task 4.4)
- #7 "**Left-over migration tables hold user content and are not mentioned.**" — RESOLVED (step `old-settings`, D15, D16)
- #8 "**A request or run already in progress can write a file back after it was deleted.**" — RESOLVED (D1, D13, spec scenario, task 4.3)

From skeptic-design-2.md:
- #1 "**D16 is not complete, so the spec requirement is untrue and D15 fails on the plan's own cases.**"
  - "**`pipeline_runs.error_log` of A's pipelines.**" — RESOLVED (D16 row "others' `pipeline_runs`", runs after the deletion named)
  - "**`pipeline_runs.truncated_reads` of A's pipelines.**" — RESOLVED (same row)
  - "**`assistant_proposal_outcomes.links` / `notes` of A.**" — RESOLVED (D16, with `reason`)
  - "**The things D8 hands over.**" — RESOLVED (D16 second row; spec "things handed over to them")
  - "**Column names and values derived from U's source in A's rows**" — RESOLVED (D16: `last_source_schema`, `outputs.schema`, `inferred_schema`, assertions)
  - "go through every `text` and `jsonb` column ... put it in D16 by table AND column, or say which step cleans it" — RESOLVED (D16 covers every column I found that can hold U's own content, names, files or source ids. What it does not spell out is only columns that point at the handed-over items, which the rule already allows: first note)
  - "Word the spec requirement so that it covers the same set" — RESOLVED (spec "only in rows that another user owns: ...")
  - "D15 seeds each entry, and runs A's pipelines once BEFORE and once AFTER the deletion" — RESOLVED (D15 second bullet)
- #2 "**A file can stay, and the plan says in three places that none does.** ... name the FILE as a leftover in D16, except it in the spec requirement and its scenario and in D15, seed it ..., and add it to the \"For the owner\" list." — RESOLVED (D16 third row; spec requirement and two scenarios; D15 "except the one that A's own dataset row names (seeded ...)"; Planner Notes)
- #3 "**A grant TO the deleted user can appear after the request**": (a) both parties checked, in id order, neutral refusal — RESOLVED (D4); (b) every attempt removes grants first — RESOLVED (`hand-over`, runs before any step that deletes as the user); (c) D7 sentence — RESOLVED; (d) race for the grantee side — RESOLVED (task 4.2 "grant from either side")
- #4 "**What the user typed into other people's forms stays, and nobody is told.** ... add it to all four ... Seed one such row, with a file, in D15." — RESOLVED (D16, spec scenario, `texts.md`, Planner Notes; D15 "each seeded", task 4.4)

### Criterion drift
Unchanged: none stated in rounds 1 and 2, none stated now.

### Verdict: CONFIRM

The plan is safe to build: access ends under one lock, every step can be repeated, other owners' data has an explicit guard plus RLS, and the coverage test is derived from the schema.

### Non-blocking notes (for the executor)

1. **D16, columns that point at handed-over things.** If D15 searches the ids of Outputs, panels, steps or roots that U made inside A's things, it will also hit `dataset_rows.submit_panel_id`, `alert_rules` and `alert_events.target_output_id`, `output_insights` and `output_snapshot_history.output_id`, `pipeline_roots.id`, every `node_step_id`, `root_id` and `parent_step_id`, `pipeline_run_assertions.step_id`, and the row count JSON of `pipeline_runs` and `pipelines`. An editor can also rename A's dashboard (`dashboards.name`). Add these to the D16 row "what the user made inside other people's things" with that reason. Any OTHER hit of the test is a defect, not a new line for the list; say in the pull request what was added.
2. **D9 then delete.** The placeholder swap and `DataSourceRepository.delete` are two transactions, and the existing delete cascades silently into other owners' pipelines. Make the source step refuse (a failed attempt, retried) when a root of another owner is still on the source, checked under the source row lock. For the same reason let D10 refuse when the user still owns any `data_sources` row, instead of letting `DELETE FROM users` cascade into it. It needs a request that outlived the 10 minutes, so it is rare, but this is the one silent loss of another user's work.
3. **Audit rows hold more ids than the user's.** `audit_events.resource_id` names the user's dashboards, sources and so on, and metadata has `sourceOwnerId` and `sourcePanelId`. D16's columns already allow it; its "What" cell and the spec sentence "only in rows that another user owns" should say "or in the audit log".
4. **Transcripts without a row (D13).** "Repeating replaces the earlier such row" moves `not_before` 24 h on at every attempt, and attempts are at most 6 h apart, so these files would wait as long as a later step keeps failing. Keep the earlier time when a row for the key exists, and queue one immediate delete as for the others.
5. `GET /api/account/deletion` should refuse a token like the POST does, and this should have a test.
