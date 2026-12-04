## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: ticket.md, driver-brief.md, proposal.md, design.md, tasks.md and skeptic-design-1.md, against the live tree at
HEAD 275e6a7b77a7c941b32b1e37cf9174d79012c670 (= base; nothing committed yet). The spawn-cwd guard printed READY.

### What I verified (with evidence)

- **CR1 (the D5 line budget) is addressed.**
  - design.md D5 has a new "Line budget" bullet. A PDP part that would pass 400 lines after D5 is split by top-level
    describe into a new `PipelineDetailPage.<topic>.test.tsx` sibling, per D4/D4a. D6(a), D6(b) (with base = the
    275e6a7b7 part) and D5's (i)-(iii) proofs are re-applied to the resulting parts.
  - The shared-helper option is rejected, with a reason. The reason holds in the tree: in
    `PipelineDetailPage.metaBar.test.tsx`, the main describe's `beforeEach` (:68-100) uses the file-level `jest.mocked`
    handles (:33-44), and those are declared per part.
  - The Goals bullet and tasks 2.1, 2.2 and 6.5 now cover every PDP part that D5 touches.
  - The Context now names metaBar and says that D5(ii)'s measurement is the authority.
  - Headroom check: metaBar has 375 lines. Its main describe has a 5-line `beforeAll` and a 33-line `beforeEach`.
    "pinned footer actions" (:171) has no hook. So copying the setup verbatim pushes the file past 400, and the split
    path will be taken. That is the case the revision now governs.
- **CR2 (exact selection) is addressed.**
  - D5 has a new "Exact selection" bullet. Each describe is selected by an alternation of its exact full test names,
    each regex-escaped and anchored `^...$`, generated from the base `--json` inventory.
  - The ran set (non-pending `assertionResults`) must equal the expected set, or the run is invalid. A re-opened
    describe counts as all of its occurrences.
  - The comparison is recorded in both the red and the green evidence, and task 2.2 repeats it.
  - This closes the prefix over-selection I measured in round 1. It also catches a full-name collision: a run that
    selects the wrong set is invalid, not a pass.
- **CR3 (the total) is addressed.** proposal.md:3-4 and the design.md Context both state 7,565, call the ticket's
  inherited figure a mis-sum, and use task 1.2's re-measured value for the PR table. I re-summed the counts:
  461+689+714+548+690+962+472+422+658+685+649+615 = 7,565.
- **Round-1 non-blocking notes were folded in.**
  - D3 R1 now says DashboardChipRow `:58` "already reads through `readCssWithImports`; red proof only".
  - D5(iii) now names within-file `--randomize`.
  - An intra-describe order dependence now explicitly stops the work and is escalated.
  - D4 now notes that `features/home/test/` already exists.
- **Independent checks of the whole design.**
  - **Network guard.** metaBar, renameBeforeunload, stepPreview, scheduleBar and cancelConfirmation are all listed in
    `frontend/src/test/networkGuard.ts` `NETWORK_ALLOWLIST` (:44-48). Any new PDP sibling from the D5 split needs adding
    there. D5 routes that "per D4/D4a", and D4's network-guard bullet covers it. An unlisted file fails loudly in jest, so
    nothing would be silently blinded.
  - **Prettier.** The repo `.prettierignore` excludes `openspec`, so the over-long proposal line (:4) does not threaten
    `format:check`.
  - **Leak mechanism.** The main describe's `afterEach` runs `jest.clearAllMocks()`, which clears call records but not
    `mockResolvedValue` implementations. That is the mechanism by which defaults leak into later describes. Copying the
    setup per describe is the correct minimal fix, and it changes no production code.
  - **Everything else is unchanged from round 1 and still holds:** D2 (facade), D3 (CSS reader inventory and build
    identity), D4/D4a, D6, D7 and D8 (`frontend/index.html` out of scope, with the keyword left to the orchestrator).
  - **No blocking placeholders.** The remaining TBDs are executor measurements that have a named acceptance signal (for
    example "names checked free" and "listed in allowed-diffs").

### Verdict: CONFIRM

All three round-1 change requests are addressed in the artifacts with concrete, checkable rules. The design is
implementable without a decision it leaves open.

### Non-blocking notes

1. **Hook placement in D5 fixes.** D5 says "add to THAT describe the setup it relied on" but not where. A copied
   `beforeEach` appended after a describe's own `beforeEach` runs later and overrides it. For example, Share menu item's
   own hook (:134) sets `ownedPipeline`, and the main describe's `getPipelineByIdMock.mockResolvedValue(defaultPipeline)`
   would override it. The tests might then pass for a different reason. Place copied hooks BEFORE the describe's own
   hooks, matching how the leaked state originally preceded them. Alternatively, copy only the missing statements and
   say which you did in `pdp-isolation-allowed-diffs.txt`.
2. **Name pins for D5-created PDP siblings.** D7's grep rule is phrased as "before moving any file". Apply it explicitly
   to any new `PipelineDetailPage.<topic>.test.tsx` that D5 creates. That covers the `NETWORK_ALLOWLIST` entry, the
   HEL-1966 comment block at networkGuard.ts:36, and any tooling that lists PDP parts. Record the results in
   `name-pins.txt`.
3. **How the selection runs.** Invoke the exact-selection alternation through node's `child_process` with an argv array,
   not a shell string. Test names contain `'`, `—`, `(` and `)`, and argv avoids every quoting hazard (C2).
