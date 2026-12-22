## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (skip_specs: true), workflow-state.md, the driver
brief p2233.txt and the lane constraints. The change dir is untracked (not yet committed); HEAD = 92412ad1e (origin/main tip).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` -> `READY ambient=... branch=bug/google-sheets-return-e2e/HEL-2233`.
- **5 s default expect timeout: TRUE.** `playwright.config.ts:184-185` sets `timeout: 30_000`, `retries: 0`, and there is
  no `expect:` block anywhere in the config, so `expect(...).toBeVisible()` uses Playwright's 5 000 ms default. No
  `navigationTimeout` is set either, so `waitForURL` is bounded only by the per-test timeout (120 s / 180 s in these specs).
- **"waitForURL(/\/sources/) resolves at once": TRUE.** `node_modules/playwright-core/lib/client/frame.js:161-164`:
  `if (urlMatches(baseURL, this.url(), url)) return await this.waitForLoadState(...)`. The page is on `/sources` when
  each spec calls it (connector-list :44, :83, :143; return :47), so it waits for nothing.
- **CI failure lines: accurate for the cited jobs, but incomplete / one job misattributed.** From `gh run view --job <id>
  --log-failed` (failure lines only):
  - 157738970097 (e2e 6, 92412ad1e): connector-list:20 desktop at :45:67 (`getByText('Google Sheets is connected.')`
    not found); :59 desktop at :87:9 with `waiting for "http://localhost:5173/home?googleSheets=connected" navigation to finish`.
  - 157738970537 (e2e 9, same run, NOT in the orchestrator's list): return.spec:23 desktop fails at **:49:54**
    (`getByLabel('Spreadsheet')` not found, `waiting for "https://accounts.google.com/o/oauth2/v2/auth?state=stub"
    navigation to finish`), phone fails at **:48:48** (`getByRole('dialog')` not found, `waiting for navigation to
    finish`) after **50.9 s** (desktop 23.1 s).
  - 157669653682 (e2e 6, 991907455): connector-list:20 desktop + phone at :45, :59 desktop at :87.
  - 157351110388 (e2e 6, a7a4c4c5d): connector-list:59 desktop at :87.
  - **157351110154 (e2e 3, a7a4c4c5d) is NOT this bug**: its only failure is
    `hel588-cross-filter-panels-fullscreen-inspect.spec.ts:32`, a brief-listed known flake.
  - Failing tests last 19-21 s against 17-19 s for passing ones: they die at the 5 s expect, not at the test timeout.
- **Run history: TRUE.** `gh run list --branch main`: 44cef5165 (HEL-514, 00:14Z), 8ba658017, de75fa4bf, 81bce1272 green;
  a7a4c4c5d (04:09Z), 991907455, 92412ad1e red. Brief C11 also records return:23 failing once on PR #1548 before
  04:09Z, so "racy since birth" is supported, and the 04:09Z "change point" rests on 4 green runs only.
- **The trace artifact exists**: `ci.yml:857-866` uploads `test-results/` (with `trace: "retain-on-failure"`, config
  :203) plus `/tmp/backend.log` and `/tmp/frontend.log` as `playwright-report-shard-N` on failure, 7-day retention. D1's
  `gh run download` fallback is workable.
- **Call sites**: `Connect Google Sheets` is clicked at connector-list :43/:82/:142, return :44 (in a per-theme loop),
  return :117 (owner test: Google stubbed as a static HTML page, never returns, `waitForURL(/accounts\.google\.com/)`),
  form :34 (no stub: the real backend answers 503 and there is no navigation).
- **Product path**: `useOAuthReturn.ts:31-57` consumes the landing only once `userId` is known, then does a client-side
  `navigate(record.returnPath, { replace: true })`. The return to `/sources` is a same-document navigation; the one full
  document load is `/home?googleSheets=connected` on the Vite dev server (the CI project is `[dev]`).
- **Contracts**: no API or schema change is planned. The conditional MODIFIED delta on `google-sheets-source-ui` for the
  H2 path is planned (proposal "Modified Capabilities", D3, task 3.2). Fine.

The CI evidence is consistent with H1 (assertions racing a slow full-page round trip). Every failure message names a
navigation still in flight at the 5 s mark. But the plan leaves the H1/H2 line, the shape of the fix and the CI proof
loose in ways that could let a test-side wait mask a slow or reloading product path, or add a new race. The revisions
below make those points concrete.

### Verdict: REFUTE

### Change Requests

1. **Make D2's H1-vs-H2 line measurable (design.md D2 and the Risks bullet, tasks.md 2.1/2.2).** "Completes in a normal
   time" and "past any reasonable wait" are not decidable. The CI evidence shows the round trip is still in flight
   after 5 s. A spec-side wait therefore makes the spec accept any duration up to the 120 s test timeout, because
   `waitForURL` has no `navigationTimeout`. That is a timeout increase in effect, which the plan's own Non-Goals forbid
   unless the slowness is shown to be normal. Required: from the failing CI traces (at least one connector-list and one
   return-spec failure), root-cause.md records these timestamps: click, `/oauth/start` answer, the `accounts.google.com`
   302, the `/home` document response and load, `navigate` to `/sources`, the reopened dialog, and the grant-status
   GET. It compares the round-trip document load with the same test's own `page.goto("/sources")` loads in
   `openSheetsForm` (the in-trace baseline). H1 holds only if the round trip is within that baseline's range. If it is
   materially slower, the plan goes to H2 or a new hypothesis. The fix's wait must also carry an explicit bound derived
   from that measurement, not inherit the test timeout.

2. **Read the server logs and name a dev-server / environment hypothesis (design.md D2, tasks.md 1.4/2.1).** The
   `playwright-report-shard-N` artifact carries `/tmp/frontend.log` and `/tmp/backend.log`. D2 must check them around
   the failure timestamps for (a) a Vite "new dependencies optimized ... reloading" full reload and (b) 429 or other
   non-2xx answers on `/api/auth/*`, `/api/google-sheets/oauth`, `/api/connectors`. The per-user /api limit (120/60 s)
   is a known e2e failure mode per the brief. Read only targeted lines; never print an env dump. Either cause makes the
   H1 helper ineffective. A forced reload after `navigate('/sources')` drops the redux `addSourceReopen` state, so the
   dialog never reopens however long the spec waits. A 429 on the session check leaves `userId` null and the landing is
   never consumed. Add this as hypothesis H4 with its own discriminator and fix path. root-cause.md must also explain
   every distinct CI signature, not just the two in design.md's Context: connector-list :45 and :87,
   return :49 ("accounts.google.com navigation to finish") and return :48 on phone after 50.9 s, which is a far longer
   run than its siblings.

3. **Fix the H1 helper's shape and its scope (design.md D3 H1 bullet, tasks.md 4.1).**
   - (a) As written ("clicks Connect and waits for the landing document and then for the return"), awaiting
     `waitForURL(/googleSheets=connected/)` after the click adds a race in the fast direction. If the whole round trip
     (302, `/home`, `replace` to `/sources`) finishes before that call registers, the page is already on `/sources` and
     the wait hangs until timeout. Required: arm the landing wait before the click, for example
     `const landed = page.waitForURL(/\?googleSheets=connected/, { timeout: <bound from CR1> }); await click; await landed;`,
     or an equivalent `waitForEvent`/`waitForResponse` armed first. Then assert the return to `/sources` and the
     reopened dialog.
   - (b) "Use it at every Connect call site in the hel514 specs" is wrong for two of the six sites. form.spec:34 never
     navigates (real 503), and return.spec:117 deliberately stops on a static Google page. Name the four round-trip
     sites (connector-list :43/:82/:142, return :44) and state that the other two are excluded and why.

4. **Make the CI proof mechanism executable (design.md D4).** `ci.yml` triggers only on `push` to main and
   `pull_request` (lines 3-7). There is no `workflow_dispatch`, so "`gh workflow run`" is unavailable. Required, in D4:
   - The concrete mechanism for three consecutive runs on the final head, for example full-run `gh run rerun <run-id>`
     of a green run, or successive pushes, with each run id recorded.
   - That these proof reruns are distinct from the C11 one-rerun-per-failure flake allowance, and are labelled as proof
     in the PR.
   - That "the legs holding these specs" means every e2e leg running a hel514 file on that head. Today that is shard 6
     (connector-list) and shard 9 (return), and the PR may re-partition.
   - How a leg counts when it fails only on a brief-listed unrelated flake, while its hel514 tests pass. A clean
     interpretation is that the hel514 tests must be green in three consecutive runs and the leg's unrelated failure is
     named.

### Non-blocking notes

- Correct the job list in the orchestrator's records. 157351110154 is a hel588 flake, not this bug, and 157738970537
  (e2e 9) is the job holding the return-spec failures. Cite it in root-cause.md.
- workflow-state.md has `TICKET_TYPE: feature`, but this is a Bug, and the systematic-debugging law applies. The plan
  already follows that law (probe, red-first, mutation), so this is only a record fix.
- D2's mutation probe (a delay injected into the 302 or the status GET) only proves the old spec is timing-sensitive,
  which is true of any 5 s expect. It is a fine regression demonstration for the fixed spec. The cause is confirmed by
  the CI trace timeline in CR1, not by the mutation.
- Line ranges for #1554 (D5): if the fix stays spec-side, useOAuthReturn.ts is untouched. Say so explicitly in the PR
  body.
