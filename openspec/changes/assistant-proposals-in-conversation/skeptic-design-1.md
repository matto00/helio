## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6779ed8015d6d8b035f75ccfc173416c0de40fb0 (change dir untracked; planning artifacts only).

### What I verified (with evidence)

Design Context claims, checked against the tree:

- Conversation storage: `V80__assistant_conversations.sql` has `id TEXT PRIMARY KEY`, ENABLE + FORCE RLS, policy
  `owner_id = current_setting('app.current_user_id')::uuid`. `AssistantConversationService.appendTurn` (lines 90-112)
  reads the blob, appends, writes the blob, then `repo.touchUpdatedAt`; there is no transaction across them. Confirmed.
- Messages route: `AssistantConversationRoutes.scala:271-277` decodes arbitrary `ClaudeToolMessage` turns (model
  stripped) and appends them. The transcript is user-writable. Confirmed.
- HEL-1522: `V131__patch_set_applied_proposals.sql` has the same RLS shape. `PatchSetApplyOnce.run` releases the claim
  only when no write survived (every edit `rolledBack`, or a `Left`); it keeps the claim on a failed Future,
  `recreated` or `unrecoverable`. The minted id is written into the tool_result at `AssistantToolExecutor.scala:371-373`.
  Confirmed.
- Apply services:
  - `DashboardProposalService.apply` = validate, then `createAll`. A `Left` from a panel or layout step runs
    `deleteInternal(...).map(_ => Left(err))`, which ignores the delete's own result. A failed Future in
    `createPanels`/`applyLayout` has no compensation.
  - `PipelineProposalService.apply` = structure check, dry run, `resolveAllRoots`, `createPipeline`. A failed or blocked
    run calls `rollbackAll` (`ProposalCreateOps.scala:91-104`). Source cleanup can leave a source behind and only logs
    it (HEL-989 note, lines 73-78). `PipelineRunService.submit` runs the pipeline inside the apply request
    (`runPipeline`), so how long an apply takes depends on how long the run takes.
  - `CombinedProposalService.apply` runs pre-checks, then the pipeline phase, then the dashboard phase, and on a
    dashboard failure calls `pipelineProposalService.rollback`.
  - `PatchSetApplyService.apply` resolves, runs the stale check, then `PatchSetApplyOnce.run`.
  None of the four applies in one transaction. Confirmed.
- Routes: `PipelineProposalRoutes`/`CombinedProposalRoutes` add nothing between the route and the service except
  `RunResponseMarshalling.chunkedJson`, which only changes framing. The general request timeout is Pekko's 20 s
  (`application.conf`; only converse extends its own). Confirmed.
- The response class is shared: `detailOf` builds one `AssistantConversationResponse` for create, GET and (through
  `detailOfConverse`) converse (`AssistantConversationRoutes.scala:106-130`).
- Frontend: `extractProposal` returns only the latest successful proposal, and `ActiveConversationPanel.tsx:283`
  renders one `ProposalHandoff`. The four review components import `Modal`. Page wrappers are 297/211/171/302 lines.
  `converseRecovery.ts` has `RecoveryWindowMs = 300_000` and `PollIntervalMs = 3_000`. Confirmed.
- Review-route callers (grep of frontend/src and e2e): `/pipeline-proposals/review` and `/combined-proposals/review`
  are reached only from `ProposalHandoff` and their own DEV fixtures and tests. `/proposals/review`'s only prod
  navigation is `ProposalHandoff.tsx:39`; without router state outside DEV, `ProposalReviewPage` renders "nothing to
  review" (lines 77, 195-205). `/patch-sets/review` is also used by `RefinementDialog`. The hel1585 tour visits
  `/pipeline-proposals/review` (`e2e/support/hel1585-document-never-scrolls.ts:79-81`). Confirmed.
- V159 is free: the tail of `git ls-tree origin/main .../db/migration/` is V158. `RlsPolicyGuardSpec` keeps an explicit
  `rlsTables` allowlist (line 79), which the new table must be added to.
- The folded notes' premises hold: `helio-mcp/src/apiTypes/panels.ts:147` says `sort` is "derived into
  config.timelineOptions.sort", while its neighbours are `@deprecated Ignored...`. `shared/resourceNames/fields.ts:161`
  returns "an object" for a non-flat object.
- HEL-2154 (Linear): the root cause is unknown. The ticket says "The page actually rendered an error state, so this may
  be a real intermittent failure in the app". The page's data loading is `fetchConnectors` plus the name index, which
  D9 moves into the card.

On the specific questions:

1. Claim, apply, finalize. The claim is race-safe. An `INSERT ... ON CONFLICT DO NOTHING` on the primary key, then
   `UPDATE ... WHERE status='failed'`: under READ COMMITTED the second writer re-checks the WHERE after the first commits
   and changes 0 rows. So double click, two tabs and retry-after-refresh cannot run two concurrent applies. Refresh
   mid-apply is sound: the row is `applying` and the card only polls. "Interrupted" points the right way (terminal).
   **The failed-then-retry path is not safe as written** (CR1).
2. AC coverage. AC1, AC2 and AC5 are covered by design. AC3 is only partly covered for patch sets (CR3). AC4: retiring
   the two assistant-only routes and keeping `/patch-sets/review` for `RefinementDialog` is a reasonable reading.
   Keeping `/proposals/review` in prod builds is not (CR5). All five folded notes are covered by D11.
3. RLS is sound. The policy shape matches V80/V131. FORCE is present. An FK RI check bypasses RLS, but conversation
   ownership is checked first. `ON CONFLICT DO NOTHING` needs only the INSERT check. The table must be added to
   `RlsPolicyGuardSpec.rlsTables`, and the RLS spec must run as a non-superuser (planned).
4. Size: this does not reasonably fit 3 cycles (CR9).
5. Evidence-shaped non-evidence: see CR6.

### Verdict: REFUTE

### Change Requests

1. **Failed-then-retry can apply twice (D2 step 4, D7, D8 `failed`).** D2 records every failure as a retryable `failed`,
   including:
   - (a) a failed Future, where compensation may never have run (`DashboardProposalService.createAll` has no recover
     around `createPanels`/`applyLayout`);
   - (b) a dashboard `Left` whose `deleteInternal` failed (its result is discarded: `.map(_ => Left(err))`);
   - (c) a pipeline or combined `Left` where `InlineSourceCleanup` left a source behind (logged only);
   - (d) a patch set whose `failure` is present but whose edits are `recreated`/`unrecoverable`. HEL-1522 deliberately
     keeps the claim in this case, so a retry would read "already applied" and be recorded as a confusing `failed`.
     When the tool_result has no UUID, nothing protects against a second apply at all.

   A retry in any of these cases writes a second dashboard, source or edit, which the ticket calls a defect. Define
   retryability per kind in the design:
   - `failed` (retryable) only when the apply guarantees nothing survived: a `Left` before the first write, or a rollback
     the service reports as complete;
   - every other failure becomes a terminal state ("may have partly applied; check X before asking for a new
     proposal"), mirroring `PatchSetApplyOnce`'s release rule;
   - a failed Future is always terminal.

   If that needs the services to report rollback completeness, say which signal is used. Also confirm whether a
   proposal pipeline can contain a write-back (`upsertsource`) or AI step. Rollback does not undo rows a run already
   wrote, so a retry after a failed run would write them again; such a failure must also be terminal.
2. **The shared response class will wipe outcomes (D5).** `AssistantConversationResponse` is built by the same `detailOf`
   for create, GET and converse. D5 makes `proposalOutcomes` "always present", defers the converse decision to the
   executor, and seeds the slice "from the conversation detail". If converse answers `[]` (no table read), the slice is
   overwritten after the next message. An applied card then turns actionable again until a reload. Decide now: either
   every response of that class carries the real outcomes (create: `[]`; converse: read from the table), or the field is
   absent outside GET and the slice ignores an absent field. Add a jest case: send a message after an apply, and the card
   stays "Applied".
3. **AC3 for patch sets is deferred and allowed to drop silently (D4).** "The executor derives it ... and reports any
   edit kind it cannot map, which then contributes no link" leaves the mapping undecided and permits an AC3 gap. The
   target kinds are fixed (`schemas/patch-sets/patch-set.schema.json:123`: panel, dashboard, dataSource, pipeline,
   pipelineStep, output). Specify for each kind and op what the card shows:
   - panel (update/delete/create) → its dashboard (name the field the resolved edit provides);
   - dashboard update → the dashboard; dashboard delete → text, no link;
   - pipeline/pipelineStep/output → the pipeline;
   - dataSource → (decide: a source link or text).
   Add one backend case per mapping.
4. **The HEL-2154 consequence is unsound (D10).** Closing HEL-2154 "as obsolete" assumes the fault lived in the retired
   page. HEL-2154 says the root cause is unknown and may be in the app. D9 moves that page's data loading
   (`fetchConnectors`, the name index) into the card. Revise D10: HEL-2154 stays open and is re-pointed at the
   in-conversation pipeline card's data loading. State which test now covers "no error state" for a pipeline proposal at
   the widths the tour used, now that the tour entry is removed.
5. **`/proposals/review` would remain a separate review screen in prod (D10, AC4).** After this change its only prod
   navigation (`ProposalHandoff.tsx:39`) is deleted. A prod visit can only show "nothing to review", and it stays in
   `shared/chrome/sections.ts:128`. That is neither "retired" nor "a full-size view opened from the conversation".
   Register the route (and its sections entry) only when `IS_DEV`, or retire it and move hel1584 to the card. Say what a
   prod visit shows afterwards. The `authoringRequestId` branch in `ProposalReviewPage` is then dead; remove it or
   justify keeping it.
6. **The testing plan has evidence-shaped gaps.**
   - (a) The double-apply spec must make the two requests truly concurrent: hold the first apply on a latch (a Promise
     the stubbed or real service awaits) while the second is sent. Without that, the second request arrives after
     finalize and gets a 409 from any implementation.
   - (b) The planned mutation "drop `ON CONFLICT`" does not produce a double apply. The second insert then throws a
     primary-key error (a 500), and "exactly one apply call" still passes. Use a mutation that actually lets both apply
     (a read-then-insert claim, or the apply moved before the claim). Assert the 409 body as well as the call count.
   - (c) Add a mid-write failure per kind against the real services (not stubs), each followed by a retry, then count the
     dashboards, pipelines and sources that exist:
     - dashboard: a panel create fails after the dashboard is created;
     - pipeline: the run is blocked or refused after the pipeline is created;
     - combined: the dashboard phase fails after the pipeline phase;
     - patch: a mid-set failure.

     The e2e "failed apply (an invalid proposal the server refuses)" only covers a pre-write validation `Left`, which is
     the one case that is already safe.
   - (d) Say how "refresh mid-apply" is proven deterministically. A Playwright `page.route` hold never reaches the
     server, so no `applying` row exists. Either name a server-side slow apply in e2e, or assign the proof to a backend
     latch spec (GET shows `applying`, a second apply gets 409, finalize then settles it) plus a jest poll test, and
     state that in Testing.
   - (e) At least one apply per kind through the new route must use the real apply service. Stubs alone cannot show
     "exactly as its own route does".
7. **The poll window, the stale window and long applies disagree (D6, D8).** The card stops polling at 300 s, but
   `interrupted` starts at 600 s. The card state between those times and after the poll ends is unspecified. Also,
   `submit` runs the real pipeline inside the apply, so a pipeline apply whose run outlasts 10 minutes reads
   `interrupted` (terminal). Its later finalize (`WHERE status='applying'` still matches) then flips it to `applied`.
   Specify the post-poll card state and accept and document the interrupted-to-applied flip. Alternatively, derive
   staleness from something that proves the apply is dead, not just from age.
8. **"Never both actionable" contradicts the `failed` state (D8).** An older `failed` proposal keeps Retry and Reject
   while a newer undecided proposal also has actions. Define the older-failed case. For example, it reads "Replaced by a
   later proposal" with its recorded reason and no actions, or it keeps retry, and the "never both actionable" sentence
   is removed with the reasoning stated.
9. **Size: split recommended; escalate to the owner rather than run as one delivery.** One delivery would need:
   - a new table, service, routes, protocol, schemas, seam and RLS spec;
   - a behaviour-preserving split of four review components;
   - extraction of about 980 lines of page-wrapper logic into shared hooks;
   - a seven-state card for four kinds, a new slice and polling;
   - retiring two routes and rewriting three e2e specs;
   - five folded notes;
   - an e2e matrix of 4 kinds × 3 outcomes (plus refresh) × 2 widths × 2 themes (about 48 tests, including real pipeline
     runs), all red first with mutations.

   This is not credible in 3 execution and evaluation cycles. Proposed split, in which each part meets its own criteria:
   - **Part A (HEL-2043):**
     - the outcome table, apply and reject routes, the GET field, schemas, seam and RLS for all four kinds server-side;
     - `ProposalCard` with dashboard and patch-set cards in the conversation, with AC1-AC4 met for those kinds and the
       hand-off kept for pipeline and combined in the meantime;
     - the chevron, nested-config text, helio-mcp `sort` comment and dashboard list-load failure notes;
     - e2e for dashboard and patch at both widths and both themes.
   - **Part B (new ticket):**
     - pipeline and combined cards (connector setup, multi-root, Outputs) and AC5 completion;
     - retiring `/pipeline-proposals/review` and `/combined-proposals/review`;
     - the hel1585 tour change and re-pointing HEL-2154;
     - the combined-review source-name e2e and the combined list-load failure note;
     - e2e for pipeline and combined.

   If the owner rules for one delivery, record the ruling in the design.

### Non-blocking notes

- A user-appended transcript can repeat a `tool_use` id. Define "first wins" (or last wins) and use the same rule in
  the server lookup and `extractProposals`.
- The applied body is the client's reviewed copy, not the stored input, so an outcome can describe content the stored
  proposal never held. That is harmless because every apply re-validates, but say so in D3.
- Polling the full conversation GET every 3 s reads the whole transcript blob each time. A small
  `GET .../proposals/outcomes` would be cheaper. This is optional.
- A beta user downgraded to free can no longer apply or reject (the whole assistant tree is tier-gated). That is
  acceptable; state it.
- A patch-set undo leaves the card reading "Applied". This is a stated non-goal, but consider "Applied (undone later)"
  text in a follow-up.
- Add `assistant_proposal_outcomes` to `RlsPolicyGuardSpec.rlsTables` (line 79) explicitly in tasks 3.1.
