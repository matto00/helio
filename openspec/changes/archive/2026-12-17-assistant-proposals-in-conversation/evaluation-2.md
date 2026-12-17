## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `ebbfb2165c58bc036d8e33297ac436cee91fcee8`, base `6779ed8015d6d8b035f75ccfc173416c0de40fb0` (from `resolve-review-base.sh`). This cycle reviews the two new commits (`947fc3896..ebbfb2165`) on top of the cycle-1 review (`evaluation-1.md`). Spawn-cwd guard: `READY`. Part A scope only.

### Gates I ran myself

| Gate | Result |
| --- | --- |
| `npm ci` (frontend) | ok |
| Lint, format, typecheck and the 14 pre-commit check scripts | all exit 0 |
| `npm test` | Root: 134 suites / 1377 tests. Frontend: 1241 suites / 12533 tests. All green. |
| `npm --prefix frontend run build` | exit 0. The production bundle has no `"/proposals/review"` / `` `/proposals/review` `` string. |
| Backend shard 2 of 6 (`nice -n 19 sbt -J-Xmx3g testFull`) | 1940/1940 green, including `V119OwnerFkMigrationSpec` "list exactly the foreign keys…". Shard 2 was the only shard that failed in cycle 1. Shards 0, 1, 3, 4 and 5 were green in my cycle-1 run, and no backend source changed since: `docs/user-reference-inventory.md` is the only non-frontend change. |
| e2e on 7475/10382 against lane DB `helio_hel2043`, 2 workers: the hel2043 dashboard and patch specs plus hel2042 | 44/44 passed in one clean run, including the 4 new stale-refusal / re-preview / successful-retry cases. Teardown deleted all 44 throwaway users. |
| Evaluator probe: patch previews per undecided card | 3 on load, then 0 while typing, opening full size, or idling 15 s. No console errors from the card. |

Servers stopped. The worktree is clean apart from this report.

### Phase 1: Spec Review — PASS

The cycle-1 change requests are resolved:
1. **Inventory row.** The row `assistant_proposal_outcomes | owner_id | CASCADE` was added, and V119 is green in my run.
2. **Dead hand-off branches.** The dashboard and patch branches are gone. The prop type is narrowed to `pipeline | combined`. The tests were adjusted, and the bundle no longer navigates to `/proposals/review`.
3. **Reject with no response.** It now sets "Couldn't reach the server. Try again." and keeps both actions enabled. Apply's no-response path is unchanged: it switches to applying, polls, and never re-sends. A jest case covers it, and the recorded red is `cycle2-reject-noresponse-red.json`.

Every Part A acceptance criterion and driver constraint verified in cycle 1 still holds.

The D2 wording about a failed finalize is left as is (the code re-reads the stored row). It is safe and non-blocking.

The fixture restore (net diff of `e2e/fixtures` against cycle 1 is empty) and the backgrounded-shell / `/dev/null` process slips are disclosed and do not affect the code.

### Phase 2: Code Review — PASS

- `useMemo` for `extractProposals` / `placeProposals` sits above the free-tier early return, which respects the rules of hooks.
- `proposalPath` encodes `toolUseId`.
- The helio-mcp `sort` comment no longer contradicts itself.
- No file is past about 400 lines.

### Phase 3: UI Review — PASS

All states pass for both kinds at 390 and 1280 px, in light and dark. Each state also survives a refresh. The new e2e case covers a successful retry after a stale refusal.

### Overall: PASS

### Non-blocking Suggestions

- **Unused export.** `extractProposal` (`proposalExtraction.ts:57`) no longer has a production caller; only tests use it. Remove it, or retarget its tests to `extractProposals`.
- **Preview count on load.** The probe still sees 3 previews when a card loads in the dev build. Two of these are plausibly React StrictMode's double effect (`main.tsx` uses StrictMode). The third suggests the transcript object is replaced once during load. The count is bounded, and later re-renders no longer trigger previews. The executor's jest count of 1 holds for a stable transcript.
- **D2 wording.** Align D2's text with the re-read behaviour, or make `finalizeOutcome` answer the applied outcome it holds in memory.
