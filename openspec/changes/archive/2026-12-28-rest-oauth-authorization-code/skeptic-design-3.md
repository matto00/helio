## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: the uncommitted artifacts of this change on HEAD `6240aa146ab286a43be3b70954845f6253cf0d4c`. `prior-reports.sh` answered `READY count=2`; I read both reports in full.
No server or test ran. `openspec validate rest-oauth-authorization-code --strict` says the change is valid.

### What I verified (with evidence)

- **D6's five cases, walked through against the code they will sit in** (`RestSignIn.scala`, `RestSignedReads.scala`, `TwitchTokenProvider.scala`):
  - Two reads refused together. A takes case 4 and renews. B, before A's store, finds the same generation past `renew_at`: case 3, it joins. B, after A's store, finds another generation: case 2. If both reach case 4's statement, it repeats its own conditions,
    so one write applies and the other read falls into case 2 or 3. Both reads succeed with one renewal.
  - An endpoint that always answers 401. First read: case 4, renewal, then case 1. Two API requests, one renewal. Second read: case 5. One API request, no renewal. This matches the spec scenario.
  - Two sources on one Connector. The bad one leaves the renewed token in place and sets `refused_at`; the good one reads with the stored token and clears it.
  - No refresh token: cases 3 and 4 do not apply, so case 5 sets `refused_at`. This matches "A revoked token that cannot be renewed".
  - `refusal_renewed_at` is on the grant row, so it outlives the renewal it limits, and a new sign-in replaces the row.
- **The seam can carry it.** Today `drop` is fire-and-forget and the repeat depends on `fromCache` alone. Task 3.5 makes the refusal awaited and its answer decisive, which cases 2 to 5 need. `mayRepeat` and `timeLeft` still bound the repeat.
- **Why it matters.** `InProcessExecutionBackend` line 76 loads a run's remote roots with `Future.sequence`, so refusals at the same moment are ordinary.
- **Spec and design agree.** The requirement "A refused token is renewed at most once in ten minutes" now limits only a new renewal and allows a repeat with a stored, due or running one.
- **MODIFIED deltas.** Every modified requirement's title exists word for word in its standing spec, and a comparison of scenario headings shows none dropped and two added.
- **Migration.** V175 is the last on `origin/main`; V177 is free and V176 is kept for another ticket.
- **Deploy files.** `cd-backend.yml` uses `--update-env-vars` and `infra/deploy-backend.sh` uses `--set-env-vars`, as D2 says. Neither has `HELIO_API_URL` yet, and task 3.1 adds it to both.
- **After signing in again.** `LoginPage` builds its return address with the query string, so task 4.3's "its text still shows" can be met with what exists.
- **Acceptance criteria.** Each one has a decision, a spec scenario and a test task: consent, read and renewal (D4 to D6; 6.3), "sign in again" in runs (D7; 6.6), secrets and address changes (D8; 6.5, 6.7), https and the guarded client (D1, D5; 6.1), local fakes only (C3).

### Stated selection criterion
"What is really the same is shared" (design.md, Context), with, for the lease: "In Twitch it is interleaved with hourly validation and keyed by user; pulling it apart would rewrite Twitch, which this ticket excludes". For the new setting (D2): "A general origin was
chosen over another `..._REDIRECT_URI` because the path then stands in one place, the code, and cannot be mistyped in a deploy file, and the next provider sign-in needs no new setting."

### Prior change requests

- skeptic-design-1.md #1: "**D3 gives two outcomes for one condition.** [...] State how they are told apart [...] Add both cases to task 6.1" — RESOLVED. D3's last bullet reads the row again and gives one outcome per case; two spec scenarios; task 6.2.
- skeptic-design-1.md #2: "**D6 does not say what happens when a freshly renewed token is refused too.**" Its parts:
  - "what counts as `fromCache` for this type (renewed by this read, joined another read's renewal, or read as stored)" — RESOLVED (D6, "401 from the API", second sentence).
  - "that a token refused right after its renewal is kept and only recorded in `refused_at`" — RESOLVED (D6, case 1).
  - "what stops the next read of the same source from renewing again at once" — RESOLVED (D6, case 4's 10 minutes, then case 5).
  - "The spec scenario [...] needs a sibling for 'the renewed token is refused as well', with the number of API and token requests" — RESOLVED (spec scenario of that name).
  - "Add a test with two sources on one Connector." — RESOLVED (task 6.4; spec "Two sources on one Connector").
- skeptic-design-1.md #3: "**A revoked sign-in with no refresh token still shows as signed in, and nothing uses `refusedAt`.** [...] Specify in D10 and the spec what the row and the edit section show when `refusedAt` is set, and what the agent-facing `needsSignIn` says then." — RESOLVED (D10,
  D11, spec "A revoked token that cannot be renewed").
- skeptic-design-1.md #4: "**A reused message is wrong for this type.** [...] Add a text for this type to D7 and to `isMessage`, keep the existing one unchanged for HEL-595, and name the mapping in D5." — RESOLVED (D5's table, D7 "client not allowed", D7's last sentence).
- skeptic-design-1.md #5: "**Standing specs would contradict the change, and no delta is planned for them.**" Its parts:
  - rotation "MUST refuse those two fields with `400`" — RESOLVED (delta in `connectors/connector-management`).
  - "Every other Connector operation a token can use SHALL be unchanged" — RESOLVED: no longer applies, because D8 refuses a token only a move to another origin.
  - `mcp-data-source-tools` and `workspace-context-assembly` entries, `pending` included — RESOLVED (both deltas).
  - `frontend-security-headers` token pages — RESOLVED: no longer applies, because the return address is an API route.
  - "The proposal's 'Modified Capabilities' must list them, and also `rest-api-connector`" — RESOLVED (proposal.md).
- skeptic-design-2.md #1: "**D6: two reads refused at the same time make one of them fail, although the token can be renewed.**" Its parts:
  - "a case between 1 and 2: the refused token is the stored one, and it is already marked expired [...] Nothing is written, and the read repeats by joining that renewal, as any other waiter does" — RESOLVED (D6, case 3).
  - "that the 10-minute limit restricts a new renewal, never a repeat with a token that is newer than the refused one, or about to be. Change the spec sentence to match" — RESOLVED (D6, paragraph after the cases; the spec requirement's first two sentences).
  - "that the three writes [...] each happen in one statement, only where the generation is still the one the read sent" — RESOLVED (same paragraph of D6; it also makes case 4's statement repeat its own conditions).
  - "Add a spec scenario (two reads at once [...])" — RESOLVED ("Two reads refused at the same time", on one instance or two).
  - "Name the case in task 6.4, with B's refusal forced between A's expiry and A's store, and on two token sources as in 6.3." — RESOLVED (task 6.4 says exactly that).

### Criterion drift
Unchanged. All quoted sentences read as in round 2.

### Verdict: CONFIRM

The one open fault is fixed, the fix brings no new contradiction, and nothing else blocks the implementation.

### Non-blocking notes

- D6, a grant that has ended by the time a refusal is reported. If read A's renewal got `invalid_grant`, read B's refusal finds the same generation without a refresh token: case 5, "The API refused this connector's sign-in". If the owner disconnected, there is no row and no case fits. The next read
  gives the right text in both situations. Better: when no usable grant is left, write nothing and answer with the "sign-in lost" or "not signed in" text. One line in 3.5 and one check in 6.4.
- D6, the second attempt. `RestSignInRepeat` reports a refusal of the repeated token too. After case 2 that token was read as stored, so case 4 can expire a token that another read renewed a moment ago in the ordinary way. It costs at most the one renewal in
  10 minutes, but "never expires a token that was just renewed" is then not quite true. Treating a refusal after the repeat as case 1 would make it true.
- D10: when `refused_at` is set and the grant is also gone, say that `ended` wins over `refused`, so that the section names the real cause.
- D10: `signIn` is needed for every entry of `GET /api/connectors`. Read the grants for the whole list in one query.
- The run log has `escalation.raised` and no `escalation.answered` for the owner's three answers. The orchestrator says the driver records them. No verdict here rests on that; the record should exist before delivery.
