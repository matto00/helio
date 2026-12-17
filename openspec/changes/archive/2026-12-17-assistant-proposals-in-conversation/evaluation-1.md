## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `947fc38967ef2f57e3cecb26465bcb3da1b0acf4` against base `6779ed8015d6d8b035f75ccfc173416c0de40fb0` (from `resolve-review-base.sh`). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/assistant-proposals-in-conversation/HEL-2043`. Part A scope only: pipeline and combined cards, retiring their routes, and the related work belong to HEL-2156 and are not judged here.

### Gates I ran myself

| Gate | Result |
| --- | --- |
| `npm ci` (frontend) | ok |
| `npm run lint`, `format:check`, `typecheck` | exit 0 |
| Pre-commit check scripts (`repo-integrity`, `e2e-types`, `helio-mcp-types`, `schemas`, `spec-structure`, `openspec`, `scala-quality`, `e2e-evidence-paths`, `e2e-user-cleanup`, `no-credential-leak`, `eslint-ts-rules`, `api-url-guard`, `tokens`, `test-temp-dir-hygiene`) | all exit 0 |
| `npm test` | root 134 suites / 1377 tests; frontend 1241 suites / 12532 tests; all green |
| `npm --prefix frontend run build` | exit 0. The production bundle registers no `/proposals/review` route; the string survives only in the dead hand-off branch (CR2) |
| `sbt testFull`, 6 shards (`HELIO_TEST_SHARD_INDEX=0..5`, `HELIO_TEST_SHARD_COUNT=6`, `nice -n 19 sbt -J-Xmx3g`) | 5 shards green: 1946, 1981, 2146, 3033 and 2141 tests. **Shard 2: 1939 passed, 1 FAILED (CR1)** |
| e2e (dev server on 7475/10382, lane DB `helio_hel2043`, 2 workers): `hel2043-dashboard-proposal-card`, `hel2043-patch-proposal-card`, `hel2042-proposal-review-summary` | 40/40 passed in one clean run. Teardown deleted 40/40 throwaway users |
| Evaluator probe (scratch spec, not committed): an undecided patch card, counting `POST /api/patch-sets/preview` | 3 previews on load. No more while typing, opening/closing full size, or 15 s idle. No card console error (one pre-login 401 from the login flow) |

Two executor claims are false:
- tasks.md 5.1 says "Backend testFull: green in cycle 2". The recorded `backend-regression-shard-green.txt` covers only 1798 tests from a subset of suites; the full suite fails.
- tasks.md 4.4 says hel1584/hel1585's CI build is "NOT confirmed". This is now confirmed in their favour: CI's `e2e` job starts `npx vite --port 5173` (`.github/actions/e2e-setup/action.yml:143-148`), so both run the dev build where the DEV-only route exists. They are not `@prod-build` tagged.

### Phase 1: Spec Review — PASS

- AC1–AC4 for dashboard and patch proposals are met in the conversation card. The server side (outcome table, apply/reject routes, `proposalOutcomes` on every response, RLS, seam) covers all four kinds. AC5 is split per the owner ruling.
- The four folded notes are done: chevron, nested settings text, helio-mcp `sort` `@deprecated`, and the Outputs list-load failure line.
- Driver constraints met:
  - The model never applies: the routes are user POSTs only, with no tool.
  - Idempotency: the claim is `INSERT ... ON CONFLICT DO NOTHING`, then a conditional `UPDATE ... WHERE status='failed' AND retryable`, and finalize runs `WHERE status='applying'`. The latch specs prove two overlapping applies run once. The recorded mutation (`mutation-read-then-insert-claim-red.txt`) shows both requests return 200 under a read-then-insert claim, so the guard can fail.
  - V159 is still free on `origin/main` (newest is V158 at 1173de3a4).
  - Schemas and the seam are in the change. `AssistantProposalOutcomeSeamSpec` checks the real routes against the committed fixtures, and the jest test decodes them.
  - No file was created or grown past 400 lines. The largest are `ApiRoutesTree.scala` (382 to 399), `RlsPolicyGuardSpec.scala` (389) and `renderWithStore.tsx` (390).
- The design deviations the executors disclosed are acceptable:
  - The patch card re-previews as soon as a failure is recorded.
  - The patch failed-apply e2e deletes the target instead of triggering a prewrite refusal.
  - "Open full size" moves the body and actions into the modal.
  - `useOnApplied` refreshes caches coarsely.
  - No apply-request schema was added: the body is a polymorphic `JsValue`. The shapes are in the route header and the fixtures.
- `git commit -n` on 71f6d78e3 (the red frontend specs) was disclosed, and the next commit ran the full hook. That is acceptable under CLAUDE.md's bypass rule.
- Minor divergence (non-blocking): design D2 says a finalize that throws after a successful apply answers "the applied outcome built in memory". `finalizeOutcome` instead re-reads the row. If the write failed, that row is still `applying`, and it reads as `interrupted` after 30 minutes even though the apply succeeded. This is safe (no double apply) but not what D2 states.

### Phase 2: Code Review — FAIL

Issues:
1. **Backend gate red (mechanical).** `V119OwnerFkMigrationSpec` "The user-reference inventory document should list exactly the foreign keys that reference users in a fully migrated database" fails at `V119OwnerFkMigrationSpec.scala:169`:
   `in the database but undocumented: HashSet((assistant_proposal_outcomes,owner_id,CASCADE)); documented but absent: HashSet()`.
   V159 adds an `owner_id → users(id) ON DELETE CASCADE` foreign key that `docs/user-reference-inventory.md` does not list. This is deterministic and will fail CI's backend leg.
2. **Dead code (CONTRIBUTING: no dead code).** `ActiveConversationPanel.tsx:303-306` now passes only pipeline and combined extractions to `ProposalHandoff`. The `dashboard` and `patch` branches of `frontend/src/features/assistant/ui/ProposalHandoff.tsx` (dashboard at about lines 24-44, navigating to `/proposals/review`, which this change removed from production) are unreachable. `ProposalHandoff.test.tsx:36` and `:57` still pin those navigations, and the production bundle still ships the `/proposals/review` navigation.
3. **Wrong state on a reject with no response.** `useProposalActions.ts` maps a `no-response` decision to a synthetic `applying` outcome for both actions. `settle(..., applied=false)` from `reject` reaches the same branch.
   - A reject whose response is lost (network drop, 503, 504) shows "Applying…" and starts the apply poll.
   - If the reject never reached the server, the poll never settles (`useApplyingPoll.settled` needs an outcome to exist), and the card ends on "Still applying. This can take a while for a pipeline." with no actions, until a reload.
   - D8's "no response → applying, never re-send" rule is about apply. A reject is a conditional insert and is safe to re-send.
   - No jest case covers reject with no response.

Otherwise the code is in good shape. Types are tight. The repository runs in the owner context with explicit `owner_id` predicates under FORCE RLS. The transcript is treated as untrusted (repeated ids are rejected, the kind check runs before the claim, every apply re-validates). The `prewrite`/`write` split preserves behaviour: each service's `apply` is `prewrite` then `write` in the old order, and the combined service now calls the pipeline service's `prewrite` and `write` in the same sequence.

### Phase 3: UI Review — PASS

- Happy path works: apply, reject, and failed apply with retry, each followed by a refresh, for both dashboard and patch cards, at 390 and 1280 px in light and dark. All 24 passed in my run, and each asserts no horizontal overflow.
- The touched hel2042 specs pass.
- Spot-checked screenshots (`e2e-evidence/HEL-2043/dashboard-undecided-dark-390.png`, `patch-applied-light-1280.png`):
  - the card sits in the log;
  - the actions are full-size targets;
  - links and the Undo toast render.
- No card-originated console errors.
- Loading ("Loading the changes…") and failure (`role="alert"`) states are present.
- Buttons have accessible names, and the card is a labelled group with a polite live region.
- The reject-with-no-response state is listed under Phase 2 issue 3.

### Overall: FAIL

### Change Requests

1. Add the row `| assistant_proposal_outcomes | owner_id | CASCADE |` to the `| Table | Column | ON DELETE |` table in `docs/user-reference-inventory.md`, plus any prose that table's section requires. Re-run `V119OwnerFkMigrationSpec` and the full `sbt testFull` in shards, and record a verbatim green run. Also correct tasks.md 5.1's "Backend testFull: green" claim.
2. Remove the unreachable `dashboard` and `patch` branches from `ProposalHandoff.tsx`. Narrow its prop to pipeline and combined extractions (for example `extraction: AssistantProposalExtraction & { kind: "pipeline" | "combined" }`) and drop or adjust the two `ProposalHandoff.test.tsx` cases that navigate to `/proposals/review` and `/patch-sets/review`. Then confirm the production bundle no longer contains a `/proposals/review` navigation.
3. In `useProposalActions.ts`, handle `no-response` from `reject` without a synthetic `applying` outcome. For example, show the request error ("Couldn't reach the server. Try again.") and keep both actions enabled, since a reject is safe to re-send. Add a jest case: reject answers `no-response`, the card does not read "Applying…" and Reject stays available.

### Non-blocking Suggestions

- **Redundant patch previews.** `extractProposals` runs on every `ActiveConversationPanel` render, and `withMintedProposalId` builds a new patch-input object each time. `usePatchSetPreview`'s effect depends on that identity, so the card sent 3 previews on load in my probe, and it will re-preview, re-stamping fingerprints, whenever the panel re-renders (for example after a send). Memoise `extractProposals(transcript)` on `transcript`, or key the preview on the tool-use id.
- **D2 in-memory answer.** Make `finalizeOutcome` answer the in-memory applied outcome when the finalize write fails, as D2 states, or amend D2.
- **`sort` doc comment.** In `helio-mcp/src/apiTypes/panels.ts`, the first line still says the value is "derived into config.timelineOptions.sort". Consider dropping that clause so the comment does not contradict its own `@deprecated` line.
- **Unencoded URL segment.** `proposalOutcomeService.ts` interpolates `toolUseId` into the URL without `encodeURIComponent`. The transcript is user-writable, so an id with `/` would misroute. Only the caller is affected.
- **Patch retry e2e.** The patch failed-apply e2e never runs a successful retry. Only jest covers the re-preview-then-apply success path.
