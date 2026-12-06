## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: cb697b2fc3ec8d86c02b9c3e7b045133ef94cd49 (cycle-2 delta: `git diff e317e6f15 cb697b2fc`). origin/main has not moved past base 17e458bdb, so V153 is still the next free migration number.

### Phase 1: Spec Review — PASS
Issues: none. The cycle-2 delta only addresses cycle 1's change request and two suggestions. It adds no scope and does not touch the behaviour cycle 1 verified (session-only create/revoke, 90/365 expiry, the `/api/auth/me` probe, V153).

### Phase 2: Code Review — PASS
Gates (fresh, WORKTREE_PATH, lane DB exported):
- `npm run lint`: exit 0
- `npm run format:check`: exit 0
- `npm run typecheck`: exit 0
- `npm test` (3 workers): exit 0. Root 127 suites, 1297 tests. Frontend 1101 suites, 11393 tests, which includes the new `ApiTokensSection.scroll.test.tsx`.
- `npm --prefix frontend run build`: exit 0
- Backend `testOnly com.helio.api.ApiTokenSessionOnlySpec com.helio.api.ApiTokenAuthSpec` (`nice -n 19 sbt -J-Xmx3g`): every test passed, no failures. The suite includes the reworked audit test.

Claims verified:
1. **Constraint slip (C2, `sed -i` rename).** `git diff e317e6f15 cb697b2fc -- helio-mcp` is identifier-only. A word-diff shows exactly `tokensOverride`→`livenessOverride` and `tokenChecks`→`livenessChecks`, at every site in `src/testing/httpHarness.ts` and `src/httpApp.test.ts`. Nothing else changed. A repo grep (excluding `node_modules`/`dist`) finds no remaining `tokensOverride`/`tokenChecks`. Root jest is green. The slip did no damage. It is still a process deviation from C2, and the executor disclosed it.
2. **Audit poll.** The `Thread.sleep(300)` calls are replaced by `eventually(timeout(5.seconds), interval(25.millis)) { auditCount("token.create") shouldBe 1 }` before the baseline is taken. Two assertions were added after the PAT revoke: total count unchanged, and `token.revoke` = 0. The test passes. It is stricter than before.
3. **Red-first caveat.** Per the executor, the pre-commit hook rejects a red-only commit, so the red `.txt` shares the fix commit. I checked the red claim independently: at e317e6f15, `ApiTokensSection.css` has zero occurrences of `table-scroll`, and the table was a direct child of the card. Both assertions in `ApiTokensSection.scroll.test.tsx` would therefore fail there, as the evidence records. The guard is structural (jsdom does no layout), and the commit message labels it that way. The layout proof is the running-app measurement below. Red evidence that is real but committed alongside the fix is acceptable given the hook.
- File sizes: `ApiTokensSection.tsx` is 197 lines, `ApiTokensSection.css` 202, the new test 60. All are under budget.

### Phase 3: UI Review — PASS
Done in the running app on :7290 (page confirmed on 7290, no open dialog), with the same throwaway user and 3 tokens (expired, never expires, dated).

At **375x800**, the numbers are identical in light and dark:
- `.app-content` scrollWidth 375 = clientWidth 375. The document scrollWidth is 375, so the page no longer scrolls sideways (cycle 1: the table pushed it out).
- The card's own scroller (`.api-tokens-section__table-scroll`, x 41..334, clientWidth 293, scrollWidth 449) holds the overflow.
- With the scroller at its start, Revoke is at 418..478. With the scroller at its end, Revoke is at 262..322, inside the card (right edge 351).

Keyboard: from the token-name input, one Tab focuses "Revoke eval ui created". The browser scrolls the card scroller to 156, putting the button at 262..322, inside the scroller (41..334). It shows a visible focus ring, which is not clipped.

The scroller itself is not a tab stop and has no region name. DESIGN.md only requires one when a table opts into `SortableTable`'s `scrollAriaLabel`, and every hidden control here is a focusable button the browser scrolls into view. So this is not a mechanical breach.

At 768, 1100 and 1440 the scroller is 638 wide with scrollWidth 638 (no overflow). `.app-content` does not overflow. At 1440 the document height equals the viewport (900). Nothing regressed. No console errors appeared during the flow.

Evidence, persisted:
- `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval2-shots/tokens-light-375-focus.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval2-shots/tokens-dark-375-scrolled.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1858/evidence/.eval2-shots/tokens-dark-1440.png`

The claims rest on the bounding-rect measurements recorded here, not on file ordering.

### Overall: PASS

### Non-blocking Suggestions
- At 375 px nothing visually signals that the Expires column and Revoke sit off to the right inside the card. DESIGN.md's shared `useScrollEdges` scroll-shadow (or `SortableTable`'s `scrollAriaLabel` region) is the house affordance for this. Whether a bespoke table should adopt it is a visual call I leave to the skeptic.
- Lane-DB housekeeping: I could not delete the throwaway user `hel1858-eval1-1796553167@example.invalid` (id `c504304b-e9e2-4129-b52e-d013d80d6c4b`, DB helio_hel1858) with `buildUserDeleteSql`. The helper refused with `userCleanup: record 0 email is outside the e2e throwaway domains`, because it only accepts `example.test`/`example.com` and I registered the user under `example.invalid`. I did not bypass the guard. The user and its 3 tokens remain in the lane-private DB only.
