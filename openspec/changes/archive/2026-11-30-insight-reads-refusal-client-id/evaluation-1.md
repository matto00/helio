## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 6820ae7e4c8e42b077204528ba5a98f1997ace30. Base resolved live with resolve-review-base.sh: ac03389b59d5b7e19b02416202b9cbdd35f46955.

### Phase 1: Spec Review — PASS
Issues: none.
- AC1, backend: `DraftDiff.readsOk` now builds its message from the draft key (`Output '$key'`). The minted id is still passed to `InsightReadsCheck.check`, so self-reference detection is unchanged. Both call sites pass `key`. `DraftDiff.scala` is 443 lines (`wc -l`) on main and on HEAD, so it gained no lines.
- AC2, client: `knownNames` now maps steps first, then draft Outputs (created and existing), then saved Outputs. The notice carries `subject {kind, name}`, and `PipelineDraftNotices` renders `Couldn't save Output "<name>": ` for an Output subject. I grepped for readers of `stepName`, `stepNamedBy` and `labelIdsIn`: none remain outside the module. The only `stepNames` hits are the unrelated cascade prompt.
- AC3, red on main, re-run by me (implementation paths restored from ac03389b5 with `git checkout`, then put back to HEAD; `git status` clean afterwards):
  - Backend: `DraftSaveInsightReadsRefusalSpec` (a) FAILED on main. The message was `Output '64354ead-…': …`, which does not include `Output 'draft-out-1'`. Guard (b) passed.
  - Jest under strict ts-jest: on main the suite fails to compile (TS2339, no `subject` on the notice).
  - Jest with ts-jest diagnostics off (a scratch config): the HEL-1895 cases (a), (b), (d) and both `PipelineDraftNotices` HEL-1895 cases fail on main, and (c) passes, as a guard should. The other failures on main come only from the `stepName`→`subject` field rename.
- No scope creep. The HEL-1894 terminator was not touched. Spec deltas MODIFY the living requirement rather than contradicting it (design D3). No API shape or schema change.
- CONSTRAINTS in workflow-state.md: `[]`. Lane constraints were honored: lane DB, empty ANTHROPIC_API_KEY, scratch locations.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself in WORKTREE_PATH, after `npm ci`:
- `npm run lint`: exit 0. `npm run format:check`: exit 0. `npm --prefix frontend run typecheck`: exit 0. `npm --prefix frontend run build`: exit 0. `npm run check:scala-quality`: exit 0.
- Jest, full frontend suite in two shards: `src/features/pipelines` 254 suites / 3506 tests passed; everything else 698 suites / 7585 tests passed. Root jest: 82 suites / 736 tests passed.
- sbt testOnly (lane DB, -Xmx3g):
  - `DraftSaveInsightReadsRefusalSpec` + `DraftSaveLaneRefusalSpec`: 5/5.
  - `DraftDiffSpec` + `DraftSaveApiSpec`: 60/60.
  - `DraftSaveRootsApiSpec`: 27/27.

Mutations I ran myself:
- Draft Outputs restricted to `draft-` ids (main's behaviour for existing Outputs): (a) goes red.
- Saved Outputs dropped from `knownNames`: (a), (b) and the Notices Output case go red.
- Backend message back to `id`: the same as main, red shown above.

The backend spec's UUID-set assertion checks for the minted id in a way that does not depend on any particular id. The tests are meaningful.

### Phase 3: UI Review — PASS
Issues: none.

I drove the live app (lane DB helio_hel1895, servers via start-servers.sh, ports 7327/10234) through both design D4 paths with real 400s from `POST /draft/save`. Nothing was mocked.
- (b) Existing insight "Weekly summary": change its reads to Revenue, delete Revenue, Save & run. The notice text was `Couldn't save Output "Weekly summary": Output "Weekly summary": reads.outputs must name other non-insight Outputs of this pipeline (not another insight, or an unknown Output): "Revenue" Your draft is still here.` with no id. It was checked in light and dark: dark bg `color(srgb 0.945 0.482 0.404 / 0.14)`, text rgb(242,239,233); light bg `/0.1`, text rgb(33,29,25). The draft was kept.
- (a) Created insight "Fresh summary" reading Revenue, Revenue deleted in the same draft. The notice text was `Couldn't save Output "Fresh summary": Output "Fresh summary": … "Revenue" Your draft is still here.` with no id and no `draft-` client id.
- Breakpoints: at 1440, 768 and 375 the notice fits the viewport (scrollWidth equals viewport width, no overflow). At 375 it wraps to 144px tall.
- Console: the only errors were pre-existing and unrelated to this change (schedule 404 for a pipeline with no schedule, `assistant-models` 403 for a free-tier user), plus the expected 400 from the refused save.
- The notice has `role="alert"` and a focusable Dismiss button.
- Evidence (persisted):
  - /home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/.concertino/scratch/HEL-1895/eval-existing-light-notice.png
  - /home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/.concertino/scratch/HEL-1895/eval-existing-dark-notice.png
  - /home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/.concertino/scratch/HEL-1895/eval-existing-dark-375.png
  - /home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/.concertino/scratch/HEL-1895/eval-created-light-notice.png
- On the executor's evidence: `created-*-notice.png` and `existing-*-notice.png` are byte-identical (same md5 per theme), because both runs used the same names and so rendered the same text. The page screenshots do differ. My run used a different name for the created Output, which tells the two paths apart.
- Test residue: the evaluation user was deleted by exact id with buildUserDeleteSql (count 0 afterwards). Servers were stopped with stop-servers.sh, and no stray sbt/java processes were left for this worktree.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `frontend/src/features/pipelines/hooks/draftSaveRequest.ts`:
  - `subjectNamedBy` is exported but has no caller outside the module; it could be module-private, as `labelIdsIn` now is.
  - `type KnownEntity = DraftNoticeSubject` is an alias that adds nothing.
  - `savedOutputs: readonly Output[] = []` has a default that its only caller never uses.
- `frontend/src/features/pipelines/hooks/draftSaveRequest.test.ts`: the `refusal` helper's `` `${message}` `` template literal and `as unknown as AxiosError` double cast are redundant, because `axiosError` already returns an `AxiosError`.
- `red-jest-main.txt` was captured on a pre-prettier version of the test file, with type errors bypassed. A strict run on main fails at compile time instead. Both are red; the behavioural red was re-verified above.
