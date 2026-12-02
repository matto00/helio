## Evaluation Report — Cycle 2 (evaluation-2.md)

**What was reviewed**
- HEAD: 9ef1290871f01b8653b904d4a07534712ccde2b8.
- Base: 3311f85c5de30b716abcfc5d2405e4c3b4f3bf53, resolved live.
- Focus: the cycle-2 delta `fdd99ebde..9ef129087`, which answers `skeptic-final-1.md` (REFUTE). The defect it reported: a fragment link opened in a tab already showing bare `/connectors/complete` was stripped from the URL and never read.

### Phase 1: Spec Review — PASS

**Skeptic change request 1: adopt a token that arrives after mount.** Done in `ConnectorCompletionPage.tsx:51-63`.
- On each render the page reads `incoming = tokenFromLocation(location)`.
- If `incoming` is non-empty and differs from `token`, it adopts it with `setToken(incoming)`. This is React's documented pattern for adjusting state during render. It cannot loop, because the strip empties `incoming`.
- The strip effect is keyed on the `incoming` value rather than a boolean.
- The form moved into `CompletionForm`, keyed on `token`. A new token therefore remounts the form, which resets `shape`, `credential` and `submitStatus`, and the lookup runs again.
- The existing properties hold: the token stays in memory only, and it survives the strip.

**Skeptic change request 2: regression test.** Done in `ConnectorCompletionPage.test.tsx`.
- New test: the page renders bare, then navigates in-router to the fixture URL. It asserts the lookup is called with the exact fixture token and that the location is stripped.
- New test: a half-filled form is reset when a different token arrives.
- An e2e step was also added to `hel1010-completion-token-transport.spec.ts`: open the bare path, then the fragment link, then complete the form and check the URL is stripped.

**Skeptic change request 3: spec scenario.** Added: "A fragment link opened in a tab already showing the completion page is read, not discarded". It includes the in-progress-form reset clause.
- The other edits to the spec delta are Prettier blank lines after headings, with no change in meaning.

**Non-blocking item from cycle 1:** the `??` to `||` change is applied, so `#token=` with an empty value now falls back to the query.

**Other checks**
- The `tasks.md` update matches the work.
- No scope creep, and no files touched in the sibling lanes.
- `CONSTRAINTS` is empty.

### Phase 2: Code Review — PASS

**Gates.** I re-ran these myself in WORKTREE_PATH; logs are in `.concertino/scratch/HEL-1925/eval2-*.txt`.

| Gate | Result |
|---|---|
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| `npm run typecheck` | exit 0 |
| `npm run check:schemas` | exit 0 |
| Root jest | 92/92 suites, 985/985 tests |
| Frontend jest | 960/960 suites, 11229/11229 tests (the 2 new tests included) |
| `npm --prefix frontend run build` | exit 0 |

**Red, verified independently.** I checked out fdd99ebde's `ConnectorCompletionPage.tsx`, kept the new tests, ran them, then restored the file. The tree was clean afterwards.
- 2 of 13 tests failed, and they are exactly the two new cycle-2 tests:
  - "reads, not discards, a fragment link opened in a tab already showing the page"
  - "resets a half-filled form when a different token arrives in the same tab"
- This matches the committed `red-cycle2-page.txt`.

**Mutation (mine, restored afterwards).** I removed `key={token}` from `<CompletionForm>`.
- Result: 1 failed. The reset test went red, so that test proves the key does real work.

**Code quality**
- The split into `CompletionForm` is small and clear.
- No `any`, no dead code, no storage writes.
- The `setToken` call during render is guarded, so it cannot run on every render.
- No React warnings appeared in the browser console.

### Phase 3: UI Review — PASS

**Servers.** Started with `start-servers.sh`, using lane DB `helio_hel1925` and `ANTHROPIC_API_KEY` empty. I stopped them afterwards with `stop-servers.sh` (`STOPPED ports=7357,10264`).

**e2e.** `hel1010` + `hel1923`, dev project, 2 workers: 5/5 passed. This includes the new same-tab test, which completes a real minted token.

**Browser probe on port 7357, same-tab case.** No dialogs were open. I instrumented XHR and fetch to record request bodies, and set a `window` marker to detect a reload.
1. I opened bare `/connectors/complete`. It showed the missing-token message.
2. In the same tab I went to `#token=eval2-first%2Btok`. The marker survived, so this was a same-document navigation.
   - The lookup body was `{"token":"eval2-first+tok"}`, decoded correctly. It was sent twice, which is the StrictMode dev double-effect.
   - The URL was stripped to `/connectors/complete`.
   - The page showed the invalid-or-expired alert, which is the correct result for a bogus token.
   - This is exactly the case the skeptic reproduced, and it now behaves correctly.

**Browser probe, token change.** Still in the same document, I went to `#token=eval2-second`.
- A fresh lookup was sent with `{"token":"eval2-second"}`.
- The URL was stripped again.
- This shows the state resets and the lookup re-runs when the token changes.
- I did not exercise the reset of a half-typed credential in the browser, because that needs a live valid token. It is covered by the unit test and the key-removal mutation above.

**Console.** The only errors were the expected network failures: a 401 from `/api/auth/me` (unauthenticated) and 400s from `/api/connectors/completion/lookup` (bogus tokens). There were no JS errors and no React warnings.

**Layout.** No new UI surface was added in cycle 2. Cycle 1 already checked the breakpoints.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- PR body: state the deploy order (frontend release before the owner-only `deploy-mcp.sh`) and the HEL-1861 overlap. Also note that `openspec/specs/connectors/connector-completion-token/spec.md:183` is rewritten at archive.
- Reopening the same token in the same tab, after a terminal state such as success or invalid, leaves the page in that state, since `incoming === token`. This is reasonable for a single-use token. No change is needed.
