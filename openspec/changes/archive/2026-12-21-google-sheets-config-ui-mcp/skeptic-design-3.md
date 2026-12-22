## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: the uncommitted planning artifacts in `openspec/changes/google-sheets-config-ui-mcp/` on HEAD
`5fc21aba1b77fa1039da34d3aae47baf56456c35`; `origin/main` is `a7ba9e3e5` (only `frontend/package.json` and its lock
file differ). Design text, driver brief and earlier reports were treated as claims.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=feature/google-sheets-config-ui-mcp/hel-514`.
- **Round-2 CR2 (D1 proof sites): resolved.**
  - The completion scenario is gone. The proofs are now a parse/encode round trip with two mutants, and
    PATCH-keeps-brand with a carry-over mutant. Both reach real code: `ConnectorAuthShape.format`, and
    `ConnectorEntityService.update`, which today carries only `existingImplicit`.
  - The old-rows assertion is now on the parsed shape plus "no `brand` key".
- **Round-2 CR3 (grant detection): resolved.**
  - Form and tool both use `GET /api/google-sheets/oauth`. The route code allows token callers: only `startRoute`
    checks `tokenId`.
  - The revoked case is covered without parsing text. The three curated messages are in
    `GoogleSheetsConnectorTokenSource.message`.
  - D7 now sends the no-grant create through the API, which matches the spec's "Create is not enabled".
- **Round-2 CR1 (restore on every host): partly resolved.**
  - Resolved: `AddSourceModal` reads brand and values from the store, so `SourcesPage`'s own instance gets them, and
    the close and navigate-away clearing rules are stated.
  - Not resolved: the reopen under StrictMode. See CR1, tested by experiment.
- **HEL-527 adaptation: sound.** Checked at `a9b8a1bff`:
  - `bigquery` is a generic brand, last of 8. It keeps a by-kind form branch and a footer exclusion.
  - Its key goes to `connector_credentials` through `insertWithCredential`, with no `Connector` row, as D3 assumes.
  - It touches no file of groups 1 or 4, nor any create site (`CreateConnectorModal`, `InlineConnectorSetup`,
    `ConnectorSelectField`).
  - Its merge base is `572f9d54a`, so "predates HEL-504" is right. PR #1537 is currently CONFLICTING with main, in
    `ConnectorAuthType.scala`, its spec, and the connectors README. Task 0.3's post-merge check is therefore useful.

**Probe for CR1.** I built D6's two hooks as written, plus `SourcesPage`'s real unmount cleanup and the App/SourcesPage
host split. It ran on the repo's installed React 19.3.1, react-router-dom 7.18.6 and react-redux 9.3.1, in jsdom,
development build, starting at `/home?googleSheets=connected` with saved state. Source:
`/home/matt/Development/helio/.concertino/scratch/HEL-514/skeptic-design-3/probe.cjs`.

| Case | Result |
| --- | --- |
| StrictMode, hooks exactly as designed | second effect run finds nothing saved and goes to `/home`; url `/home`, no modal |
| StrictMode + once-only ref in `useOAuthReturn`, return to `/sources` (run twice, same result) | `setOpen true`, `setOpen false`, then nothing; url `/sources`, **no modal**, `reopen` still set |
| Same, return to `/pipelines` | modal open |
| No StrictMode, return to `/sources` | modal open |
| StrictMode + ref, open state DERIVED from `addSourceReopen` (`probe-derived.cjs`), `/sources` and `/pipelines` | modal open in both |

### Verdict: REFUTE

Two defects in the return flow. Both are local to D6 and its spec; the rest of the design is ready to implement.

### Change Requests (blocking)

1. **D6: the described reopen does not reopen on `/sources` under StrictMode.**
   - **The false claim.** D6 says "Because it re-runs when `addModalOpen` flips, a StrictMode mount/cleanup/mount of
     `SourcesPage` that closes the flag is followed by a reopen."
   - **Why it fails.** `SourcesPage` is an eager route (`AppRoutes.tsx`). The hook's open and the StrictMode cleanup's
     close therefore happen in the same passive-effect flush. React never renders with `addModalOpen` true, so the
     effect's dependencies do not change and it does not run again. The spec scenarios "Reopen survives the Sources
     page's own cleanup" and "Round trip lands where the user was" fail on the dev server the e2e uses.
   - **A second StrictMode hole.** `useOAuthReturn` reads and deletes the saved state in a mount effect. StrictMode
     runs that effect twice with the same location, and the second run takes the "no saved state" path to `/home`.
   - **Required:**
     - (a) Replace the flag-flip mechanism with one that does not depend on seeing the flip. One that passes the probe:
       both redux hosts (`App.tsx` and `SourcesPage`) show the modal when
       `addModalOpen || addSourceReopen matches the current pathname`. No effect opens anything, and the hook only
       clears. Another mechanism is fine if the design explains why it survives a same-flush open and close.
     - (b) State that `useOAuthReturn` consumes the landing once per load. A ref guard works; `OAuthCallbackPage`'s
       `calledRef` is the precedent.
     - (c) Fix the test pointer. `App.strictMode.test.tsx` does not wrap in StrictMode (its own comment says so). The
       support is `renderApp({ strictMode: true })` in `app/test/AppFixtures.tsx`. The test must start at the
       `/home?googleSheets=connected` landing, not at a preloaded `/sources`, or it misses both holes.
     - (d) Remove the `initialBrandId` / `initialValues` props from task 3.4. They contradict D6's "No host passes
       props for it".
2. **D5/D6: "Reconnect" after a created source brings Create back and invites a duplicate.**
   - After a create that answers `fetchError`, the source exists. D5 and the spec forbid a second Create, but also
     offer Connect/Reconnect there.
   - D6's Start always saves `values`, and the return always reopens the form with those values and Create enabled. The
     user who follows the offered action (every revoked-grant user) is shown a filled-in form for a source they
     already have. Clearing `addSourceReopen` "after a create" does not help: the state is saved again by the later
     start call.
   - **Required:** define the return from the created-but-unreadable state, with a spec scenario and a test. For
     example, Start from that state saves only `returnPath` and no form values, so the return goes to the page with the
     outcome notice and no Add source form. Or it saves the created source's id and returns to that source. In either
     case no Create for the same values may be offered.

### Non-blocking notes (the executor can settle these)

- `RestApiConfigBody` already has `parameters?: Record<string, string>` (`dataSourceServiceCreate.ts`). D5, task 5.2
  and my predecessor's round-2 note are wrong that it must be added.
- "The form's entered values" should include the source name and the selected connector id, or the user has to redo
  both after the grant.
- `returnPath` is compared by pathname. If a saved route redirects, the pathname never matches and the reopen stays
  pending until it is stale; the 15-minute check covers it.
- The ticket names the MCP parameter `spreadsheetId`; the design uses `spreadsheet` (id or URL). Either is workable;
  say so in the PR, since the ticket text differs.
- The `google-sheets-source-ui` requirement says "with a curated message" while D5 and the scenario say the server's
  `fetchError` text as-is. The server text is the curated one; align the wording.
- After HEL-527 lands, `sourcesSlice.ts` is 331 lines and `useAddSourceModalHandlers.ts` is above its present 329.
  Keep the new state small.
