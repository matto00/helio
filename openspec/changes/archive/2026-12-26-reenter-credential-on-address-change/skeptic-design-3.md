## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at `8b9ab6d589f43f4c0871682536d127fe656dc8e0` plus the uncommitted addition: D8, tasks 3.3 and 3.4, and the delta
`specs/connectors/pending-connector-handoff/spec.md`.

D8 itself is sound, small and in the right place. The artifacts around it are not complete: one main spec requirement would say the
opposite after the archive, and the proposal does not mention the addition. Text corrections only; no new design is needed.

### What I verified (with evidence)
- **Earlier reports**: `prior-reports.sh ... skeptic-design` printed `READY count=2`; I read both in full.
- **D8 against `connector-completion-token`: contradiction.** Requirement "A completion token reaches the backend only in request bodies",
  scenario "The auth-shape lookup takes the token from the body" (main spec, line 190): "a valid token returns only the auth type, API-key
  name and API-key placement". No delta changes it. See request 1.
- **D8 against `pending-connector-handoff`: agrees.** "limited to its own non-secret identity and its pending status" still holds: the first
  requirement of that spec lists the base URL as part of the non-secret identity, and D8 returns only its origin.
- **Refusal rules: agree.** `resolveValidToken` already loads the Connector for a valid token, so `destination` needs no extra query and no
  step on a refusal path. Unknown, expired, consumed, superseded, completed and other-owner cases still end in the one `RefusalError`.
- **Tests that guard the lookup**: `ConnectorCompletionLookupApiSpec` ("return exactly the auth shape for a live token ...") compares the
  body's keys with an exact set of three, so it turns red when D8 is implemented. The test for one identical refusal is unaffected.
  `PublicRouteOwnerIdLeakApiSpec` drives the lookup and checks for the owner id, which D8 does not return. See request 2.
- **D8 against D2: agrees.** Rule 2 keeps the origin while pending, for every caller; `repointPendingCredential` needs
  `credential_id IS NULL`. A path edit while pending does not change what the page shows.
- **Field and place**: the lookup is the only thing the page reads before the submit, and its response type is narrow on purpose. A
  printable origin is less than the base URL, and it comes from the server's parser, the one requests use. `destination` stays right when
  the secret goes to a token URL (HEL-595), which `baseUrl` or `host` would not.
- **HEL-595** (`819cdff4c`): adds `tokenUrl` and `clientId` to the same response type and its own sentence to the same page, as D8 says.
- **Size**: one optional response field, one line on the page, no migration, no query.
- **Tasks 3.4**: matches change request 2 and the first suggestion of `evaluation-1.md`. Clear and small.
- **D1 to D7**: the diff of `design.md` changes only one non-goal and one row of D7. The round 2 findings still apply.
- `openspec validate reenter-credential-on-address-change --strict`: valid. It does not detect request 1.

### Stated selection criterion
"Refused, because clearing would leave sources failing later with no visible cause." (D2); "This change takes the same shape for every
Connector, so the two merge easily." (Context); for D8: "The person who completes a pending Connector should see where the credential goes."

### Prior change requests
- skeptic-design-1.md #1: "**The spec delta leaves the main spec contradicting itself.** `specs/connectors/connector-management/spec.md`
  only adds requirements, but two live ones in `openspec/specs/connectors/connector-management/spec.md` say the opposite: [...] Add both as
  `MODIFIED` requirements (whole text, narrowed to the new rule)."
  - "Connector CRUD lifecycle": RESOLVED (`MODIFIED` in the delta).
  - "Changing the auth kind retires a secret the new kind does not use": RESOLVED (`MODIFIED` in the delta).
  - Request 1 below is the same kind of missing delta in another spec, new with D8.
- skeptic-design-1.md #2: "**Precedence is undefined where the rules overlap.** Give one order in D2/D5 and make the spec requirements agree"
  - "*Pending and resulting config `none`*": RESOLVED (D2 rule 2 before 3).
  - "*Token, resulting config `none`, non-empty credential bound, another origin*": RESOLVED (D2 rule 3 before 5; D5).
  - "`proposal.md` says a pending Connector keeps its origin "while its completion link is live"": RESOLVED (proposal: "A pending Connector cannot move to another origin").
- skeptic-design-1.md #3: "**D3: the check of the locked row must also cover a `PUT` without `baseUrl`.**": RESOLVED (D3 "With or without `baseUrl`"; its scenario; task 2.5).
- skeptic-design-1.md #4: "**D6: use the form's existing `canRotate`, not the list `bearer`, `api_key`.**": RESOLVED (D6 "When it asks"; UI scenario "A Connector with no stated auth kind asks too").
- skeptic-design-1.md #5: "**D6: send only what changed.**": RESOLVED (D6 "What Save sends"; UI scenario "A rename sends only the name").
- skeptic-design-1.md #6: "**D7: add the SQL source's `tlsMode`.**": RESOLVED (own row in D7 with the reason).
- skeptic-design-2.md: CONFIRM, no change requests.

### Criterion drift
Unchanged for D1 to D7. D8 adds a reason for its own addition: `refinement`. It replaces no earlier criterion and no earlier argument
depends on the removed non-goal.

### Verdict: REFUTE

### Change Requests
1. **Add a delta for `connectors/connector-completion-token`.** Add `specs/connectors/connector-completion-token/spec.md` with the
   requirement "A completion token reaches the backend only in request bodies" as `MODIFIED` (whole text, all scenarios). In "The
   auth-shape lookup takes the token from the body", let a valid token also return the origin of the Connector's base URL when it parses,
   and keep the limit: never credential material, default headers, user info, path or query. Without it the archived specs say both
   "returns only" three fields and "SHALL return the origin".

2. **Task 3.3: name the guard and the texts that change with it.**
   - `ConnectorCompletionLookupApiSpec`'s exact key set grows by `destination` on purpose. It must stay an exact set, and its base URL
     should carry user info, a path and a query so the test shows that none of them is returned.
   - Two texts say the response is the auth shape "ONLY" and must follow: the `description` in
     `schemas/sources/pending-connector-auth-shape-response.schema.json` and the comment on `PendingConnectorAuthShapeResponse`.
   - `.claude/skills/helio-api-contract/SKILL.md` has no entry for the lookup, and `CLAUDE.md` asks for changed endpoints to be documented
     there. Task 4.2 is already ticked, so put this in 3.3.

3. **`proposal.md` does not know the addition.** Add it to "What Changes", list `connectors/pending-connector-handoff` and
   `connectors/connector-completion-token` under "Modified Capabilities", and correct "Impact" (it names only the edit form for the
   frontend; add the completion page, the lookup response and its schema).

### Non-blocking notes
- `describe` returns a fixed phrase for an address that does not parse, while D8 wants the field absent. Give `SecretDestination` one method
  that returns an `Option[String]` and let `describe` use it; do not compare with the phrase.
- D8's reason "is already in the owner's list" is about the owner, but the lookup also answers a person who is not signed in. The better
  reason is that this person is asked for the credential and needs to know where it goes.
- With HEL-595 merged, its sentence and the new line would show the same origin twice for its auth type. Say in D8 that the second merger
  keeps one sentence.
- A long host name must wrap at 390 px inside the 400 px card; HEL-595 added a wrap class to the same subtitle for this. Tie the line to the
  input with `aria-describedby`, as task 3.4 does in the edit form.
- `neighbours.md` still has the older text for the pending row; update it with 3.3.
