## Context

Scope (owner ruling 2026-12-14, `escalation.answered` `split-a-b` in `.concertino/runs/HEL-2043/events.jsonl`): this
change is **Part A**. **HEL-2156** (Part B, next in lane A) owns everything deferred here: the pipeline and combined
cards in the conversation, retiring `/pipeline-proposals/review` and `/combined-proposals/review`, the hel1585 route
tour update, re-pointing HEL-2154 (which stays open), the combined-review e2e real-source-name assertion, the combined
review's sources/Outputs list-load failure line, and pipeline/combined e2e. Until HEL-2156 lands, pipeline and
combined proposals keep the existing `ProposalHandoff` navigation, unchanged except for its placement (D8).

Facts at 6779ed801 (verified by the design-gate skeptic, round 1; the executor re-verifies before relying on one and
reports any difference):

- A conversation is a row in `assistant_conversations` (V80, ENABLE + FORCE RLS, owner policy) plus one JSON
  transcript blob in the uploads backend. `AssistantConversationService.appendTurn` reads the blob, appends, rewrites
  it, then touches the row: not one transaction. The repository uses the app pool (`withUserContext`).
- `detailOf` (`AssistantConversationRoutes.scala:106-130`) builds the one `AssistantConversationResponse` used by
  create, GET and (via `detailOfConverse`) converse.
- A proposal exists in the transcript only as a `tool_use` (`propose_dashboard|pipeline|combined|patch_set`) and its
  paired `tool_result`. A patch set's server-minted `proposalId` (HEL-1522) is inside the tool_result content.
  `POST /api/assistant-conversations/:id/messages` appends arbitrary turns, so the transcript is user-writable: a
  proposal in it confers no privilege; every apply re-validates fully.
- Apply services, none transactional: `DashboardProposalService.apply` = `validate` then `createAll` (a `Left` after
  the dashboard exists runs `deleteInternal(...).map(_ => Left(err))`, discarding the delete's result; a failed Future
  in `createPanels`/`applyLayout` is not compensated). `PipelineProposalService.apply` = `validateStructure`, `dryRun`
  (no writes), `resolveAllRoots` (creates inline sources), `createPipeline` (creates the pipeline and runs it inside
  the request; a failed run calls `rollbackAll`, whose source cleanup can leave a source and only logs it).
  `CombinedProposalService.apply` = pre-checks, pipeline phase, dashboard phase (dashboard failure →
  `pipelineProposalService.rollback`). `PatchSetApplyService.apply` = resolve, stale check, `PatchSetApplyOnce.run`
  (claim kept on a failed Future, `recreated` or `unrecoverable`; released only when no write survived).
- The general request timeout is Pekko's 20 s; a pipeline apply waits for its run.
- `/proposals/review`'s only production navigation is `ProposalHandoff.tsx:39`; without router state outside DEV it
  renders "Nothing to review". Its `authoringRequestId` branch has no remaining caller. `/patch-sets/review` is also
  used by `RefinementDialog`.

## Goals / Non-Goals

**Goals (Part A):** dashboard and patch-set proposals reviewed, applied and rejected in the conversation with HEL-2042's
summary; every kind's outcome recorded server-side exactly once and surviving refresh; links to what changed;
`/proposals/review` no longer a production screen; four folded notes (chevron, nested config, helio-mcp `sort`
comment, dashboard list-load failure line).

**Non-Goals:** everything listed under HEL-2156 above; sending outcomes to the model; an apply tool (HEL-659);
HEL-1655, HEL-717, HEL-721; recording a patch-set undo as an outcome (the card keeps reading "Applied"); any change to
`RefinementDialog`'s `/patch-sets/review` path.

## Decisions

**D1. The outcome lives in a new table.** `assistant_proposal_outcomes` (V162): `conversation_id TEXT NOT NULL
REFERENCES assistant_conversations(id) ON DELETE CASCADE`, `owner_id UUID NOT NULL REFERENCES users(id) ON DELETE
CASCADE`, `tool_use_id TEXT NOT NULL`, `kind TEXT NOT NULL CHECK (kind IN ('dashboard','pipeline','combined',
'patch'))`, `status TEXT NOT NULL CHECK (status IN ('applying','applied','rejected','failed'))`, `retryable BOOLEAN
NOT NULL DEFAULT false`, `reason TEXT NULL`, `links JSONB NOT NULL DEFAULT '[]'`, `application_id TEXT NULL`,
`attempts INT NOT NULL DEFAULT 1`, `created_at`, `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`,
`PRIMARY KEY (conversation_id, tool_use_id)`. ENABLE + FORCE RLS, policy `owner_id =
current_setting('app.current_user_id')::uuid` (V80/V131 shape), added to `RlsPolicyGuardSpec.rlsTables`. Rejected
alternatives: a synthetic turn in the blob (non-transactional read-modify-write, so two tabs could both claim; it would
also reach the model); a column on the conversation (one conversation holds several proposals). The executor re-checks
`git ls-tree origin/main backend/src/main/resources/db/migration/` for the migration number before writing it and after every merge
from main; a collision renumbers. Prod runs Flyway and the app as a non-BYPASSRLS role while dev/CI run as superuser
(MISTAKES.md), so the RLS spec runs as a non-superuser role (`ResourceFolderRlsSpec` pattern).

The migration number changed from V159 to V161, then to V162 (2026-12-16, coordinator): HEL-1715 took V160 and HEL-1716 took V161 (V161__password_reset_grants.sql), both merged first, and Flyway here has no `outOfOrder`, so a lower number arriving after it would not apply. V159 and V160 are both absent on this branch until then; nothing in the repo assumes contiguous numbers.

**D2. Apply is claim, apply, finalize (the HEL-1522 pattern).** `POST /api/assistant-conversations/:id/proposals/
:toolUseId/apply`, implemented in `AssistantProposalOutcomeService.apply`:

1. Load conversation metadata and blob as the caller (unknown or foreign → 404). Find the `tool_use` with
   `id == toolUseId` whose name is a `propose_*` tool with a paired non-error `tool_result`; else 404 (same body). An
   id that appears on more than one `tool_use`, or on more than one `tool_result`, is never a proposal (only a
   user-appended transcript can repeat one): 404 here, and `extractProposals` skips it too (one rule, both sides). Kind = tool name; a
   body of another kind → 400, nothing recorded. If a LATER successful `propose_*` call exists in the transcript → 409
   `{code: "PROPOSAL_REPLACED"}`, nothing recorded (a stale tab cannot apply a superseded proposal).
   1a. Read the existing outcome for `(conversation, toolUseId)`. If one exists that is not a retryable `failed` → 409 with
   it, no apply, no further checks (so a second tab or a late request always sees "applied"/"applying", never a
   stale-check refusal caused by the first apply's own writes). This read is an early answer only; the claim below
   stays the real race guard. Then, for a patch set only, the pre-claim stale check of D2a.
2. Claim: `INSERT ... status='applying' ON CONFLICT DO NOTHING`; if nothing was inserted, `UPDATE ... SET
status='applying', reason=NULL, retryable=false, attempts=attempts+1, updated_at=now() WHERE status='failed' AND
retryable`. If neither changed a row → 409 with the current outcome, no apply. Under READ COMMITTED the second
   writer re-checks the WHERE after the first commits, so double click, two tabs and retry after refresh never run two
   applies.
3. Pre-write checks, then writes, with the boundary known (D2a). Same user, same validation, same guards as the
   kind's own route.
4. Finalize with a conditional `UPDATE ... WHERE status='applying'`: success → `applied` + `links` (D4) (+
   `application_id` for a patch set); failure → `failed` with `retryable` per D2a and `reason` = the error's existing
   client-facing message (the text its own route answers), plus, when not retryable, " It may have partly applied:
   check your dashboards and pipelines before asking for a new proposal."
5. Response `200 {outcome}` for applied and for a recorded failure (a failure is a recorded outcome, not a transport
   error).

Residual (stated, same direction as HEL-1522): apply and finalize are not one transaction. If the instance dies
between them the row stays `applying` (D6). If finalize throws after a successful apply, the response still answers
the STORED outcome (the code re-reads the row after the finalize write, it does not build one in memory): if the write
failed that row is still `applying` and reads as `interrupted` after 30 minutes, though the apply succeeded. That is safe
(no second apply); a WARN names the conversation and tool use.

**D2a. Retry only when nothing survived (skeptic CR1).** Each of the three proposal services splits its `apply` into
a public `prewrite(proposal, user): Future[Either[ServiceError, Prepared]]` (no writes) and a
`private[services] write(prepared, user)`; the existing `apply` becomes `prewrite` then `write`, behaviour- and
response-preserving (its own route and helio-mcp callers unchanged). The boundary per kind:

- dashboard: `prewrite` = `validate` (structure, appearance, bindings, controls, panel dry run); `write` = `createAll`.
- pipeline: `prewrite` = `validateStructure` + `dryRun`; `write` = `resolveAllRoots` + `createPipeline`.
- combined: `prewrite` = the checks `apply` runs before its pipeline phase writes PLUS the pipeline service's own
  `prewrite` (so a nothing-written dry-run refusal inside a combined proposal is retryable); `write` = the pipeline
  service's `write` then the dashboard phase.
- patch: before the claim (after D2 step 1a), the outcome service runs the patch set's UUID guard, resolve and stale
  check, in `apply`'s own order (exposed from `PatchSetApplyService` as a public `checkStale`, the same code `apply`
  runs first; read-only, uncharged, so the apply's second `resolveAll` costs reads but no live fetch). A `Left` from
  that check's UUID guard or resolve (400/403/404) is NOT answered here: it falls through to the claim and apply,
  which reproduce it and record a retryable `failed` (nothing written). Stale → `409 {code:
  "PATCH_SET_STALE", message, staleTargets}` (the existing stale body shape), NOTHING recorded; the card shows the
  existing conflict banner and "Re-preview" from it. Then claim and `PatchSetApplyService.apply` unchanged; inside it,
  the boundary is `PatchSetApplyOnce`'s release rule. A stale `Left` from apply itself (a race after `checkStale`) is
  a retryable `failed` with the stale message; `PatchSetAlreadyApplied` is a terminal `failed` ("This proposal was
  already applied ..."). A patch-set retry ALWAYS re-previews first and sends the freshly stamped fingerprints.

Retryable `failed` ONLY for: a `prewrite` `Left` (nothing was called that writes); a patch-set `Left` other than
`PatchSetAlreadyApplied` (claim released: no write survived) or a response whose every edit is `rolledBack`. EVERYTHING else is a terminal `failed`
(`retryable=false`): any `write` `Left`, any failed Future at any step, a patch set with `recreated`/`unrecoverable`
edits or a kept claim, and a patch set whose tool_result carried no UUID `proposalId` and failed after its first
write. This covers write-back (`upsertsource`) and AI steps too: they run inside the pipeline `write`, so any failure
there is terminal. A `prewrite` that is itself refused as busy (503) or rate-limited (429) is retryable. Known
conservative case, accepted: a pipeline whose run is refused by the run guard after `createPipeline` (rate limit,
concurrency cap) is fully rolled back by `rollbackAll`, yet reads as terminal "may have partly applied"; the service
gives no completeness signal for that rollback, so the safe direction wins.

**D3. Request bodies.** Dashboard `{proposal: DashboardProposal}` (the reviewed copy: titles may be edited and panels
removed); pipeline `{proposal: PipelineProposal}`; combined `{proposal: CombinedProposal}`; patch `{patchSet:
PatchSet}` (fingerprints stamped from the fresh preview). The applied body is the client's reviewed copy, not the
stored input, so an outcome can describe content the stored proposal never held; harmless, because every apply
re-validates as its own route does. For a patch set the server REPLACES any body `proposalId` with the minted one from
the stored tool_result (when it is a UUID; else none). A body that does not decode → 400, nothing recorded. Schemas:
no apply-request schema (the body is a polymorphic `JsValue` decoded per kind; its shapes are in the route header and the
seam fixtures; tasks 3.6), `assistant-proposal-outcome.schema.json`, `proposalOutcomes` on `assistant-conversation.schema.json`. Pipeline and
combined go through this route only from tests in Part A; their cards are HEL-2156.

**D4. Links to what changed (skeptic CR3).** `links: [{kind: "dashboard" | "pipeline" | "dataSource", id, name}]`
plus `notes: [string]` for changes that have no page, written at finalize from the apply response:

- dashboard proposal → the created dashboard. Pipeline → the created pipeline. Combined → pipeline, then dashboard.
- patch set, per applied edit (deduplicated, in edit order):
  - `panel` create → its dashboard (`patch.dashboardId`); `panel` update/delete → its dashboard (the stored panel's
    `dashboardId`, from the resolved edit's before state);
  - `dashboard` create → the created dashboard (id from the edit outcome); update → the dashboard; delete → note
    "Deleted dashboard <name>", no link;
  - `pipeline` create → the created pipeline (the edit outcome's `newId`; resolver at
    `PatchSetPipelineResolvers.scala:174`); update → the pipeline; delete → note "Deleted pipeline <name>";
    `pipelineStep` and `output` (any op) →
    their pipeline (`target.parentId` for create, the stored row's pipeline id for update/delete);
  - `dataSource` create/update → the source (`/sources/:id`); delete → note "Deleted data source <name>".
An edit that did not apply (rolled back) contributes nothing. Names are captured at finalize. The card renders each
link as a router link (`/dashboards/:id`, `/pipelines/:id`, `/sources/:id`); a link to something deleted later lands
on that page's existing not-found state. One backend case per mapping row.

**D5. The outcome on every conversation response (skeptic CR2).** Outcome object: `{toolUseId, kind, status:
"applying"|"applied"|"rejected"|"failed"|"interrupted", retryable, reason?, links, notes, applicationId?, updatedAt}`.
EVERY `AssistantConversationResponse` (create, GET, converse) carries `proposalOutcomes` read from the table in the
caller's context (create answers `[]` because it is a new conversation, but still from the same code path). The
client slice additionally treats an absent field as "keep what I have" and never clears outcomes on a converse or
recovery result. Jest pins it: apply, then send a message; the card still reads "Applied".

**D6. Applying, the poll and interrupted (skeptic CR7).** A row `applying` whose `updated_at` is older than 30
minutes (`ProposalApplyStaleAfter`: three times the 600 s pipeline-run stale window, well past any apply) reads as
`interrupted`, reason "The apply did not finish in time. Check your dashboards and pipelines before asking for a new
proposal." Derived at read time; never stored. `interrupted` refuses apply and reject (409). If that apply's finalize
later runs anyway, its true outcome is recorded and wins (`WHERE status='applying'` still matches): documented, not
prevented, because the stored truth beats a derived guess. The card polls the conversation every 3 s for up to 300 s
(the HEL-2038 cadence, shared helper) while an outcome is `applying`; if the poll ends still `applying`, the card reads
"Still applying. This can take a while for a pipeline." with a "Check again" button (one GET, which restarts the poll).
Leaving the conversation stops the poll.

**D7. Reject.** `POST .../reject` (no body): inserts `rejected`, or updates a retryable `failed` → `rejected`; a
superseded proposal (D2 step 1) → 409 `PROPOSAL_REPLACED`; any other existing status → 409 with the outcome.
`rejected` is final.

**D8. The card (dashboard and patch kinds).** `extractProposals(transcript)` returns every successful `propose_*` call
in transcript order with its `toolUseId` (a repeated id on either side is skipped, as in D2 step 1); `extractProposal` was removed (nothing in
production called it; the last of the list is the latest proposal). `ActiveConversationPanel` places one element after the turn that holds each proposal's
`tool_use`. Only the NEWEST proposal in the transcript can ever show actions (skeptic CR8); every older one, whatever
its state (undecided, retryable `failed`), reads "Replaced by a later proposal", plus its recorded outcome text if it
has one, and no actions. The newest proposal renders:

- pipeline or combined kind: the existing `ProposalHandoff` hand-off, unchanged (HEL-2156 replaces it);
- dashboard or patch kind: `ProposalCard` (new, `features/assistant/ui/proposalCard/`) by state:
  - undecided: the HEL-2042 summary inline (the review body without modal chrome), Apply and Reject, and "Open full
    size" (the same body and actions in the existing `Modal`, opened over the conversation, no route);
  - `applying`: "Applying…" (`aria-busy`), actions disabled, the D6 poll when the state came from a response rather
    than this tab's own click;
  - `applied`: "Applied" + links and notes (D4), the summary behind the existing "Show details" toggle; for a patch set
    the existing "Applied." toast with Undo shows once after the click (not on reload);
  - `rejected`: "Rejected", no actions;
  - `failed` retryable: "Didn't apply: <reason>" (`InlineError`) with Apply (retry) and Reject;
  - `failed` not retryable or `interrupted`: the reason, no actions.

A click sends apply once and disables both actions until the response (double click). A 409 renders the outcome it
carries, or "Replaced by a later proposal" for `PROPOSAL_REPLACED` (second tab). No response, a 503 or a 504 switches
the card to `applying` and starts the poll; it never re-sends. A patch-set retry whose re-preview fails (e.g. a target
was deleted elsewhere) shows the preview error with Reject still available, and does not send apply. When a proposal is
both replaced and has an outcome, `PROPOSAL_REPLACED` wins (step 1 runs first). One polite live region announces outcome changes. At
390 px the card is full width in the log, actions are 44 px targets, and the full-size view uses `Modal`'s existing
phone sheet.

The refresh rule (cycles 4 to 6; the grid that proves it is `refresh-matrix.md`). The store learns of an applied outcome in
one place, the listener `assistant/state/proposalOutcomeListeners.ts`, never in a card, so it holds whether or not a card is
mounted and runs once per apply. It fires when a stored outcome becomes `applied`: by `outcomeRecorded` (this tab's 200, a 409,
the poll) or by a conversation response. An outcome is FRESH (it changed while this session was watching) when ANY of these
holds: it was recorded; the conversation was already loaded in this session (`proposalOutcomes.loaded`, set on every response,
because a conversation with nothing decided comes back without `proposalOutcomes` and so `byConversation` cannot say); the
store held the outcome as not applied; or it was applied AFTER THIS TAB STARTED (its server `updatedAt` is later than the tab's
start, which catches a tab that meets the conversation for the first time after another tab applied). A first load of a
conversation that carries applied outcomes none of which is fresh by those rules is old news: it only makes sure the linked
dashboards are in the store. A fresh patch set (1) reconciles dashboards against the server list, removing only ids that were in
the store before the request was sent, (2) refreshes the loaded dashboard's panels, and (3) calls `refreshListsForEdits("all")`.
That function, `patchSets/state/refreshListsForEdits.ts`, is the same one `undoPatchSet` calls with the patch set's own edits: a
pipeline, step or Output edit re-reads the pipeline list (`refreshPipelineList`, because `fetchPipelines` skips once loaded) and
the pipeline page the app holds (summary, steps, Outputs); a data source edit or a pipeline create or delete re-reads the sources.
An apply does not hold the edits, so it passes "all"; an undo does, so it refreshes only what the edits touched. A delete is in
the outcome's `notes`, not its `links`, which is why the dashboard list is reconciled instead of upserted from links. The Undo
toast stays limited to this tab's own click.

The assistant opens over a live page (cycle 6), so an apply or an Undo can land while that page holds state of its own. Two
rules cover it, one per kind of state:

- Layout. A dashboard that arrives from an apply or an Undo (`dashboardUpserted` from the listener or from `invalidateAffectedState`)
  goes through `withPendingLayoutKept` (`dashboardsSliceHelpers.ts`). While the dashboard the page has open holds a layout change
  that is not saved (`hasPendingLayout`, and it is the selected dashboard), the arriving dashboard gives its name and
  appearance but the store keeps the local layout BY REFERENCE and the `layoutVersion` it was derived from (the existing
  `keepLocalLayout` rule). The later save therefore carries the old `expectedLayoutVersion`: when the apply did not touch the
  layout it is accepted; when it did (a panel created or deleted), the server answers the version conflict and the existing 409
  path rebases the save or says "your last layout change was not saved". It is never dropped silently.
- Pipeline definition. `refreshListsForEdits` also bumps `pipelines.definitionChangedOutside` for the pipeline the app holds. An open
  pipeline page (which copies the steps into its own state once) reacts to a bump for its own id by reading the saved definition
  (`usePipelineDraftSave.syncWithSaved`). If it is what the page already shows (its own save, an edit that changed nothing) nothing
  happens, so an ordinary save by the page never causes an adopt or a notice. If it differs: with no draft the page adopts it
  (`usePipelineDraftAdopt`, the route "Reload the saved pipeline" takes, and the changed steps re-run analyze); with a draft open the
  draft is kept and flagged stale (`markStale`), which shows the existing "This pipeline changed since you started editing" notice
  and refuses Save & run until "Reload the saved pipeline" re-bases the draft over the new steps.
- Ways out of the stale draft (cycle 7; the table with expected, actual and the covering test is `refresh-matrix.md`, "Ways out of
  the stale-draft state"). The rule: NO WAY OUT LEAVES THE OLD STEPS ON SCREEN WITHOUT THE NOTICE, with two known exceptions: "Discard draft and
  undo" where BOTH the undo and the follow-up read fail shows only the undo message, not the stale notice (the next save is still
  refused with the notice, so nothing is lost); and "Discard draft and undo" whose undo is refused when the draft was stale only by a
  Save & run refused after another client's edit, because it checks the draft flag and not that local notice (no assistant involved). A way out otherwise either shows the saved pipeline or keeps the notice. **Discard** of a draft that is flagged stale (the draft flag, or the stale notice on screen) drops
  the overlay and then reads the saved definition (`usePipelineDraftSave.discardDraft`, used by the desktop header and
  `MobilePipelineActions`; one read, only in this case, so a normal Discard is still a pure client action with no request). The
  stale notice is up for the whole read. On a read that returns: the definition is adopted when it differs from what the page shows
  (`adoptDefinition`, the route Reload takes) and the notice is dropped; if the reader started a NEW edit while the read was out, the
  new edit is kept and flagged stale (nothing is adopted under a draft: that would be the silent re-base the draft hook forbids) and
  the notice stays. **If the read fails** (offline, 404) the notice stays with "Reload the saved pipeline", which reads it again:
  Discard never shows the old steps with no notice. `overlayRef` is read only after the read has returned (it still holds the
  discarded overlay in the tick of Discard), never to decide whether to adopt at that moment. "Discard draft and undo" discards in the
  same way and, when the undo is then refused, runs the same read (`resyncRef`). Leaving the page by any route keeps its plain
  `draft.discard` (the page is unmounting).
- A change that lands while a save is in flight. `syncWithSaved` used to return early while the page's own Save & run was out and
  the signal was spent, so the change was missed until the next save (which was refused, so nothing was lost). It now records the miss
  (`syncAfterSaveRef`) and reads the saved definition in the `finally` of `post`, whatever the outcome (saved, refused, thrown),
  so the page is current when the save settles. A Discard of a stale draft while a save is out sets the same flag and shows the notice.
- Left as it is (reported by evaluation-6): the assistant's own Undo, which puts the saved steps back to what the draft was made
  from, leaves the notice until Reload or Discard (cautious, nothing re-checks the base), and a roots-only change is not noticed by
  `syncWithSaved` because `definitionMatchesBase` compares steps and Outputs only.
- What a dashboard panel holds about its Output (cycle 8, skeptic-final-2 CR1). `refreshListsForEdits` also calls
  `refreshHeldOutputs()` (`panels/state/outputFreshness.ts`) for a pipeline, step, Output or data source edit, so the SAME call serves
  an apply (this tab's 200, a 409, the poll, a conversation response: all reach the one listener) and an Undo. It (1) bumps the global
  generation (`invalidateAll`), (2) clears `outputMetaCache`, so nothing stale is served and no warm copy captures it, (3) evicts every
  held provenance chain (the pipeline and source names its popover shows), and (4) calls every subscribed `useOutputMeta`, which reads its
  Output again. Rules of that read: the panel keeps what it shows (no loading state, rows untouched); the readers of one Output share one
  request, so a board of N panels asks once per distinct Output and only because of an apply or an Undo; only the newest read of a
  panel may set its state (an answer that lands after a newer one is dropped); a failed read keeps what is shown and a 404 clears it (an
  Output that was deleted). An Output's kind never changes, so a kind change cannot occur. A reload then shows the new config because
  the page's own capture on the way out holds the refreshed metadata, or none (then the board reads it). Out of reach: a stored copy
  captured before the change that nothing later overwrites, which is also what happens when ANOTHER client edits the Output
  (`refresh-matrix.md`, cycle 8): an Output config edit does not move the dashboard's change signal, so the stored copy stays valid.
  History for an Output and row windows do not depend on a config or a name, so they are not touched. The old review page did not have
  this gap because it reloaded the board itself after applying.
- Tables and Home (cycle 9, evaluation-8; follow-up round). A table holds a sort, filters and a pinned count of its own, seeded at mount.
  `useOutputMeta`'s refresh reads mark the Output object they deliver with an increasing number (`refreshSeqOf`, a WeakMap in
  `outputMetaCache`); `OutputPanelContent` hands it to the table as `refreshSeq`. A CHANGE of `refreshSeq` means "the saved config
  just arrived with an apply or an Undo", once; it is not a sticky flag (it does not stay true while the panel holds the object, and
  it is 0 for a mount read). `useAdoptRefreshedConfig` then adopts per field, never writing, using what the table KNOWS the server
  holds (`useSavedConfigTracker`): the value it was mounted with, then the value of each own write once that write has SUCCEEDED
  (the persist functions answer true/false), then each adopted applied value; a failed write leaves it alone. RULES: (1) a saved value
  equal to the known value, or to an own write still in flight, changed nothing: typed filter, own sort, scroll, page, widths,
  selection stay and a write pending for that field stays (so a refresh bringing back the reader's saved "we" does not undo the
  "west" being typed; a refresh bringing the mount value after the reader saved another IS an applied change, because the known value
  moved); (2) otherwise it is an applied change; if it differs from what the reader sees, the applied value wins: the field's pending
  debounced write is dropped (neither the debounce nor the unmount flush can put the old value back), the table takes the value and
  tells the parent (`onSortChange` / `onFilterChange`, which request the rows: card, fullscreen, phone); a pending write for ANOTHER
  field is kept; (3) adoption never writes, and a refresh-delivered column order cannot write pins: the adoption sets the key the
  reorder effect compares with to what the server holds, so the reader's own reorder (the only other way `columnOrder` changes: it
  comes from the Output object the panel holds, which changes only on a mount/id read or a refresh read) still persists pins as before;
  (4) an own write in flight when the apply lands: the server may end on either value; the reader sees the applied value, and when
  that write settles (either way) the Output is read again and the screen adopts what the server ended on (if the server kept the
  applied value, nothing changes); (5) a viewer who cannot write adopts the same way; StrictMode's second effect run is a no-op.
  Remounting was rejected: it would reset what (1) keeps. `useOutputMeta` numbers its mount read with the others. Other holders found
  by the survey (`refresh-matrix.md`): `filterCapabilitiesStore` drops its entries on refresh (each load owns its entry object, so
  an older load, successful or failed, never lands on a newer one), `panelStatusStore` reads each listened dashboard at once,
  `useSavedOutputRows` drops its saved rows. Home: `refreshListsForEdits` ends with `notifyEditsApplied()`
  (`patchSets/state/editsApplied.ts`) for every edit kind; a mounted `HomePage` reads its summary again
  (`loadHomeSummary({queueIfBusy})`, data kept, no loading state) and bumps a tick so `useShelfContent` re-reads panels, Output
  names, units and history; a re-read on a shown shelf replaces each dashboard's content once, whole (a half-filled shelf blinked the
  key numbers out), and one that lands during the FIRST load starts that load over with the normal progressive loading. Nothing
  mounted, nothing requested.
- The workspace's all-Outputs list and the dashboard meta row (cycle 11, skeptic-final-3). `outputs.allItems` is loaded once (the
  palette's first open, a dashboard proposal card) and was never read again, so a later card said "Bound Output not found" for an
  Output an apply had created, showed the old name of a renamed one, and the palette missed it. `refreshListsForEdits` now
  dispatches `refreshAllOutputs` for pipeline, step, Output and data source edits (apply and Undo) when `allStatus` is not
  `idle`: it never sets `allStatus` to "loading" (the card and the palette would flash "Loading…" or "not found"), the list stays
  until the new one lands, a failed re-read keeps it (and ends "failed" only when it replaced a load that never finished), and only
  the newest read of either thunk writes (`allRequestId`; an older answer landing late is dropped; a state with no read
  registered, preloaded or reset, accepts any). Idle means nothing reads it, so nothing is requested. `useDashboardMeta` (the
  row under a dashboard title: source names, last run) subscribes to the same `subscribeOutputRefresh` while mounted and re-reads
  its feeding Outputs and pipelines, keeps the old facts until the new ones arrive and lets only the newest answer win. The store
  survey (`refresh-matrix.md`, cycle 11) lists every other holder; the ones it left (`scheduledItems`, `layoutHistory`, recents)
  behave as on main. Backend wiring: `AssistantRouteGroup` holds the assistant routes (and the outcome service they share) that
  `ApiRoutesTree` listed, in the same order, to keep the tree under the file budget.

**D9. Card data loading.** The dashboard review's data loading (store name index, the Outputs list load of HEL-2042
D2a, `outputsStatus`) and the patch-set page's re-preview (stamp fresh fingerprints; a `409 PATCH_SET_STALE` from the
new apply route, D2a, shows the existing conflict banner and "Re-preview" from its `staleTargets`) move from the page wrappers into hooks (`useDashboardProposalReviewData`,
`usePatchSetPreview`) shared by the card and the remaining pages. Only the actionable card loads; an applied, rejected
or replaced card renders from the stored input with the store's names and issues no request. `ProposalReview` and
`PatchSetReview` split into `<Kind>ReviewBody` (content) and the existing modal component (chrome + footer),
behaviour-preserving, so `RefinementDialog`'s `/patch-sets/review` renders unchanged.

**D10. Routes (skeptic CR5).** `/proposals/review` and its `shared/chrome/sections.ts` entry are registered only when
`IS_DEV` (the demo-fixture path used by hel1584's motion spec); a production visit falls to `NotFoundPage` (route
`*`). The executor confirms which build hel1584 and hel1585's tour (which also visits `/proposals/review`,
`e2e/support/hel1585-document-never-scrolls.ts:67-69`) run against in CI; both keep working only because e2e runs the dev build;
if either runs a production build, it moves to the card instead. Jest pins `IS_DEV` to false
(`frontend/src/test/envMock.ts`), so tests of the DEV-only route set an explicit override. `ProposalReviewPage`'s `authoringRequestId` branch has no caller and is removed (the frontend
`postAuthoringOutcome` goes with it if nothing else uses it; the backend authoring-outcome route is untouched).
`/patch-sets/review` stays for `RefinementDialog` only. `/pipeline-proposals/review` and `/combined-proposals/review`
are untouched here (HEL-2156), so HEL-2154 and hel1585's tour are unaffected by this change. hel666's
"Review proposal → /proposals/review" step is rewritten to the dashboard card.

**D11. Folded notes kept in Part A.**

- `ReviewDetails` toggle shows the shared disclosure chevron (the icon the app's other disclosures use; the executor
  names it), rotated when open, `aria-hidden`.
- `helio-mcp/src/apiTypes/panels.ts`: `sort` gets the same `@deprecated` "Ignored when the proposal is applied"
  comment as its neighbours.
- Dashboard review: a failed Outputs list load shows "Couldn't load your Outputs, so bound Outputs are shown without
  names." in the card and the full-size view (replacing HEL-2042 D2b's silent fallback for the dashboard review); Apply
  stays enabled. The combined review's line is HEL-2156.
- `formatFieldValue`: a non-empty object renders its entries recursively ("Key: value, …") within the existing
  80-character bound; past the bound it reads "N settings"; never "an object". `formatScalar` (HEL-2041) unchanged.

**D12. File length.** Nothing created or grown past ~400 lines. New backend files (routes, service, repository,
protocol, links mapping) instead of growing `AssistantConversationRoutes.scala` (362) or the repository (336); a new
`proposalOutcomesSlice.ts` instead of growing `assistantConversationsSlice.ts` (392); `ActiveConversationPanel.tsx`
(299) delegates placement to a helper; the three proposal services' `prewrite`/`write` split must not push a service
past ~400 (move to a sibling object if it would).

**D13. Tier.** The routes sit under the assistant tree's existing tier gate; a user downgraded to free can no longer
apply or reject (accepted, stated).

## Testing (red first, raw runner output committed as .txt before implementation; C8, C12)

- Backend `AssistantProposalOutcomeRoutesSpec` (+ siblings to stay under ~400 lines):
  - each of the four kinds applied through the new route against the REAL service → `applied` + links;
  - double apply: the first apply held on a latch (a promise the injected service wrapper awaits) while the second is
    sent; assert exactly one apply call, the second response is `409` with the `applying`/`applied` outcome body;
  - refresh mid-apply: while latched, GET shows `applying` and a second apply gets 409; release; finalize settles;
  - reject; reject after apply → 409; superseded proposal → 409 `PROPOSAL_REPLACED`; unknown / errored tool_result /
    foreign conversation → 404; a repeated tool_use or tool_result id → 404; wrong-kind body → 400 with no row; patch
    `proposalId` taken from the tool_result; patch stale → `409 PATCH_SET_STALE` with `staleTargets` and no row;
    patch already applied → terminal `failed`; an applied patch set (with at least one update edit that really changes its target, so
    the old fingerprint is stale), then a second apply with the OLD fingerprints →
    409 with the `applied` outcome (not `PATCH_SET_STALE`); a combined proposal refused by the pipeline dry run → retryable;
  - `prewrite` refusal → retryable `failed`, retry runs; mid-write failure per kind against the real services with a
    fault-injecting repository wrapper (dashboard: a panel create fails after the dashboard exists; pipeline: the run is
    blocked after the pipeline exists; combined: the dashboard phase fails; patch: a mid-set failure) → terminal
    `failed`, retry → 409, and a count of dashboards/pipelines/sources shows nothing was created twice;
  - a failed Future → terminal;
  - D4: one case per mapping row;
  - D5: create, GET and converse responses all carry `proposalOutcomes`;
  - D6: `interrupted` with a fixed clock, and finalize after it records the true outcome.
- `AssistantProposalOutcomeRlsSpec` (non-superuser role); `RlsPolicyGuardSpec` lists the table.
- Mutations (each must go red): a read-then-insert claim (or apply before claim), so both concurrent applies run;
  finalize without `WHERE status='applying'`; retryable on a `write` `Left`; skip the proposalId override; move the step-1a outcome read after the patch stale check (the
  applied-then-old-fingerprints case must go red); converse
  answering `[]`.
- Seam `AssistantProposalOutcomeSeamSpec` writes `shared-test-fixtures/assistant-proposal-outcomes/*.json` from the
  real routes (GET with outcomes, apply 200, 409 outcome, 409 replaced); a jest test decodes them with the client
  types.
- Jest: card per state for dashboard and patch; a `PATCH_SET_STALE` 409 shows the conflict banner and "Re-preview",
  and a patch retry re-previews before applying; placement per `tool_use`; replaced rule including an older failed
  proposal; poll start/stop and "Check again"; no re-send on timeout; double click; 409 and replaced render; outcomes
  survive a send; folded notes.
- e2e `e2e/hel2043-*.spec.ts` (per-test users; transcripts seeded through `POST .../messages`; no model):
  dashboard and patch × {apply, reject, failed apply (a `prewrite` refusal, retryable), refresh after each} at 390×844
  and 1280×800 in light and dark, split across files to fit the shard budget. Refresh MID-apply is proven by the
  backend latch spec plus the jest poll test, not by e2e (a `page.route` hold never reaches the server).
