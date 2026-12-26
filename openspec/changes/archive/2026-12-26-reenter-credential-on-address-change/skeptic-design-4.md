## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at `8b9ab6d589f43f4c0871682536d127fe656dc8e0` plus the uncommitted plan changes: D8, tasks 3.3 and 3.4, the proposal, and the
deltas `specs/connectors/pending-connector-handoff` and `specs/connectors/connector-completion-token`.

### What I verified (with evidence)
- **Earlier reports**: `prior-reports.sh ... skeptic-design` printed `READY count=3`; I read all three in full.
- **`connector-completion-token` delta**: I compared the `MODIFIED` block with the live requirement using `diff`. Only the "a valid token
  returns only ..." lines differ; the requirement text and every other scenario are kept. It no longer contradicts the handoff delta.
- **`pending-connector-handoff`**: the live requirement "A pending Connector does not disclose configuration in progress" allows the
  non-secret identity, and the base URL is part of it. No contradiction. No other main spec limits what the lookup returns.
- **D8 against the code**: `ConnectorCompletionService.resolveValidToken` already loads the Connector for a valid token, so `destination`
  needs no query and touches no refusal path. `ConnectorCompletionPage` reads the lookup once before the form, so the line is there before the submit.
- **D8 against D2, as implemented**: `ConnectorAddressWrites.patch` refuses a move when the locked row has no credential, before it looks
  at the kind or the caller. An address that does not parse also counts as a move. What the page showed is still true at the submit.
- **`SecretDestination`**: `describe` already leaves out user info, path, query and a default port, and prints IPv6 in brackets (its unit
  spec covers these). One `Option[String]` method under it is a small change.
- **Tasks 3.3**: the exact key-set test, the two texts that say "ONLY", the schema (`additionalProperties: false`, so it must change) and the
  missing API reference entry all exist as named.
- **Task 3.4**: matches change request 2 and the first suggestion of `evaluation-1.md`.
- **D1 to D7**: `git diff` shows only the removed non-goal and the pending row of D7. The findings of rounds 2 and 3 still apply.
- `openspec validate reenter-credential-on-address-change --strict`: valid.

### Stated selection criterion
"Refused, because clearing would leave sources failing later with no visible cause." (D2); "This change takes the same shape for every
Connector, so the two merge easily." (Context); for D8: "The person who completes a pending Connector should see where the credential goes."

### Prior change requests
- skeptic-design-1.md #1: "**The spec delta leaves the main spec contradicting itself.** `specs/connectors/connector-management/spec.md`
  only adds requirements, but two live ones in `openspec/specs/connectors/connector-management/spec.md` say the opposite: [...] Add both as
  `MODIFIED` requirements (whole text, narrowed to the new rule)."
  - "Connector CRUD lifecycle": RESOLVED (`MODIFIED`; "a base URL change that keeps the origin").
  - "Changing the auth kind retires a secret the new kind does not use": RESOLVED (`MODIFIED`; "sends no config and keeps the base URL's origin").
- skeptic-design-1.md #2: "**Precedence is undefined where the rules overlap.** Give one order in D2/D5 and make the spec requirements agree"
  - "*Pending and resulting config `none`*": RESOLVED (D2 rule 2 before 3; the spec says it comes first).
  - "*Token, resulting config `none`, non-empty credential bound, another origin*": RESOLVED (D2 rule 3 before 5; D5).
  - "`proposal.md` says a pending Connector keeps its origin "while its completion link is live"": RESOLVED (proposal: "A pending Connector cannot move to another origin").
- skeptic-design-1.md #3: "**D3: the check of the locked row must also cover a `PUT` without `baseUrl`.**": RESOLVED (D3 "With or without `baseUrl`"; its scenario; `rotate` compares `expectedBaseUrl` every time).
- skeptic-design-1.md #4: "**D6: use the form's existing `canRotate`, not the list `bearer`, `api_key`.**": RESOLVED (D6 "When it asks"; UI scenario "A Connector with no stated auth kind asks too").
- skeptic-design-1.md #5: "**D6: send only what changed.**": RESOLVED (D6 "What Save sends"; UI scenario "A rename sends only the name").
- skeptic-design-1.md #6: "**D7: add the SQL source's `tlsMode`.**": RESOLVED (own row in D7 with the reason).
- skeptic-design-2.md: CONFIRM, no change requests.
- skeptic-design-3.md #1: "**Add a delta for `connectors/connector-completion-token`.** Add `specs/connectors/connector-completion-token/spec.md`
  with the requirement "A completion token reaches the backend only in request bodies" as `MODIFIED` (whole text, all scenarios). [...] let a
  valid token also return the origin of the Connector's base URL when it parses, and keep the limit: never credential material, default
  headers, user info, path or query."
  RESOLVED (delta present, whole text by `diff`, limit kept; the "when it parses" part is in the handoff delta, which agrees).
- skeptic-design-3.md #2: "**Task 3.3: name the guard and the texts that change with it.**"
  - "`ConnectorCompletionLookupApiSpec`'s exact key set [...] must stay an exact set, and its base URL should carry user info, a path and a query": RESOLVED (task 3.3).
  - "Two texts say the response is the auth shape "ONLY" and must follow": RESOLVED (task 3.3 names both).
  - "`.claude/skills/helio-api-contract/SKILL.md` has no entry for the lookup [...] put this in 3.3": RESOLVED (task 3.3).
- skeptic-design-3.md #3: "**`proposal.md` does not know the addition.** Add it to "What Changes", list `connectors/pending-connector-handoff` and
  `connectors/connector-completion-token` under "Modified Capabilities", and correct "Impact""
  - "What Changes": RESOLVED (last bullet).
  - "Modified Capabilities": RESOLVED (both listed).
  - "Impact": RESOLVED (names the lookup response, its schema and the completion page).

### Criterion drift
Unchanged since round 3. D8's supporting reason moved from the owner's list to the person who is asked for the credential, as round 3
suggested: `refinement`.

### Verdict: CONFIRM

### Non-blocking notes
- Change request 1 of `evaluation-1.md` (two example host names in `SecretDestinationSpec`) has no task. Do it in the same pass as 3.3 and 3.4.
- "Absent when the stored address does not parse" has no scenario. Add a short test for it on the server and one on the page.
- Task 3.4 changes only layout and accessible wiring; look at the pending message and the two-line hint at 390 px in both themes afterwards.
