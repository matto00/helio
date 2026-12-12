## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: `d670fbad191dada26611b2158f35fcf31dffd639`. Diff base resolved live with `resolve-review-base.sh`:
`f1aed8d5552f6a1c1cedc73c625651f4fe2d7449`.

### Phase 1: Spec Review — FAIL

Most of it passes: AC1 (MCP set, clear and keep for all three kinds), AC2 (validate, apply, and patch-set
preview/apply/undo for gradient, texture and image), AC3 (the same `decodeCanvas` plus `DashboardCanvasUploadGuard`
through `DashboardService.checkAppearance`; foreign-upload refusal proven through proposal routes, combined, the
assistant and the MCP handler, plus the executor's live probe), AC4 (keep-read, fail closed), AC5 (seam test),
AC6 (no dist rebuild) and AC7 (no file over ~400 lines). All tasks are checked and match the code. The schema and
the assistant tool schema both gain `appearance` (drift gate green). CONSTRAINTS is empty.

Issue (spec divergence): **a proposal WITHOUT `appearance` does not behave exactly as before.** The spec says "A
proposal without `appearance` SHALL behave exactly as before", and design D2 says "byte-for-byte unchanged". The
hand-written `dashboardProposalFormat.read` (`DashboardProposalProtocol.scala:200-210`) replaced `jsonFormat2`. It
drops spray's field-path wrapping (`ProductFormats.fromField`, spray-json 1.3.6 `ProductFormats.scala:57-65`: a missing
member is raised with a `NoSuchElementException` cause and `fieldNames = List(key)`, and a nested
`DeserializationException` gets `key ::` prepended). `BodyDecodeErrors.clientMessage` builds the client `400` from
exactly those two things. Observed live on the lane backend (`POST /api/dashboards/validate-proposal`):
- `{"panels":[]}` now returns `The request body does not match the expected shape.` Under `jsonFormat2` it returned
  `A required field is missing. (field: dashboardName)`: the field name and the "missing" classification are gone.
- `{"dashboardName":5,"panels":[]}` now returns the same message with no `(field: dashboardName)`.
- `{"dashboardName":"x","panels":[{"type":"text"}]}` now returns `proposal panel 'title' is required` with no
  `(field: panels)` suffix.
- The model-facing text also lost the field name: `DashboardAuthoringParsing.parseProposal` (the authoring repair
  prompt) and `AssistantToolExecutor.decode` (the `propose_dashboard` tool error) now say
  `Object is missing a required member` where they said `Object is missing required member 'panels'`.
No existing test pinned these messages, so every gate stayed green.

### Phase 2: Code Review — FAIL

Gates, run fresh by the evaluator in `WORKTREE_PATH`:
- `npm run lint`: exit 0. `npm run format:check`: exit 0.
- `npm test` (root + frontend; lane `DATABASE_URL` exported): 133/133 root suites (1,373 tests) and 1,179/1,179
  frontend suites (12,000 tests) passed.
- `npm --prefix frontend run build`: exit 0. `npm --prefix helio-mcp run typecheck`: exit 0.
  `npm run check:schemas` (assistant parity included): in sync.
- The new helio-mcp and script tests (`updateDashboardCanvas`, `dashboardCanvasSeam`, `agentDashboardBackground`,
  `scheduleTools*`, `jest-timing-capture`) were also run explicitly: 6 suites, 61 tests, all passed.
- Backend (`nice -n 19 sbt -J-Xmx3g testOnly`, four shards, results counted from fresh JUnit XML):
  - Shard 1: `routes.proposals`, `routes.patchsets`, `api.http` (incl. `CuratedDecodeGuardSpec`),
    `services.proposals` and `services.dashboards`. 63 suites, 612 tests, 0 failures.
  - Shard 2: **every other `com.helio.api.routes.*` package**, which is the shard the executor did not re-run, plus
    `services.assistant`. 148 suites, 1,768 tests, 0 failures.
  - Shard 3: `routes.pipelines`. 112 suites, 1,155 tests, 0 failures.
  - Shard 4: `api.protocols`, `services.patchsets`, `services.firstrun`, `services.panels`, `services.workspace`,
    `persistence.proposals`, `persistence.dashboards` and `infrastructure.ai`. 150 suites, 1,523 tests, 0 failures.
  - Not re-run by the evaluator: `domain.*` and the remaining `infrastructure.*`/`services.*` packages. None of them
    touches a changed type.
- File lengths: every file created or grown stays under 400 lines. The largest is `ApplyProposalSpecBase.scala` at 362
  lines (it was 352).

Issues:
1. The decode regression described in Phase 1 (`DashboardProposalProtocol.scala:200-210`). It is also a
   code-quality issue: the old reader's `deserializationError` sites had the message
   `Object is missing required member '<key>'`, and the new one has the generic `Object is missing a required member`.
   That change was made to satisfy `CuratedDecodeGuardSpec` (no interpolation). A plain literal per field
   (`"Object is missing required member 'dashboardName'"`) satisfies the guard and keeps the old message.
2. `ProposalAppearanceFormat` errors carry no `appearance` field path either. A wrong-typed colour returns
   `an appearance colour must be a string, got a number` with no `(field: appearance)`, unlike every other nested
   member. This is minor and gets fixed by the same wrapper.

Everything else checks out:
- One check is reused (`checkAppearance`, which calls `normalizeAppearance` and then `canvasGuard.check`). There is no
  second decoder and no second guard.
- Apply writes the appearance in the layout `update`, and a failure rolls back through `deleteInternal`.
- The combined proposal copies `appearance` through `combined.dashboard.copy(...)`.
- The keep-read pages `listDashboards` (`include=shared`) and fails closed.
- The zod mirror is never stricter than the server, and the seam's negative rows pin it.
- Tests are meaningful, and the executor's mutation evidence shows each one fails when its guard is removed.
- `CLAUDE.md`: the one endpoint bullet is in scope. Its claims match the code: 400s at validate and apply, combined
  before the pipeline phase, and keep-read fails closed.
- `scripts/lib/jest-timing-capture.test.js`: the edit is correct and needed. `REPORTER_PATH` is an absolute
  `__dirname` path, so in this checkout (`.../agent-dashboard-backgrounds/...`) the old
  `JSON.stringify(cfg)).not.toContain("agent")` fails no matter what the code does. The new assertion pins the exact
  reporter list, which is a stronger check of the same property. It is out of ticket scope but acceptable as a
  fix-in-PR for a gate that fails on this branch.
- Patch-set foreign upload: `200` with `failure` and no `applicationId`. That is the existing
  `PatchSetApplyResponse(edits, failure, applicationId)` contract for a mid-set refusal, so it is not a new behaviour.
  The spec scenario says "apply is refused with the `uploadId` message and nothing in the set is written". It states
  no status code, so it is accurate, but see the suggestion below.

### Phase 3: UI Review — PASS

Servers were started with `start-servers.sh` (lane DB exported), verified with `assert-phase.sh servers`, and stopped
with `stop-servers.sh`. Backend PID 410553 and frontend PID 410769 were both confirmed gone. All browser work used only
port 7516.
- Dashboard review: a proposal with a gradient appearance was handed in through router state. The review shows
  "Includes a custom background". Accept created the dashboard, and the list record's appearance equals the proposal's
  (gradient canvas included). Evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/eval-review-dashboard-theme1.png`
  (dark theme).
- Combined review, light theme: a texture appearance shows the line under "Dashboard — Eval Combined". Accept created
  both the pipeline and the dashboard, and the stored canvas is `{"kind":"texture","texture":"paper"}`. Evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/eval-review-combined-light-line.png`.
- Unhappy path: a review proposal naming a missing upload, on Accept, shows the server's `canvas.uploadId ...` message
  inline and creates nothing. The only console error is the expected network 400.
- At 390 px (light theme) the layout does not break. Evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/eval-review-dashboard-light-390.png`.
- No console errors other than that expected 400. The line is plain text, and the Accept and Reject buttons keep their
  accessible names.

### Overall: FAIL

### Change Requests

1. `backend/src/main/scala/com/helio/api/protocols/proposals/DashboardProposalProtocol.scala:200-210`: restore spray's
   field-path semantics in `dashboardProposalFormat.read`, so a proposal without `appearance` decodes and fails exactly
   as `jsonFormat2` did. Read each member through a small helper that:
   (a) on a missing key, throws
   `DeserializationException("Object is missing required member 'dashboardName'", new NoSuchElementException("dashboardName"), List("dashboardName"))`.
   Use a literal string per key (no `$` interpolation, so `CuratedDecodeGuardSpec` stays green). Do the same for
   `'panels'`.
   (b) on a nested `DeserializationException(msg, cause, names)`, rethrows it with `key :: names`. Apply this to
   `dashboardName`, `panels` and `appearance`.
   A non-object body may keep raising a shape error.
2. Add a regression test that pins the messages for a proposal without `appearance`, for example in
   `DashboardApplyProposalBackgroundSpec` "behave exactly as before". It should assert that `validate-proposal` with
   `{"panels":[]}` answers `400` containing `A required field is missing. (field: dashboardName)`, and that a panel
   missing `title` answers with `(field: panels)` in the message. Optionally, also assert that
   `DashboardAuthoringParsing.parseProposal("{\"dashboardName\":\"x\"}")` still names `'panels'`.

### Non-blocking Suggestions

- Both review lines reuse an empty-state class (`proposal-review__empty`, `combined-proposal-review__empty`) for a line
  that is informational and not empty. In the combined review the bordered line box sits flush against the first
  panel card, with no gap (see the light-theme screenshot). This is visual and design judgment, deferred to the
  skeptic. A dedicated class with a `--space-*` margin would fix both.
- The spec scenario "Foreign upload refused in a patch-set" could say "apply answers `200` with a `failure` naming
  `uploadId` and no `applicationId`". The existing contract has that shape, and saying so avoids reading "refused" as
  a 4xx.
