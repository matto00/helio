## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed HEAD:** `9dfe9fecb740d96ffbf6bcdd6698859e2261897f`.
**Review base:** `f1aed8d5552f6a1c1cedc73c625651f4fe2d7449`, resolved live.
**Cycle-2 delta:** `d670fbad1..9dfe9fecb`, one commit touching 7 files.

The cycle-1 verdict event is in the run's `events.jsonl` (line 22): `role=evaluator`, `verdict=FAIL`, `head_sha=d670fbad1...`, with the persisted `ref`.

### Phase 1: Spec Review — PASS

- **CR1 (decode parity) is resolved.** `dashboardProposalFormat.read` (`DashboardProposalProtocol.scala:200-222`) now matches spray's `ProductFormats.fromField` behaviour:
  - A missing `dashboardName` or `panels` throws a literal-message `DeserializationException` with a `NoSuchElementException` cause and `fieldNames = List(key)`.
  - A nested `DeserializationException` from `dashboardName`, `panels` or `appearance` is rethrown with the key prepended.
  - The cause is preserved, so a curated nested message is still recognised as curated by `CuratedDecode.isCurated`.
  - A proposal without `appearance` therefore fails exactly as `jsonFormat2` did, which satisfies the "behave exactly as before" requirement.
- **The patch-set scenario wording now matches the existing `PatchSetApplyResponse` contract:** `200`, a `failure` naming `uploadId`, no `applicationId`, and the set rolled back.
- **Everything that passed in cycle 1 is unchanged.** The cycle-2 diff touches only the reader, one spec file, the two review components with their CSS, and spec wording.

### Phase 2: Code Review — PASS

**Gates (all run fresh by me):**
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- `npm test` (lane `DATABASE_URL` exported): exit 0.
  - Root: 133/133 suites, 1,373 tests. This includes the helio-mcp jest suites the executor did not re-run.
  - Frontend: 1,179/1,179 suites, 12,000 tests.
- `npm --prefix frontend run build`: exit 0.
- Backend, `nice -n 19 sbt -J-Xmx3g testOnly`: exit 0, 129 suites, 1,630 tests, 0 failed. Counts come from the sbt summary and match the fresh JUnit XML.
  - Packages covered: `routes.proposals`, `routes.patchsets`, `routes.assistant`, `api.http`, `api.protocols`, `services.proposals`, `services.assistant`, `services.firstrun`, `persistence.proposals`.
  - `DashboardApplyProposalBackgroundSpec`: 16 tests (10 + 6 new), 0 failures.
  - `CuratedDecodeGuardSpec`: 4/4. The new `new DeserializationException(...)` sites have no interpolation.

**Not re-run this cycle:** the `routes.pipelines`, `routes.dashboards`, `domain`, `infrastructure` and other `services` shards. The only backend change is the `DashboardProposal` reader, and every consumer of that type is in the shard I ran: the proposal routes, the authoring parser, the assistant `propose_dashboard`, the first-run planner and the conversation repository column.

**The new regression tests are meaningful:**
- They pin `A required field is missing. (field: dashboardName)` and `(field: panels)`.
- They pin `(field: dashboardName)` for a wrong type, `(field: panels)` for a panel error, `(field: appearance)` for a bad colour, and the authoring repair text `Object is missing required member 'panels'`.
- At least the missing-member and field-path rows would fail against cycle-1 HEAD. That HEAD returned `The request body does not match the expected shape.` with no field; I observed that live in cycle 1.

**CSS:** the dedicated `__background-note` classes use only design tokens: `--app-text-muted`, `--text-sm` (14px) and `--space-3` (12px), all of which exist in `theme/theme.root.css`.

**File lengths:** the protocol file is 227 lines and the spec is 149, both under ~400.

**Executor's `sed -i` rename:** the result is the two clean class swaps shown in the diff, and lint and format pass. It is a lane-constraint breach (executor command shape), not a code defect. It is noted here and is not a verdict input.

### Phase 3: UI Review — PASS

**Setup:**
- Started servers with `start-servers.sh` on 7516/10423 with the lane DB, and asserted them with `assert-phase.sh servers`.
- Stopped them with `stop-servers.sh`.
- Confirmed backend PID 600898 and frontend PID 601146 are gone (`ps` exit 1, ports free).

**Spacing measured with `getBoundingClientRect` in both themes:**

| Review | Dark | Light |
| --- | --- | --- |
| Combined: gap from note to panel list | 12px | 12px |
| Dashboard: gap from name field to note | 20px | 20px |
| Dashboard: gap from note to "1 PANEL" section | 20px | 20px |

In both reviews the note is plain muted 14px text with no border or box. The flush-box issue from cycle 1 is gone.

**Evidence:**
- `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/eval2-combined-dark-note.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/eval2-combined-light-note.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2084/evidence/.concertino/scratch/HEL-2084/eval2-dashboard-light-note.png`

**Console:** no errors during these flows.

**Cleanup:**
- Deleted the cycle-1 test user `eval2084@example.com` (id `acf48b54-23d8-4c20-abd9-882c644313a8`) from `helio_hel2084` by exact id and email, using `userCleanupCore.buildUserDeleteSql` (psql exit 0, 0 rows left).
- The browser is back on `about:blank`.

### Overall: PASS

### Non-blocking Suggestions

- `evaluation-1.md` is untracked in the worktree. Commit it with the change dir, or leave it out, as the run's convention dictates.
