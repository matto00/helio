## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 78a3b0fdea645c7892da14b34c2157f5479d6daa. Review base resolved live with resolve-review-base.sh (main/origin) as
790fe00d66e92e196b963a2f8d52114c40564de3. The spawn-cwd guard printed READY.

### What I verified (with evidence)

- **Diff scope.** The diff covers `LiveOutputColumn.tsx` (+17/-2), a new jest file, a new shared test harness, a refactor of
  `LiveOutputColumn.test.tsx` to use that harness, one e2e spec and the openspec artifacts. There is no backend, schema or
  styling change, which matches the proposal's non-goals.
- **Fix logic.** In `LiveOutputColumn.tsx`, `holdsDeletedOutput(coalesced.page.draftOutputs, fresh.page.draftOutputs)`
  sends the column to the `fresh` view while the coalesced view still lists an Output id that the current draft lacks.
  The comparison uses the lists' own ids, not `outputPickRemap`, as the design requires. The picker options and the
  displayed Output both come from `shown.page.draftOutputs`, so both are fixed at once. I traced the lifecycle: the bypass
  lasts until the coalesced value catches up, and that value is never older than the delete, so the column never goes
  back to a list that still has the deleted Output. Ordinary edits still coalesce, so HEL-1632's burst contract holds.
- **Root cause (systematic-debugging).** probe.txt has 3 runs per variant. In every run the column was stale at the delete
  and at the alert, and correct at +3 s. The delete-only variant behaved the same, so the cause is (A), coalescing lag,
  and it is not refusal-specific. The fix targets that cause.
- **Red-first jest, re-run by me.** I temporarily checked out main's `LiveOutputColumn.tsx` (then restored it; the git
  tree is clean). Result: `Tests: 3 failed, 3 total`, with the same failures recorded in red-jest.txt. With HEAD code the
  full liveOutput directory passes: `Test Suites: 4 passed, Tests: 40 passed`. The red evidence is genuine. Landing it in
  the same commit (allowed by C12) does not weaken it, because I reproduced it against main's component.
- **Mutations, re-run by me.**
  - M-invert (arguments swapped): 3/3 failed.
  - M-remove (`return false && ...`): 3/3 failed.
  - I restored the file after each mutation. The tests use fake timers with no advance and only synchronous getBy/queryBy
    reads, so they are non-retrying (C17).
- **Red-first e2e, re-run by me** (lane servers 7337/10244, lane DB, 2 workers).
  - Main's component: both themes failed at `expect(afterDelete.picker).not.toBe("Revenue")` (line 102).
  - HEAD: 4/4 passed with `--repeat-each=2`, light and dark.
  - The red fails at the after-delete read, before the after-alert reads. The refused-save reads are covered on main by
    probe.txt (stale at the alert in all 3 runs), and they are green on HEAD.
- **Gates.**
  - `npm run typecheck`: no errors.
  - `eslint --max-warnings 0` on `ui/liveOutput/`: clean.
  - `prettier --check` on the changed tsx and e2e files: clean.
  - I relied on the evaluator's pasted full-suite counts (root 87/87, frontend 953/953). I did not re-run the full suite.
- **AC1 (preview matches the draft after a refused save), checked live on desktop 1440x900 by me.** Each pipeline was
  seeded with the ticket's shape: an insight reads Revenue, the draft deletes Revenue, then Save & run.
  - Light: polled every 40 ms after the delete confirmed. The picker and the Outputs list changed in the same tick
    (Revenue -> Costs). The refusal alert appeared at 140 ms. The picker was "Costs" for the whole time until the alert
    and still at +3 s. The picker options were exactly ["Costs", "Weekly summary"].
  - Dark: polled every 20 ms for 400 ms. The picker never named an Output missing from the Outputs list. Alert at 146 ms;
    the picker only ever showed "Costs".
  - Console errors: only the expected 400 on `draft/save` (the refusal) and the existing schedule-404 and
    assistant-models-403 (free tier). None are related to this change.
- **Visual / DESIGN.md.** The change adds no markup or styling; it only chooses which existing view to render, so there
  is no token or component question. Light and dark screenshots of the refused state are consistent with each other and
  with sibling panels: the refusal banner, the picker on Costs, the Costs table and the "live" marker. Phone width
  (390x844, dark, delete path): the Preview tab shows the picker on Costs and no Revenue anywhere in main. The evaluator's
  `eval-phone-light-after-refusal.png`, which I viewed, shows the same in light with the refusal banner.
- **Screenshot evidence** (durable dir `/home/matt/Development/helio/.concertino/runs/HEL-1905/evidence/`):
  - `skeptic-light-desktop-before-delete.png`
  - `skeptic-light-desktop-after-delete.png`
  - `skeptic-light-desktop-after-refusal.png`
  - `skeptic-dark-desktop-after-refusal.png`
  - `skeptic-dark-phone-preview-after-delete.png`
  - persist-evidence.sh, given absolute paths, also made nested duplicate copies under
    `evidence/.concertino/runs/HEL-1905/evidence/`. The copies above are the canonical ones.
  - Nothing in this verdict rests on mtime ordering. The red/green claims rest on fresh command runs.
- **Cleanup.**
  - I deleted my throwaway user by exact id and email with deleteUsersAndFolders/buildUserDeleteSql on the lane DB.
  - Every draft was discarded before I navigated away.
  - stop-servers.sh printed `STOPPED ports=7337,10244`, and both ports now answer 000.

### Verdict: CONFIRM

### Non-blocking notes
- The e2e red fails at the after-delete read, so on main it never reaches the after-alert reads. The refused-save
  assertions are therefore proven red only through probe.txt, not through this spec. This is acceptable: the cause is the
  same and is not refusal-specific.
- The reverse case is not addressed: undoing or re-adding an Output still waits for the coalescing before it appears.
  This is out of scope for the ticket and only delays a newly added Output, so it never shows one that does not exist.
- A gitignored `test-results/` (my red e2e run's traces) is left in the worktree, not in the main checkout.
