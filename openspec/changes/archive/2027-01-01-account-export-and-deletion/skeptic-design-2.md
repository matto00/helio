## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at `000886961ba1c90a8f67a532a3a9f72e94007623` (plan files uncommitted in the worktree). `BE` below = `backend/src/main/scala/com/helio`.

### What I verified (with evidence)

- `prior-reports.sh`: `READY count=1`; I read `skeptic-design-1.md` in full.
- The orchestrator's three claims: the job starts 10 minutes after the request (D1, task 2.1): true. The queue gets `owner_gone` and a second pass after 24 h (D2, D13, task 2.2): true. "D16 is the single list of leftovers": it is the only list, but it is not complete (change requests 1 and 2).
- D4: read `UserRepository`, `MfaRepository`, `ShareTokenRepository`, `ResourcePermissionRepository`, `EmailLinkTokenRepository`, `ApiTokenRepository`, `McpRefreshFamilyRepository`. The six named writers plus `updateReturningGoogleUser` are all the unguarded ways to a session or credential. Token insert and refresh rotation already take the user lock and re-read. `FOR KEY SHARE` conflicts with the request's `FOR UPDATE`, and the second statement gets a fresh snapshot. OK.
- D9: `DataSourceWriteOps.delete` takes the source row, panels, then rooted pipelines; the design uses the same order. `data_sources` has no unique name. A `csv` source with a missing file fails in `EnginePreReadOps.fetchBytes` on both file stores (`GcsFileSystem.read` throws `NoSuchFileException`), so the run fails and does not write empty rows. `PipelineRootWrites.attachRoot` needs ownership of the source, so nobody can root a pipeline on it again between D9 and its delete.
- D9a: `PipelineStep.secondaryRows` fails the run when the source is gone. OK.
- D13 against `StoredObjectDeletionRepository` and `StoredObjectDeletionService`: today a `DerivedOnly` key is deferred for ever; the new rule closes that. The own row of a stuck source is `Authoritative`, but every retry queues the key again first, so nothing is lost.
- D14: `useGoogleSignIn("/settings#delete-account")` works: `safeReturnPath` keeps the hash, also through the second-factor step, and `useScrollToHashSection` exists.
- Access table `resource_permissions`: probed as `helio_privileged` in a rolled-back transaction on `helio_hel562`; see change request 3. Nothing left behind (count 0).
- V180 is still the newest migration on this base.

The shape is sound and nearly all of round 1 is answered well. What is left are four corrections of text, list and seeds. The first is not cosmetic: it is the privacy promise of the spec, and the coverage test cannot pass as written.

### Stated selection criterion
none stated

### Prior change requests

- skeptic-design-1.md #1: "**D9 rests on a false premise, and the page is untrue because of it.**"
  - "correct D9 and the inventory (task 5.1)" — RESOLVED (D9 "This is an ordinary case"; task 5.1 "the correction of D9")
  - "correct `texts.md`" — RESOLVED ("Other people" bullet: "Their pipelines lose the sources you added and stop updating; results they already saved stay with them")
  - "the \"explains the deletion\" requirement and a jest text check must cover both facts" — RESOLVED (spec, last requirement; task 4.5 "every text")
  - "list \"rows already saved in other people's pipelines are kept\" with the user-visible choices for the owner" — RESOLVED (Planner Notes, "For the owner")
  - "test D9 with the root added through the API by an editor" — RESOLVED (task 4.4)
- #2: "**Sources used other than as a root are not covered.** ... State what happens to each: step secondary input, upsert target, form panel, image panel `image_url`." — RESOLVED (D9a, spec scenario "Another user's step uses the deleted source", D16, task 4.4)
- #3: "**D9 and D13 together keep the deleted user's file for ever.** ... Decide and write down one rule ... Add a test with an image source of U as a root of A's pipeline that has run." — RESOLVED (D13 second bullet; spec scenario "Another user's saved result names a file of the deleted user"; task 4.4)
- #4, first point: "Give ONE explicit list of allowed leftovers (table, column, why), use it in the spec scenario and in the test as the only allowance, and seed each entry." — UNRESOLVED (D16 exists, but leaves out places that the plan's own cases fill; change requests 1 and 2)
- #4, second point: "\"Other users keep what is theirs\" lists the exceptions as complete, but misses: panels that A made on the deleted user's dashboards, Outputs (and their alert rules) that A made on the deleted user's pipelines, and A's panels elsewhere that show those Outputs. ... State clearly whether `OtherUsersPanels` covers A's panels showing A's own Output on U's pipeline." — RESOLVED (spec requirement, D11 second paragraph, Planner Notes)
- #5: "**D4 is incomplete: \"One hole remains\" is wrong.**"
  - Google sign-in with a second factor — RESOLVED (D4 writers `createChallenge`, `exchangeChallengeForSession`; task 4.2)
  - "`UserRepository.updateReturningGoogleUser` ... Make its updates conditional" — RESOLVED (D4)
  - "Guard the share-link insert ..., and say what happens to a grant inserted in the window, including one left behind by id" — RESOLVED (D4, and "sharing grants by id" in steps `dashboards` and `pipelines`)
- #6: "**\"RLS itself stops a wrong predicate from reaching another owner\" is not true while the deleted user still holds grants.**"
  - "Delete the rows with `grantee_id` = the user in the request transaction as well" — RESOLVED (D3.4)
  - "correct the sentence in D7" — UNRESOLVED (the new sentence, "only because the request removed every grant TO the user", is not true at the time the job runs; change request 3)
  - "keep the explicit owner predicate in every step. Task 4.4's mutation must include a source that A has shared with the deleted user" — RESOLVED (D7; task 4.4: a pipeline and a source)
- #7: "**Left-over migration tables hold user content and are not mentioned.**" — RESOLVED (step `old-settings`, D15, D16 last row)
- #8: "**A request or run already in progress can write a file back after it was deleted.** ... Close it ... and test it, or name it as an accepted leftover" — RESOLVED (D1, D13 second pass, spec scenario "A run writes a file again", task 4.3; the reason given has an error, see the first note)

### Criterion drift
Unchanged: none stated in round 1, none stated now.

### Verdict: REFUTE

### Change Requests

1. **D16 is not complete, so the spec requirement is untrue and D15 fails on the plan's own cases.** D16 and the spec ("SHALL remain only in ...") leave out at least:
   - **`pipeline_runs.error_log` of A's pipelines.** `PipelineStep.secondaryRows` fails with `"DataSource not found for join: <U's source id>"`. `StepExecutionException.from` keeps the message of an `IllegalArgumentException`, and `PipelineRunTerminalWrites` stores it. So exactly the run that D9a and the spec scenario demand writes the deleted source's id into a row that remains, AFTER the deletion. Failed runs from before can hold U's source name and id as well (`EngineSourceLoadOps`, `EnginePreReadOps.fetchBytes`: `data source '<name>' (id=<id>)`).
   - **`pipeline_runs.truncated_reads` of A's pipelines.** `PipelineRunSupport` lines 102 to 108 store `dataSourceName`, and for a paging stop `dataSourceId`.
   - **`assistant_proposal_outcomes.links` / `notes` of A.** `AssistantProposalLinks` stores id and name of the dashboards and pipelines an applied proposal touched, which can be U's shared ones.
   - **The things D8 hands over.** Their ids, titles and names were made by U, and D15 searches "each id, name and file key the seeds made". As written, a correctly handed-over panel or Output fails the test.
   - **Column names and values derived from U's source in A's rows**: `pipelines.last_source_schema`, `outputs.schema`, `data_sources.inferred_schema` of a source A's upsert writes, `pipeline_run_assertions.observed` / `message`. "Results" in D16 names other tables only.

   Required: go through every `text` and `jsonb` column of every table in the migrated schema (`information_schema.columns`), not through the list above only. For each that can hold an id, name, file key or value of U in a row that stays, put it in D16 by table AND column, or say which step cleans it. Word the spec requirement so that it covers the same set (it has no word for run records or handed-over items). D15 seeds each entry, and runs A's pipelines once BEFORE and once AFTER the deletion, with the search after the second run. Keeping these rows is acceptable; they are A's run history.

2. **A file can stay, and the plan says in three places that none does.** D13 lets an authoritative holder win: a row in A's own dataset that holds U's `form-uploads/` key (A's pipeline reads U's dataset and upserts into A's) keeps the file. That choice is reasonable. But D15 says "The file store must be empty of the user's files", the spec says stored files are removed "also when another user's saved results name the file" and "none of their stored files exist", and the text on the page lists "files" as deleted without an exception. D16 mentions only "file keys". Required: name the FILE as a leftover in D16, except it in the spec requirement and its scenario and in D15, seed it (the file is there after both drains and goes when A's row is deleted), and add it to the "For the owner" list. If you prefer to delete it, change D13 instead. The ticket's "no stored file left" makes this the owner's choice, so it must be visible to them.

3. **A grant TO the deleted user can appear after the request, so D7's second guard is not there when it is needed.** `PermissionService.grant` and `PipelinePermissionService.grant` take a grantee id from the OTHER user's request and insert it (`ResourcePermissionRepository.insert`); the foreign key is satisfied as long as the user row exists, which is 10 minutes at least and up to 30 days for a job that keeps failing. Probe: with the grant inserted after the clean-up, `helio_can_access_pipeline` is true for the deleted user, and that function is what admits DELETE on A's saved rows, history and insights. D4's guard reads "the user row" and does not say whose; `insert` today does not even get the granter. Required: (a) D4 says that the grant insert checks BOTH the granter and the grantee, in id order, with a refusal that does not tell the granter that the other account is being deleted; (b) every attempt of the job removes grants TO the user again before its first step that runs "as the user" (this also covers an older revision during a deploy); (c) the D7 sentence refers to that; (d) task 4.2 has the race for the grantee side.

4. **What the user typed into other people's forms stays, and nobody is told.** D8 keeps A's `dataset_rows` that U submitted and only clears `submit_user_id`. Those rows hold content that U entered, possibly personal, and files they uploaded through the form. This is a sensible rule (the rows are A's), but it is in neither D16, nor the spec's remaining places, nor `texts.md`, nor the "For the owner" list. The ticket requires the page to say what is kept. Required: add it to all four, for example on the page: "Panels and Outputs you added to their dashboards and pipelines, and what you entered in their forms, stay with them." Seed one such row, with a file, in D15.

### Non-blocking notes

- D1 and D13 give a wrong reason: "no HTTP request lives longer than 300 s" and "Requests cannot do it: they have ended before the job starts". An assistant turn that outlasts its request timeout goes on in the server (`AssistantConversationRoutes` line 235: "the turn keeps running"), and a Pekko timeout never stops the work behind a request. The outcome holds anyway, because the second pass covers every known key and the foreign keys stop new rows. Say that instead, and make sure transcripts "without a row" are queued with `owner_gone` and the 24 h as well.
- D3.4: say that "waiting auto-runs" means those of the user's OWN pipelines. An auto-run that U triggered on A's pipeline is A's; its foreign key clears the user.
- D8: clear `dashboards.created_by` by its own value too, not only `panels.created_by`.
- D12: a job that kills its process logs nothing at the third attempt, because only a failure logs. Log an error at the claim when `attempts` is already 3 or more.
- D2: "RLS enabled and forced with a deny-all policy" follows the sentence about `stored_object_deletions`; say that it means `account_deletions`.
- The proposal still says "an empty placeholder source"; D9 chose one that fails on purpose. Use D9's wording.
- D9: A sees the general text "Pipeline execution failed" for the placeholder, since a missing file is not a step error. The source's name is the only hint, which seems enough.
