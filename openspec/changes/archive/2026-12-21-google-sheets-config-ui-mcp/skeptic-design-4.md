## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed: the uncommitted planning artifacts in `openspec/changes/google-sheets-config-ui-mcp/` on HEAD
`5fc21aba1b77fa1039da34d3aae47baf56456c35`; `origin/main` is `a7ba9e3e5`. Design text, brief and earlier reports were
treated as claims.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=feature/google-sheets-config-ui-mcp/hel-514`.
- **`openspec validate google-sheets-config-ui-mcp --strict`:** "is valid".
- **Round-3 CR1 (reopen under StrictMode): resolved.**
  - D6 now derives the open state from `addSourceReopen` plus the pathname, in both redux hosts. `SourcesPage`'s
    cleanup (`setAddSourceModalOpen(false)`) cannot reach that state.
  - The landing is consumed once through a ref guard.
  - My run of the derived-open probe under StrictMode shows the modal open after the return, on `/sources` and on
    `/pipelines`.
  - The test pointer is right: `renderApp({ strictMode })` exists in `AppFixtures.tsx` and wraps in `StrictMode`;
    `App.strictMode.test.tsx` does not. Task 5.3 starts at the landing.
- **Round-3 CR2 (duplicate create after Reconnect): resolved.** The saved record has a `createdSource` shape with no
  values, the return opens no form, and there is a spec scenario and a test for it.
- **`onCreated` while the modal stays open (D5's `fetchError` state):** safe in the nested hosts. In
  `CreatePipelineModal` and `AddRootModal` it only sets local state; `onClose` is what unmounts the modal.
- **D1 and D12 anchors:** `ConnectorEntityService.update` carries only `existingImplicit`;
  `GoogleSheetsOAuthRoutes.redirectTo` targets `/?googleSheets=`; only `startRoute` checks `tokenId`. All as the design says.

**New problem in the rewritten D6.** The modal's open state is now `addModalOpen || reopen matches`. After a return,
`addModalOpen` is false, so `addSourceReopen` alone keeps the modal mounted. D6 also says "a create clear[s]
`addSourceReopen`". Probe: the round-3 derived-open probe, extended with that dispatch after the return
(`/home/matt/Development/helio/.concertino/scratch/HEL-514/skeptic-design-4/probe-create.cjs`; React StrictMode, the
repo's installed packages):

| Return route | `addSourceReopen` on a create that answers `fetchError` | Modal still shown |
| --- | --- | --- |
| `/sources` | cleared, as D6 says | **false** |
| `/pipelines` | cleared, as D6 says | **false** |
| `/sources` | kept | true |
| `/pipelines` | kept | true |

### Verdict: REFUTE

One narrow defect: the rule for when `addSourceReopen` is cleared. Everything else is ready to implement.

### Change Requests (blocking)

1. **D6: the clearing rule closes the reopened modal at the moment it must show the read failure.**
   - **Case.** A first-time user clicks Connect, returns, and clicks Create with a wrong tab or range. The backend
     creates the source and answers `fetchError`. By D6's text that create clears `addSourceReopen`, so the modal
     unmounts. The user never sees "Created, but the sheet could not be read yet", the server's text or Reconnect.
   - **Why it blocks.** It contradicts D5 and the spec scenario "Read failure after create". It is on the main
     first-use path, and no test in task 5.3 or D6 covers a `fetchError` create made from the reopened modal, so it
     could ship unseen.
   - **Required:**
     - (a) State that `addSourceReopen` is cleared when the modal closes (user close, or the close after a successful
       create) and when the user leaves the route. A create that answers `fetchError` does not clear it. Correct task
       5.3's "clears it on close/create" to match.
     - (b) State that the 15-minute expiry applies only to a reopen that has not yet matched its route. As written it
       can also close an open form and lose the user's input: `savedAt` is set before the consent, so a user who took
       14 minutes there has one minute left.
     - (c) Add one test: landing with saved values, Create stubbed to answer `fetchError`; the modal stays open with
       the message and Reconnect and no Create; Close then clears the state.

### Non-blocking notes (the executor can settle these)

- The `google-sheets-source-ui` text "ignored after 15 minutes" is fine once (b) is stated in the design.
- If the user switches to another tile and back in the reopened modal, the Sheets form remounts and would re-read the
  saved values from the store. Decide whether that is wanted; either is acceptable.
- `proposal.md` still says the landing is `/?googleSheets=<status>`, that the MCP tool returns "the companion
  DataType", and omits `google-sheets-oauth-grant` from Modified Capabilities. Design and specs are right; align it.
- The `createdSource` notice text assumes success. For a failure status, show that status's curated message instead.
