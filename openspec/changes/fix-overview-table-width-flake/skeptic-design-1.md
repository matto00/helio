## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 4f6e98b312a8ecfc7d91b72570c7c8554dda783c (no implementation commits yet; change dir untracked).
Artifacts: ticket.md, proposal.md, design.md, tasks.md (skip_specs: true). Driver brief p2143.txt read in full.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/overview-table-width-flake/hel-2143`.
- **Failing test location:** `e2e/hel2078-overview-widths.spec.ts:162` is `test("each table keeps its base geometry")`
  in the `[375, 390]` loop. It reads `t.offsetWidth` (integer) and compares with `toBe(BASE_TABLE_WIDTH[path](wrapper))`,
  where `pipelines: () => 700` (lines 148-152). The design's description is correct.
- **"No `min-width: 700px` anywhere" (design Facts 1):** `grep -rn 'min-width: 700px' frontend/src` returned no hits.
  `ConnectorsPage.css:42` is the only `min-width: 880px`. `PipelinesPage.css:7-8` has `.pipeline-list-table { width: 100% }`,
  and `:48-56` sets `white-space: nowrap` on th/td nth-child(3..6). `PipelineListTable.css:27-34` (scroller) has
  `overflow-x: auto; min-width: 0; position: relative`. `SortableTh.css` has no width rule. So the spec comment's
  "base min-widths ... 700" is wrong, as the design says. 700 is a content (intrinsic) width.
- **Wall-clock text in nowrap columns (design Facts 2):** `PipelineListTable.tsx:217-221` (Last Run At) and `:242-244`
  (Updated) call `formatRelativeTime(..., now)` with `now = useNow(60_000)` (`:125`). `formatRelativeTime.ts` returns
  "just now" for <=1 s and "`N` seconds ago" for 2-59 s. A freshly seeded pipeline has `lastRunAt` null (dash), so
  "Updated" is the varying cell. `useNow` freezes `now` per page load (module ticker, refreshed only after 60 s), and
  each `page.goto` reloads the module. So the label depends on the seconds between the server's `updatedAt` and the
  page load. H1 is grounded in code. A consistent 699-vs-700 is what you'd expect from digit-width differences
  ("3 seconds ago" vs "4 seconds ago") crossing the offsetWidth rounding boundary.
- **HEL-1026 claim (design Facts 3, driver candidate):** `git show adf06228a -- frontend/src/features/pipelines/` touches
  `PipelineListTable.css` only to rewrite the comment above an unchanged `position: relative`. The diff confirms this.
  It does not affect pipelines-table geometry.
- **AC coverage:** AC1 (name the cause) -> D1 + tasks 1.1-1.3, with H1-H4 probed using unrounded `getBoundingClientRect`.
  AC2 (fix the cause; tolerance only if inherent, plus a mutation) -> D2/D3 + tasks 2.1-2.3 and 3.1 (both a widening
  and a narrowing mutation). AC3 (`--repeat-each=20` at 375/390, 2 workers) -> task 3.2. Every AC is covered. No scope
  drift: product CSS is explicitly out of the plan unless the probe sends it back for revision (task 2.4 stop rule).
- **Red-first / systematic-debugging:** task 1.1 commits the runner-written red output as `.txt` before any fix. The
  risks section gives a stated fallback (direct unrounded measurement across pinned elapsed times) if the flake never
  fails locally. This matches the brief.
- **Placeholders/contradictions:** none blocking. The "expected value may not be exactly 700" is an open measurement,
  not a deferred decision. D2 says how it is derived (re-measured under the fixed clock, stated with its derivation).
  The proposal's "fix the cause where it lives" and the test-only fix agree: under H1 the cause is the test's
  non-deterministic input, and the content-sized phone table is intended behaviour.
- **Contract updates:** none needed (test-only, no API/schema change). skip_specs is justified.

### Verdict: CONFIRM

### Non-blocking notes

1. **The clock anchor needs to be named concretely.** "A fixed instant relative to the seeded rows" means the test has
   to read the pipeline's server `updatedAt` (from the POST response or a GET) and call `page.clock.setFixedTime(updatedAt + k)`
   before `page.goto('/pipelines')`. Don't use a literal constant: the backend stamps `updatedAt` from its own clock, so
   a constant would make the label "N years ago" or "just now" depending on the date. The executor should pick a `k`
   that renders a stable label and say which label it is.
2. **Clock scope:** install it after `registerAndLogin` and only for the no-folder test, as the risk note says. Check
   that the sources and connectors measurements in the same test are unchanged under the pinned clock. They also read
   time-free geometry (wrapper and 880), but confirm it in the probe log.
3. **Timeout budget for task 3.2:** the full spec file is 12 tests. At `--repeat-each=20` that is 240 tests, each with
   seeding and three page visits, on 2 workers. That probably exceeds the 600 s Bash timeout (C5). For the 20x AC run,
   narrow with `--grep "each table keeps its base geometry"` (that is exactly "at 375 and 390 px"), and run the whole
   file once at repeat 1 to satisfy C12. Or split it into calls that each finish under the timeout. Never let a
   background run outlive the tool call.
4. **The DB under e2e (C14):** every Playwright run must export the lane `DATABASE_URL` in the same command, in the
   form `e2e/support/db.cjs` accepts. Check it, because it silently falls back to the shared DB.
5. If the probe shows the connectors table (content may exceed its 880 min-width) is also time-dependent, the design
   leaves it unchanged unless shared. Record its unrounded width in the probe either way.
