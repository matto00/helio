## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 1713ff39841a89a8cda660baa8b8223e7703cc2d (branch bug/undo-partial-failure-message/HEL-2179).
Diff base: 4255c89957454ba98fa1f6d4c6bc9efebef93c28 (resolved live with resolve-review-base.sh; equals origin/main).
Commits: a9060b043 (red), 6ec2085fa (implementation), 1713ff398 (runner-written evidence).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (a test that fails on main: a 200 undo with a `failed`/`notAttempted` edit must not claim a full undo): met. I
  re-ran the three red suites myself on a detached copy of a9060b043 (fresh `npm ci`). Result: 3 suites failed,
  5 tests failed, 15 passed. All five fail on `expect(received).not.toBe("Undone.")`. There are no compile errors
  and no runtime-error suites. The committed `red-jest.json.txt` is genuine jest `--json` output: it has jest's own
  key set, `numRuntimeErrorTestSuites: 0`, and the same 5 failures at the same file:line (useOnApplied.test.tsx:83
  and :103, PatchSetReviewPage.partialUndo.test.tsx:91 and :101, ProposalCard.actions.test.tsx:238). Its paths point
  at the executor's `red-wt` scratch worktree, as claimed.
- Server premise: `PatchSetUndoService.scala:99` and `:105` build `notAttempted`/`failed` outcomes inside a 200
  `Right`. `red-sbt.xml.txt` is sbt's JUnit XML: PatchSetUndoRefusalSpec has 5 tests and 0 failures, including
  "5.3f: a Phase-2 runtime failure is reported honestly: the failed edit failed, earlier-index edits notAttempted".
- AC2 (both surfaces): `PatchSetReviewPage.tsx:123` and `useOnApplied.ts:42` both call `undoResultToast`. The jest
  tests and the running app cover both surfaces (see Phase 3).
- AC3 (no internal kinds or ids): see Phase 2, point 4.
- Tasks 1.1–4.2 are all checked, and what was built matches them. `undoSuccessToast` has no remaining references in
  `frontend/src`, because the build and typecheck pass with the export removed.
- Scope: frontend only, as planned. The only assistant files touched are `PatchCardBody.tsx`,
  `useProposalActions.ts` and `useOnApplied.ts`, plus their tests. No AiNotice file is touched (HEL-1875 overlap
  avoided).
- The spec delta (`specs/patch-set-undo/spec.md`, ADDED requirement) matches what was built, and
  `openspec validate --strict` passes.
- CONSTRAINTS in workflow-state.md: `[]`. Nothing to honour.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself in WORKTREE_PATH at 1713ff398:
- `npm run lint`: fails with 24 errors, all in gitignored rendered `scripts/concertino/**/*.cjs` (CON-313; confirmed
  with `git check-ignore`). `npx eslint . --max-warnings 0 --ignore-pattern 'scripts/concertino/**'` exits 0, so
  eslint is clean on every tracked file, including all changed files.
- `npm run format:check`: all files pass.
- `npm --prefix frontend run typecheck`: exit 0.
- `npm test`: root 134/134 suites (1382 tests); frontend 1317/1317 suites (13313 tests), 0 failures.
- `npm --prefix frontend run build`: exit 0.
- Backend is not touched, so `sbt testFull` was not triggered.

The five points the orchestrator asked me to verify:
1. Red evidence is real. Confirmed by my own re-run on a9060b043 (Phase 1).
2. The store never shows an item that was not undone as reverted. I read `invalidateAffectedState`
   (`patchSetsSlice.ts:170-230`) against what the server sends. A `failed` or `notAttempted` outcome always has
   `newId = None` and `resultingState = None` (`PatchSetUndoService.scala:99,105`). By target kind:
   - Panel: the store refetches the server's panels (truth) for the loaded dashboard.
   - Dashboard update: no store action, so the applied state stays, which is the truth.
   - Dashboard create: the `newId` guard skips removal, so the dashboard that still exists stays.
   - Dashboard delete: `dashboardRemoved`. The apply already deleted it, so that is also the truth.
   - Inline sources: none are listed on a failed outcome, so no source refetch happens.
   No branch reverts a not-undone item in the store.
3. Review-page e2e entry through `history.pushState({usr: state, key, idx})` + `popstate`. This uses the same history
   entry that react-router's `navigate(path, { state })` writes (`RefinementDialog.tsx:82`). After that, the real
   `PatchSetReviewPage` mounts in the running app with StrictMode on, and the real store, preview, apply and Undo
   thunk all run. Only the undo POST is intercepted. The only code it skips is the dialog's own navigate call, which
   this change does not touch. I judge it valid proof of the review page's Undo path. I also drove this path by hand
   (Phase 3).
4. User-facing text has no id, edit number, internal kind or status word. `undoChangeText.ts` builds text only from
   `kindFromWire` → `typePhrase`/`namedPhrase` (plain nouns such as "data source" and "pipeline step"), an op word
   mapped to English ("the change to", "adding", "removing"), and the user's own name, with id-shaped names dropped
   (`looksLikeRawId`). Fallback text is "a change". The guard test
   (`undoChangeText.test.ts`, "never shows an id...") and the e2e `not.toContainText(/failed|notAttempted|edit \d/)`
   check both cover this. The running app showed none of these either.
5. `git commit -n`: all three commits were made with `-n`, and each commit message says so and why (the red commit
   so its deliberately failing tests could be committed; 6ec2085fa and 1713ff398 because of the CON-313 rendered-
   script eslint errors). I confirmed that eslint fails only on those rendered files and passes on everything tracked,
   and that every other gate passes. No undisclosed hook skip.

Mutation checks (detached throwaway worktree at HEAD, removed afterwards):
- Dropping `nameIndex` from `PatchCardBody.tsx:62` makes the card test fail
  (`Expected "the Sales panel"`, received "the change to a panel"). The threaded index matters and the test catches
  its loss.
- Changing `wasUndone` to `status !== "failed"`, so that `notAttempted` and unknown statuses count as undone, makes
  5 tests fail across undoToast.test.ts, useOnApplied.test.tsx and PatchSetReviewPage.partialUndo.test.tsx.

Standards: CONTRIBUTING.md is met. There are no inline FQNs. Every changed or new file is well under 400 lines (the
largest is ProposalCard.actions.test.tsx at 298). There is no dead code, no `any`, and no TODO. One shared builder
serves both surfaces. The change adds no new UI tokens or components; it reuses the existing toast. The
`as unknown as` casts appear only in test fixtures.

### Phase 3: UI Review — PASS
Issues: none.

I started the lane servers with `start-servers.sh` and `DATABASE_URL` set to the lane DB `helio_hel2179` in the same
command. `assert-phase.sh servers` passed.
- `e2e/hel2179-partial-undo-message.spec.ts` (with `E2E_DATABASE_URL` set to the lane DB, `DB_USER`, 1 worker):
  2 passed (14.1s), on both the assistant conversation and the review page. The anchor guard in db.cjs confirms the
  backend was on the lane DB, and the teardown deleted its 2 throwaway users.
- By hand in the shared MCP browser, on port 7611 only, with no dialog open: I registered a throwaway user, created
  two dashboards, went to the review page with a two-edit patch set, ran a real Accept & apply, and clicked Undo with
  the undo POST answered by a test-only XHR/fetch override.
  - Dark, 1280: the partial result showed "Partly undone. These changes were not undone: / - the change to the
    Quarterly sales 2027 dashboard / Everything else was undone." as a warning toast.
    Evidence: /home/matt/Development/helio/.concertino/runs/HEL-2179/evidence/.concertino/scratch/HEL-2179/eval-review-partial-dark.png
  - Light, 1280: the nothing-undone result showed "Nothing was undone. These changes could not be undone:" with two
    named lines, as an error toast announced through `role=alert`.
    Evidence: /home/matt/Development/helio/.concertino/runs/HEL-2179/evidence/.concertino/scratch/HEL-2179/eval-review-nothing-light.png
  - Light, 390x844: the toast wraps cleanly above the bottom nav.
    Evidence: /home/matt/Development/helio/.concertino/runs/HEL-2179/evidence/.concertino/scratch/HEL-2179/eval-review-nothing-light-390.png
  - Console on port 7611 since navigation: 0 errors, 0 warnings. The "all" console log holds only another lane's
    port-7608 connection-refused noise, which is not from this lane.
  - The toast has a Dismiss button with an accessible name and keeps the long duration.
- Clean-up: I deleted my throwaway user by exact id with `buildUserDeleteSql` on the lane DB (row count is now 0),
  reset theme localStorage, set the viewport back to 1280x800, and stopped the servers with stop-servers.sh (no
  listeners remain on 7611 or 10518).

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- `undoChangeText.ts:14-19` (`itemName`): when the patch's own `name`/`title` is id-shaped, the code drops it and goes
  straight to the type phrase without checking `nameIndex`. Trying the index before the type phrase would name the
  item more often. This is cosmetic, because the id is never shown either way.
- The e2e spec checks only the nothing-undone shape on both surfaces. The partial ("Partly undone") shape is covered
  by jest on both surfaces and by my manual dark-theme run. A partial-body e2e case would also cover that shape in
  the running app.
- Process disclosure (evaluator): two of my gate reads went through `| tail` or `| grep`. They were reads only, not
  committed evidence. One `sed -i` mutation on the throwaway copy was refused by the agent-guard hook. I parked it and
  used the route the hook named instead (a `git apply` patch on the throwaway copy). WORKTREE_PATH was never modified.

### Follow-ups for triage
- none.
