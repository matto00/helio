## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed: the uncommitted planning artifacts in `openspec/changes/google-sheets-config-ui-mcp/` on HEAD
`5fc21aba1b77fa1039da34d3aae47baf56456c35`; `origin/main` is `a7ba9e3e5` (fetched now). Design text, brief and earlier
reports were treated as claims.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=feature/google-sheets-config-ui-mcp/hel-514`.
- **`openspec validate google-sheets-config-ui-mcp --strict`:** "is valid".
- **Round-4 CR1 (clearing rule versus the read-failure state): resolved.**
  - (a) D6 clears `addSourceReopen` only on modal close or on leaving the route, and says a `fetchError` create does
    not clear it. Task 5.3 says the same. The spec has the scenario "Read failure in a restored form stays visible".
  - (b) The 15-minute expiry applies only to a reopen that never matched its route, in D6 and task 5.3.
  - (c) The test "land with saved values, create answers `fetchError`, modal stays, Close clears" is in D6 and 5.3.
  - Re-run of `skeptic-design-4/probe-create.cjs` (React StrictMode, repo packages): with the state kept, as the new
    rule says, the modal is still shown after the create on `/sources` and on `/pipelines`; with it cleared (the old
    rule) it is gone on both.
- **The new rule fits the code.**
  - Today's `finishCreate` (`useAddSourceModalHandlers.ts`) calls `onCreated` then `onClose`, so "the close that
    follows a successful create" is the existing success path.
  - `SourcesPage` renders its modal outside the list's loading/error gate, so the list refresh in the `fetchError`
    state does not unmount it. The App-level mount has no such gate either.
  - The `/sources` and shell mounts stay mutually exclusive on pathname (`App.tsx:240`, `SourcesPage.tsx:259`).
  - Returning to `/dashboards/:id` is safe: `useRouteFollowsSelection` moves the URL only when it was in step with the
    previous selection, so a deep link from `/home` keeps its path and does not trip "leaves `returnPath`".
- **`useOAuthReturn` placement:** `/home` and every saved route sit under one `AppShell` layout route inside
  `ProtectedRoute` (`AppRoutes.tsx`), so the hook does not run while signed out and its ref survives the navigation.
- **D5 create path:** `createRestSource` takes `parameters`, has an optional `fieldOverrides`, and returns the whole
  envelope, so `fetchError` is reachable.
- **D1 anchors:** `ConnectorEntityService.create` stores the client config plus the server-owned `implicit`; `update`
  carries only `existingImplicit`. `update` already refuses an `oauth2` connector that leaves `oauth2`, so a carried
  `google_sheets` brand cannot end up on a bearer connector.
- **D9 anchor:** the `cd-backend.yml` flags line has no `GOOGLE_SHEETS_REDIRECT_URI`.
- **HEL-527:** PR #1537 is open at `a9b8a1bff`, the SHA the design cites, and currently `CONFLICTING` with main. The
  overlapping files match the Risks section. Task 0.3 covers the merge and re-basing the `connector-brands` delta.
- **Proposal alignment:** the landing URL, the MCP envelope and the `google-sheets-oauth-grant` entry now match design
  and specs. The failed-status `createdSource` notice is settled in D6.
- **Coverage:** every acceptance criterion and each of the six fold-ins maps to a task.

Not probed: the "navigate away clears" behaviour. Task 5.3 requires a test for it.

### Verdict: CONFIRM

No blocking change requests.

### Non-blocking notes (the executor can settle these)

- Read `addSourceReopen` in `AddSourceModal` only when it matches the current pathname, with the same helper the hosts
  use. Otherwise a reopen that never matched its route could pre-fill an ordinary or nested Add source modal for up to
  15 minutes.
- Track "reached, then left `returnPath`" in the shell, not in `SourcesPage`'s unmount cleanup: StrictMode runs that
  cleanup at mount and would clear the reopen at once.
- Compare pathnames only. A search-string change on the same page should not count as leaving.
- `ConnectorSelectField`'s empty-state text says "No REST Connector yet". Take that wording from the brand.
- Task 0.2 lists only `skeptic-design-1.md`. D6's reasons are in `-3.md` and `-4.md`.
