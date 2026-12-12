## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `9dfe9fecb740d96ffbf6bcdd6698859e2261897f`. Diff base was resolved live with `resolve-review-base.sh`
(main/origin): `f1aed8d5552f6a1c1cedc73c625651f4fe2d7449`. The diff is 49 files, +2034/-75.

### What I verified (with evidence)

**Guard.** `assert-cwd.sh` returned READY. I read lane-constraints.md in full. I opened no .env file.

**AC1: MCP `update_dashboard` sets, clears and keeps all three kinds.**
- `helio-mcp/src/tools/dashboardCanvasSchema.ts` is a zod discriminated union of gradient, texture and image. It uses
  strict objects. The `uploadId` pattern is lowercase, the same as `schemas/dashboards/dashboard-appearance.schema.json:62`.
  Hex stops accept either case, the same as schema line 36.
- `updateDashboardAppearanceSchema` declares `canvas` as `.nullable().optional()`, and `writeEdits.ts` wires it in.
- `scheduleTools.ts` `updateDashboardHandler` handles the three cases:
  - an object is sent unchanged;
  - `null` is mapped to an appearance with no `canvas` key, and the server's replace semantics clear it;
  - an absent key triggers `readStoredCanvas`, which pages `listDashboards(200, offset)`. I checked the paging: that call
    sends `include=shared`, and the server clamps `limit` to `Page.MaxLimit = 500`, so the 200 step never skips a page.
    When the dashboard is not found, the tool throws before any PATCH.

**AC2: proposals carry an appearance through validate, apply and patch-set undo.**
- `DashboardProposal.appearance` has the type `Option[DashboardAppearancePayload]`, the PATCH payload type, and a
  hand-written reader handles it.
- `DashboardProposalService.validate` calls `validateAppearance` before bindings, and `apply` runs `validate` first.
- `applyLayout` persists the appearance in the same `dashboardService.update` call as the layout. If that update fails,
  `deleteInternal` rolls the dashboard back.
- The combined proposal checks the appearance at validate and apply, before the pipeline phase writes anything.
- The patch-set path already routes through `DashboardService.update` (`PatchSetApplyForward.scala:44`, plus the
  rollback and undo restorers). `PatchSetDashboardBackgroundSpec` pins preview, apply and undo for each kind, and an
  undo back to a prior canvas of another kind.

**AC3: same validation and ownership check.**
- `DashboardService.checkAppearance` runs `checkProposalAppearance`, which is `normalizeAppearance` (the PATCH decode)
  plus a check that both colours are present. It then runs the same `canvasGuard` instance that `DashboardWrites.applyUpdate`
  uses, against the caller, who is the future owner.
- I confirmed the production wiring: `ApiRoutesPipelineWiring.scala:109` passes the real `dashboardService`.
- I ran the foreign-upload refusal tests myself:
  - Through a proposal: `DashboardApplyProposalBackgroundSpec` "refuse a foreign upload at validate and apply, creating
    no dashboard and no panel". It asserts the dashboard and panel counts.
  - Through the combined proposal, the assistant `propose_dashboard` and a patch-set: the specs listed in the run below.
  - Through MCP: `agentDashboardBackground.test.ts` runs the real MCP server with an injected fetch and asserts a tool
    error carrying the server's message.
- The executor's live probe against the real backend (live-probe.txt, step 3) shows the MCP foreign-upload `400` with
  the stored appearance unchanged. That is a claim I did not re-run. My own evidence is the route-level specs, which hit
  the real DB guard.

**AC4: colour-only MCP update keeps the canvas.**
- `updateDashboardCanvas.test.ts` covers keep, keep from the second page, fail-closed and name-only.
- The description text states set, clear and keep, and the non-atomic race (`scheduleTools.ts:80-87`).

**AC5: seam test.** `dashboardCanvasSeam.test.ts` reads every file in `shared-test-fixtures/dashboard-background/`:
- It asserts that the fixtures cover exactly the gradient, image and texture kinds.
- It parses each fixture through the real input schema and handler and asserts that the PATCH body's canvas deep-equals
  the fixture.
- It rejects the kind, key, stop-count, direction, texture, fit and uploadId violations.

**AC6.** No `helio-mcp/dist` path appears in the diff. Tests import from source.

**AC7.** I checked every changed file against the ~400-line limit. None is at or above 380 lines. The largest are
`DashboardService.scala` at 334 lines and `ApplyProposalSpecBase.scala` at 362.

**Out-of-scope edits.**
- `scripts/lib/jest-timing-capture.test.js` was changed because this branch's path contains "agent". The test now checks
  reporter names. It is a narrower assertion with the same intent, and it is justified.
- One CLAUDE.md endpoint line was added.

**Gates I re-ran myself:**
- Root jest, 9 suites (canvas seam, update canvas, the agent MCP harness, scheduleTools, proposal and combined handlers,
  jest-timing-capture): 75/75 passed.
- helio-mcp `npm run typecheck`: exit 0.
- Frontend jest `--testPathPatterns=ProposalReview`: 10 suites, 52/52 passed.
- Backend, `nice -n 19 sbt -J-Xmx3g testOnly` with the lane `DATABASE_URL` exported, 10 suites, 64/64 passed:
  - DashboardApplyProposalBackgroundSpec, CombinedApplyProposalBackgroundSpec, PatchSetDashboardBackgroundSpec,
    AssistantProposeDashboardBackgroundSpec;
  - AssistantProposalToolSchemasGoldenSpec, CuratedDecodeGuardSpec, DashboardApplyProposalSpec, CombinedApplyProposalSpec,
    DashboardBackgroundSeamSpec, DashboardAuthoringParsingSpec.
- Mutation evidence (mutation-runs.txt) was read as a claim. It is consistent with the test structure: validate-proposal
  would answer 200 without `validateAppearance`, which the refusal tests assert against.

**UI.**
- I started servers with `start-servers.sh` on 7516/10423 using the lane DB, and `assert-phase` passed.
- I registered a throwaway user and opened `/combined-proposals/review` with a combined proposal carrying a gradient
  appearance in the router state. "Includes a custom background" renders as plain muted text under the dashboard eyebrow.
  Computed style: 14px (`--text-sm`), `rgb(100,94,86)` muted in light, margin 0 0 12px (`--space-3`).
- It reads correctly in both dark and light, matches the modal's sub-copy style, and adds no new component or hardcoded
  value.
- Screenshots:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/skeptic-final-combined-theme1.png` (dark)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/skeptic-final-combined-light.png` (light)
- For the dashboard ProposalReview note, I relied on its jest test plus the evaluator's measured spacing. It uses the
  same token set.
- Cleanup:
  - I deleted the user `7a897d6a-9f0d-4dd7-b6c2-42ebf03e0638` / `skeptic2084@example.com` by exact id via
    `buildUserDeleteSql`; 0 rows remain.
  - I stopped the servers with `stop-servers.sh`.
  - The browser was left on `about:blank`.

### Verdict: CONFIRM

### Non-blocking notes
- The seam test's negative cases are a hand-written list. They are not derived from the JSON schema, so a future schema
  tightening, such as a new required key, would not turn it red automatically.
- The keep-read test fakes do not assert that `include=shared` is sent. Without it, an editor's colour-only update on a
  shared dashboard would fail closed rather than misbehave, so this is safe but untested.
- `dashboard-proposal.schema.json`'s `appearance.description` starts with a "HEL-2084:" ticket reference. That is
  harmless, but contract descriptions are read by clients.
- `evaluation-1.md` and `evaluation-2.md` are untracked in the change dir.
