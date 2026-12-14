## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `1e6a6f5025e59654396b6aef6c7832b94b4bf536` against live-resolved base `00f2dfed681dbda22aa8d5907cff3b2145c27665`
(origin/main merge-base). Code diff: `formSchemaRequests.ts` (new, 66 lines), `FormPanelView.tsx` (+12/-3),
`FormPanelView.schemaRequests.test.tsx` (new, 124 lines), `e2e/hel2113-form-schema-request-count.spec.ts` (new, 74 lines).
Working tree clean.

### Phase 1: Spec Review — PASS
- AC1 (find both call sites): probe.md shows the dev build's 2 per form come from StrictMode's mount, unmount and
  remount of the single `FormPanelView` effect, with unchanged inputs. Production makes 1 per form for owner and editor.
- AC2 and AC3 under the owner ruling `dedupe-dev-double` (escalation answered, design.md "Resolution of the probe"):
  the dev build now makes 1 request per form. Red-then-green is shown on a dashboard with 2 forms for owner and editor.
  The production re-measure stayed at 1 per form (green-evidence.txt).
- AC4 (behaviour unchanged): I checked it live (Phase 3) and the existing form test files have no edits.
- C2 (binding) is honoured: the count spec is untagged (dev project). It went red at 2 per form and is green at 1.
  The production build was re-measured once after the fix. C1 is retired.
- Tasks are all checked and match the diff. There is no scope creep and no backend or schema change. The spec delta
  matches the behaviour.

### Phase 2: Code Review — PASS
I ran every gate myself in WORKTREE_PATH:
- `npm run lint`: clean, zero warnings (this includes the HEL-2117 `/api` guard; the new module builds no URLs).
- `npm run format:check`: clean.
- `npm run typecheck`: clean.
- `npm test`: root 133 suites / 1373 tests and frontend 1205 suites / 12236 tests, all passed. This includes
  `sessionResetGuard.test.ts`, so the `registerSessionReset("formSchemaRequests")` registration satisfies the guard.
- `npm --prefix frontend run build`: success.

I checked the executor's declared deviations myself rather than taking them on trust:
1. Red evidence was committed as a .txt before the fix commit (bb6eadf8e, then 1e6a6f502). I reproduced the red
   myself in a throwaway detached worktree at the pre-fix commit 709c6d908, with only the new test file checked out.
   Result: 2 failed / 2 passed. The two StrictMode count tests received `ds-1, ds-1, ds-2, ds-2` and
   `panel-1, panel-1, panel-2, panel-2`. The two guard tests pass pre-fix, and they are honestly labelled as guards,
   not red proof. The scratch worktree has been removed.
2. Using RTL `configure({ reactStrictMode: true })` is legitimate and documented in the test header. The tests turn
   red without the fix, which shows StrictMode double-invoking is in effect.
3. The `registerSessionReset` registration is correct. `entries.clear()` on sign-out is safe: `drop` and `release`
   are identity-guarded (`entries.get(key) === created/held`), so a stale handle can never delete a newer entry.
4. On the no-op `sed -i`: `git diff base...HEAD -- '*.test.*'` lists only the new test file. No existing test file
   (including `FormPanelView.test.tsx`) is changed.

Module correctness:
- The drop is identity-guarded.
- `.then(drop, drop)` is attached at creation, before any consumer chain. So the entry is gone before the
  component's `.catch` sets the error state, and Retry always starts a new request.
- The release is idempotent and uses a microtask deferral. A dropped entry is never revived, because `acquire` always
  creates a new entry.
- Each mount keeps its own `cancelled` flag.

Mutations, run by me in the scratch worktree:
- M2 (zero-reference release made a no-op): the lifetime guard fails when run alone (`-t outlive`: 1 failed).
- M3 (drop-on-settle removed): the Retry guard fails when run alone (`-t Retry`: 1 failed).
- Both guards are therefore failable by a mutation of the boundary they name.

Code quality: the new files are well under 400 lines and contain no dead code, no TODOs and no inline FQNs. Naming is
clear and the comments explain why.

### Phase 3: UI Review — PASS
I started the servers with start-servers.sh on the lane DB `helio_hel2113` and stopped them afterwards with
stop-servers.sh.
- e2e, 2 workers: the count spec (owner and editor) passed, and `hel1819-form-live-region-gap` and
  `hel1784-editor-form-submit` passed as full files. Total 13 passed, 0 failed, 0 x 429.
- Manual check, dev build under StrictMode: a dashboard with 3 form panels (note form, counter form, and a form whose
  source row I deleted in the lane DB) made exactly 1 `/schema` request per form on load:
  - the 2 forms with live sources each got 200 and rendered their fields;
  - the deleted-source form got 404 and showed the inline error "Failed to load the dataset's declared schema." with
    a Retry button.
  - Retry made exactly 1 new request (404) and showed the error again. The failed request was not reused.
- The counter increment submitted (`POST .../submit` 201) and did not trigger a schema refetch.
- Breakpoints 1440, 1100, 768 and 390: no horizontal overflow; the forms, the counter and the error state all
  rendered.
- Console: the only errors were the expected `Failed to load resource: 404` network lines for the deleted source.
  There were no JS exceptions and no unhandled rejections.
- The test user was removed by exact id via `buildUserDeleteSql`.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `green-evidence.txt` says the Retry guard is "backed by ... the Retry case failing under M2". Under M2 the Retry
  case fails only because of cross-test pollution: the lifetime test leaves a never-settling `ds-1` entry behind. The
  mutation that actually backs the Retry boundary is removing drop-on-settle (M3 above, which fails the Retry case in
  isolation). Consider correcting that line so the evidence names the right mutation.
- Observation, not a regression: crossing the 768 breakpoint remounts the form panels, so each form refetches once.
  That fits D3 and the "no settled cache" non-goal, and it is 1 request per form, not a double. Mention it only if
  the e2e budget becomes tight on resize-heavy specs.
- `formSchemaRequests.ts:40`: the `as Entry<T> | undefined` cast is sound only because callers use disjoint key
  prefixes per response type (`dataset:` and `form:`). A one-line comment saying so would document the invariant.
