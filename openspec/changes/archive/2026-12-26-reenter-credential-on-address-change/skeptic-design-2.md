## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`; the change directory is uncommitted at that commit.

### What I verified (with evidence)
- **Earlier reports**: `prior-reports.sh ... skeptic-design` printed `READY count=1`; I read `skeptic-design-1.md` in full.
- **Today's behaviour**: `ConnectorEntityService.updateChecked` calls `ConnectorRepository.update` (no lock, all three columns written from the row
  read earlier, `credential_id` untouched) unless a sent config names `none` or `oauth2`. As the design says.
- **Writers of an existing Connector row**: only `ConnectorRepository.update`, `updateRetiringCredential` (`ConnectorCredentialRetirement`),
  `rotateCredential` and `repointPendingCredential`. `git grep` for the table mapping finds no other user. D2 to D4 cover the first
  three; the fourth filters on `credential_id IS NULL`, so it serialises with a locked `PATCH`, and rule 2 keeps the address either way.
- **Reads**: `RestConnectorResolver` takes the base URL and the credential id from one row, then looks that credential up. After a move
  the old credential row is gone, so an overlapping read uses the old pair or fails. D4's claim holds.
- **Rule order (D2)**: the six rows are exhaustive and ordered. I walked: pending with `none`; token with `none`; a secret held under
  `none`, a missing or an unknown `authType`; an empty credential under `bearer`; an unparseable stored address; unchanged text. Each has
  one answer, and the spec requirements give the same one.
- **Rotation (D3)**: today `rotateCredential` already locks the row, so the base URL comparison and `409` fit in the same transaction.
  Pending and `oauth2` are refused before that, as today.
- **Personal access token (D5)**: `AuthDirectives` sets `tokenId` for a token and clears it for a session, and other routes already
  refuse on `tokenId.isDefined`. The affected callers are named.
- **Edit form (D6)**: checked against `EditConnectorModal.tsx`, `RotateCredentialModal.tsx` and `connectorsSlice.ts`. States covered:
  credentialed, missing or unknown `authType`, `none`, `oauth2`, pending, form opened before a move, failed second request, server
  refuses what the form did not recognise. The slice replaces the stored item after each request, so the second Save works as described.
- **Neighbour table (D7)**: `SourceConfigEditService.CreateOnly` holds `connectorId`, `url`, `auth`, `dialect`, `host`, `port`,
  `database`, `user`, `password`; S3, GCS, BigQuery and webhook configs are refused in `patch`; `RestRequestComposer.joinUrl` always puts
  a `/` between base and endpoint; `RestPagedFetch` compares origins on page one and later pages; `SqlTls.properties` matches the
  `tlsMode` row. The other rows were checked in round 1 at the same commit, and task 4.1 confirms each again.
- **HEL-595**: `SecretDestination.sameOrigin` in that worktree is as D1 describes, and its form reads the stored row with the same
  `useAppSelector` lookup D6 names.
- **Spec deltas**: I compared each `MODIFIED` block with the live requirement. Only the intended sentences differ; no scenario was lost.
  The live egress, atomic rotation, Google Sheets and pending requirements do not contradict the new ones. `openspec validate --strict`: valid.
- **Size**: no migration, one new write file, one small shared object, one frontend helper. It stays small.

### Stated selection criterion
"Refused, because clearing would leave sources failing later with no visible cause." (D2); "This change takes the same shape for every
Connector, so the two merge easily." (Context)

### Prior change requests
- skeptic-design-1.md #1: "**The spec delta leaves the main spec contradicting itself.** `specs/connectors/connector-management/spec.md`
  only adds requirements, but two live ones in `openspec/specs/connectors/connector-management/spec.md` say the opposite: [...] Add both as
  `MODIFIED` requirements (whole text, narrowed to the new rule)."
  - "Connector CRUD lifecycle", scenario "Update non-secret fields": RESOLVED (`MODIFIED`, whole text; now "a base URL change that keeps the origin").
  - "Changing the auth kind retires a secret the new kind does not use": RESOLVED (`MODIFIED`, whole text; now "sends no config and keeps the base URL's origin", with a pointer to the new requirement).
- skeptic-design-1.md #2: "**Precedence is undefined where the rules overlap.** Give one order in D2/D5 and make the spec requirements agree"
  - "*Pending and resulting config `none`* [...] The pending rule must win": RESOLVED (D2 rule 2 before rule 3; spec "This comes before the other rules about a move").
  - "*Token, resulting config `none`, non-empty credential bound, another origin* [...] Pick one.": RESOLVED (accepted: D2 rule 3 before rule 5; D5; spec "whoever asks" and the exception in the session requirement).
  - "`proposal.md` says a pending Connector keeps its origin "while its completion link is live"; D2 and the spec say while pending. Use the latter.": RESOLVED (proposal: "A pending Connector cannot move to another origin").
- skeptic-design-1.md #3: "**D3: the check of the locked row must also cover a `PUT` without `baseUrl`.** [...] State that the locked base URL is compared with the one the request read in both cases (`409` otherwise), and add that case to task 2.5."
  RESOLVED (D3 "With or without `baseUrl`"; spec scenario "A credential-only rotation that overlaps a move"; task 2.5).
- skeptic-design-1.md #4: "**D6: use the form's existing `canRotate`, not the list `bearer`, `api_key`.** [...] Correct D6 and add a frontend test for a Connector with no `authType`."
  RESOLVED (D6 "When it asks"; UI spec scenario "A Connector with no stated auth kind asks too"; task 3.1).
- skeptic-design-1.md #5: "**D6: send only what changed.** [...] Send `baseUrl` (and `name`) only when it differs from the value the form opened with, and test it."
  RESOLVED (D6 "What Save sends"; UI spec scenario "A rename sends only the name"; task 3.1).
- skeptic-design-1.md #6: "**D7: add the SQL source's `tlsMode`.** [...] Either treat it, or record why nothing is needed"
  RESOLVED (own row in D7 with the reason; `SqlTls.properties` and the source's `CreateOnly` set support it).

### Criterion drift
Unchanged: both sentences recorded in round 1 are still the ones given.

### Verdict: CONFIRM

### Non-blocking notes
- The UI spec requirement covers a pending Connector and a move only the server recognises, but has no scenario for either. Task 1.3
  derives tests from scenarios, so add two scenarios, or name both tests in task 3.1.
- D3 with D5: the check for a bound non-empty credential on a token's `PUT` belongs on the locked row, like the rest. The text implies it; state it in the code.
- Rule 3 now also runs for a move that sends no config. The retirement code encrypts the empty replacement before it knows whether one
  is needed; build it only when a non-empty credential is bound, so a plain edit or a no-auth move never depends on the encryption key.
- The `tlsMode` row's last sentence (a token question for a follow-up) reads better in the follow-up itself than in a committed file.
- `describe` should print an IPv6 host in brackets and leave out any user info part.
