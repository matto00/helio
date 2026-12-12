## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: the revised fold-in only (ticket.md "## Folded-in scope", proposal.md's last What Changes bullet, tasks.md
5.1, 5.2, 5.3a-d, 5.4), re-checked against the code. Reviewed at HEAD 65cc292a44a387c987f8514c19e6ef8750127485. The
only changes in the tree are uncommitted edits to ticket.md, proposal.md and tasks.md.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/shared-items-grantee-lists/HEL-2077`.
- `git diff` of tasks.md, proposal.md and ticket.md: section 5 and the proposal bullet are new, and they match the
  ticket's folded-in scope. HEL-2094..2097 are recorded as out of scope and no task covers them. No task touches
  sources (C1), `listSummaries` or the owner-only route (C2), or the RLS harness claims (C3). Every mutation 5.x
  requires runs in jest or the seam spec, which is the same harness that checks it (C4).
- Both change requests from skeptic-design-3 have been taken up word for word:
  - **5.3 (root ids).** I re-checked each sub-task against the code:
    - `SharedPipelineSeeds.scala:24` still inserts `pipeline_roots ... VALUES ($pid, $pid, ...)`, so 5.3a is a real
      change. Its other callers are `PipelineSharedListRlsRoutesSpec` and `PipelineSharedListBypassRlsSpec`. If the
      return type changes, those callers stop compiling, so an incomplete edit fails loudly.
    - In `PipelineSharedListSeamSpec.scala:32-33`, the `ids` map has no root entries today. 5.3b adds them and requires
      the fixture to compare equal on a second run without `HEL2077_WRITE_FIXTURE`. That closes the one-run-only pass
      that random root UUIDs would otherwise cause.
    - `PipelineSummary.roots: PipelineRoot[]` (`pipelineStepWire.ts:129`). `normalizePipelineSummary`
      (`pipelinesThunks.ts:49-56`) spreads `wire`, and the client test already runs every fixture item through it
      (`pipelineService.sharedList.test.ts:40`). With the 5.3c assertion (`roots[0].id` equals the root placeholder
      and differs from the item `id`), the 5.3d mutation (rewrite `roots[].id` to `wire.id` inside
      `normalizePipelineSummary`) breaks both halves of that assertion. That mutation lives in client production code.
      The red is therefore reachable, and it cannot be satisfied by editing the test or the fixture.
  - **5.1 (pill parity).** The parity test (`DashboardChipRow.css.test.ts:56-74`) filters out only `flex-shrink*` and
    `margin*`. `.pipeline-list-table__shared-badge` (`PipelineListTable.css:125-138`) also declares
    `display: inline-block` and `vertical-align: middle`. The other declarations (padding, radius, background, color,
    font-family, font-size, font-weight, letter-spacing, text-transform) are byte-identical to
    `.dashboard-list__shared-badge` (`DashboardList.rows.css:222-234`). Route A therefore holds once those two
    declarations are exempt, and a mutation of `background` or `font-size` is compared, so it goes red. Route B is also
    sound, because `ResourceContextList.tsx:149` already renders `.dashboard-list__shared-badge` outside the dashboard
    list. `PipelineListTable.folders.test.tsx:151` is the `.pipeline-list-table__shared-badge` selector the task names.
- **5.2:** `PipelineSharedListSeamSpec.scala:14` still names `pipelinesThunks.test.ts`. The real reader is
  `pipelineService.sharedList.test.ts`.
- **5.4:** `pipelineService.ts:45` `fetchPipelines()` has no non-test importer. I grepped for `pipelineService.fetchPipelines`
  and for named imports from `services/pipelineService`, and neither returned a hit. The `fetchPipelines: jest.fn()` keys sit in
  `jest.mock("../services/pipelineService")` or `jest.mock("../../services/pipelineService")` factories (50 of 52 hits;
  the other 2 have multi-line headers). The thunk `pipelinesThunks.ts:58` is explicitly excluded. The task is
  unambiguous.

### Verdict: CONFIRM

### Non-blocking notes

- 5.1 route A, "moved to a separate rule": the parity helper finds the rule with `text.indexOf(`${selector} {`)`. A
  descendant rule such as `.pipeline-list-table__name .pipeline-list-table__shared-badge {` also contains that
  substring. If it comes earlier in the file, the helper would read the wrong block. Exempting `display` and
  `vertical-align` in the filter avoids this. If they are moved instead, the new rule needs a distinct selector, or it
  has to come after the base rule.
- 5.3d's mutation proves that the client assertion is live, not that a real client path swaps the ids. Today no list
  code touches `roots`. That is the most the owner's "a client that confuses the two fails the seam test" can ask for,
  so it is acceptable.
- 5.4: removing the mock keys is hygiene only. jest.mock factories are untyped, so leaving a key would not fail
  typecheck. Removing them is still correct.
