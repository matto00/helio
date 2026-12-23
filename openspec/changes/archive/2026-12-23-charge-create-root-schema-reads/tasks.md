## Standing Constraints

- [C1] Stop and report, never pick new numbers: no HEL-2215 limit, pool size, heap or margin is loosened (352 MB pool,
  750,000 columns, 1.10 margin, `-Xmx1536m` test heap). Stop if: a fixed path's measured peak does not fit inside its
  claim at 1.10; the projected read's Sleeper estimate x 1.10 exceeds 352 MB; or either Sleeper apply (existing root,
  inline root) is refused on an empty pool.
- [C2] Red first: the red runs (1.1-1.3) are committed as raw runner output (`.txt`) before any implementation code.
- [C3] No migration. Stay off HEL-2227 (Sheets) and HEL-564 (GCS) files; name every shared HEL-2215 helper changed.
- [C4] C1 judged not applicable to the inline-root Sleeper apply (f127f1: not-applicable-ship was ruled by the overnight driver (a Claude session coordinating the lanes, not the owner), recorded via concertino answer as self-approved; the event log tags it role=orchestrator / answer_source=agent-default. Not an owner decision). measurements.md and the PR body
  say so and why, with the numbers; state the Sleeper figures are from a synthetic 656,710 x 16-char row, not the real
  reply; an inline-root peak above main's 319.6 MiB in any later run is a regression: escalate, do not ship.

## 1. Red first and measurements (before any implementation code)

### Tests

- [x] 1.1 Parse counters (design D4) proven on a direct `findByIdOwned`; red spec on the lane DB for every row of D4's
  table, run serially, counting the patch-set row's "before" on main. Commit red `.txt`; correct the table if main differs.
- [x] 1.2 Claim specs red on main (D4): create, proposal apply, patch-set apply over an existing wide root on a full pool;
  two roots over capacity; inline SQL root plus wide existing root on a busy pool.
- [x] 1.3 Heap proof on main at the HEL-2215 test heap (harness outside the default run): proposal apply with Outputs over
  an existing Sleeper-sized stored root with at least one step, and the inline-root Sleeper apply; peak, heap, CPUs, Java
  version. Commit raw.
- [x] 1.4 Prototype-measure the streamed projected read's peak (Sleeper + HEL-2215 synthetic shapes); reuse or fit the
  estimate at >= 1.10 (D2); record in `measurements.md`. Stop point C1.
- [x] 1.5 Handback list: every `findByIdOwned`/`findByIdInternal`/`findByIdOwnedByInternal`/`findByIdsOwned`/
  `findByIdsInternal` (any full-row read) reached from create, proposal and patch-set routes, marked fixed or leftover
  (design Planner Notes list, incl. `PipelineNodeSchemas.schemaAtNode` via `PatchSetOutputResolvers:143`).

## 2. Implementation

### Backend

- [x] 2.1 D1 schema-free owned read in the six ownership sites (incl. patch-set preview); dry runs and creates without
  Outputs (steps or not) read no list and take no claim; verify 1.1.
- [x] 2.2 D2 projected streamed read (`SimpleDBIO`, fetch size, `VectorBuilder`, user context + owner) + factored
  per-element read (same type, same WARN); equality spec against today's parse incl. unknown types, `nullable`, a bad
  shape (falls back, fails as today), and a list wider than its precount (refused busy).
- [x] 2.3 D2 `StoredRootSchemas`: precount, sum, too-wide first, one claim last in the step, release once; wired into
  create, proposal dry run, patch-set dry run; verify 1.2 green.
- [x] 2.4 D3 pass-through beside the response (JSON unchanged), REST/SQL/static, `ResolvedSource`, create's internal
  parameter, `resolveOneRootSourceId`; `addRoot` unchanged; show create consumes only `name`/`type`; held counts 0.
- [x] 2.5 Refusal mapping per route (pipelines, proposal validate/apply, combined, patch-set preview/apply, assistant,
  first-run) equals that route's existing read-limit refusal; route-level specs green.
- [x] 2.6 skeptic-design-5 notes: `StoredRootSchemas` counts and reads a source named by two roots once; skip
  `outputNodeSchemas` when there are no Outputs; keep heap-proof secondaries small; a badly shaped stored list no longer
  fails a create that reads no list (only a non-app write makes one) - state it in the PR and `files-modified.md`.
- [x] 2.7 Split any file this change grows past ~400 lines (behaviour-preserving); verify `wc -l`.

## 3. Verification

### Tests

- [x] 3.1 Mutations (drop claim, restore a full parse, drop a release, drop the pass-through) each turn a spec red.
- [x] 3.2 Heap proof after (1.3 harness): peaks inside claims; both Sleeper applies succeed on an empty pool. Commit raw;
  update `measurements.md`.
- [x] 3.3 Backend suite in shards under the Bash timeout (`nice -n 19 sbt -J-Xmx3g`, lane DB), all green, HEL-2215,
  pipeline-create, proposal and patch-set specs included.
- [x] 3.4 `files-modified.md` lists changed shared helpers and the 1.5 leftovers.
