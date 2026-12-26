## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed at `9f6212fd846430ad3ba8d7887f6e9fa39b4fb32a` against base `92dcc42bf` (resolved live).

### What I verified (with evidence)

**Acceptance criteria**
- **A move needs the credential again, or removes it; a path change keeps it.** Met. `ConnectorAddressWrites.patch` and `.rotate` decide on the
  row locked `FOR UPDATE`; address and credential are written in one transaction.
- **Clear message; the form asks.** Met in the running app, for the move, "Replace credential" and the completion page.
- **Access tokens.** Decided (D5) and met: every move of a Connector with a stored credential is `403` with a real token.
- **Neighbours.** `neighbours.md` read against the code: every reader of a stored credential and every writer of a Connector row is in it.
- **Red first, and the stored credential only goes to its address.** `ConnectorAddressRealReadSpec` compares the header each of two local
  servers received. Red runs fail 22, 2, 1, 5 (backend) and 12, 3, 9, 2 (jest) tests; the eight mutation runs fail 4, 2, 2, 1, 2, 2, 1 and 5.
- **Existing Connectors keep working, no migration.** Met.

**D1 to D8 against the code:** all match, D3 with the order of its answers.

**Round 2's change request is done.** A replacement that names no address is `400` and writes nothing, in a session and with a token.

**The driver's question: edits in sequence.** I did not pick sequences by hand. A script applied every edit a token can make to every state it
can reach, from five kinds of Connector, until no new state appeared, and then ran 15 owner actions from each state: a fresh page, an
earlier page, a page from before the change, a script, and a completion link.
- 167 states, 4008 edits, 2505 owner actions, 483 of which bound a credential. **None was bound at an origin the request had not named, and no stored
  credential was ever on a row with another origin than its own.** A row put into that state by hand is reported, so the check can fail.
- 120 overlaps of a replacement and a move: always one of the two, never a mix.
- The shipped page at 1280 and 390 px, light and dark: a fresh page names the stored address before the credential is typed; an earlier one gets
  `409`, says the address changed, names it and keeps what was typed. The only console messages are the refused requests.
- Two small qualifications are the first two notes below.

**Is "Edits in sequence" in `design.md` complete?** The rule is: it covers every state reached. The table is not a full list; see note 3.

**UI.** Shared components and tokens, both themes sound, consistent with the Add form.

**Tests.** Full backend suite (run by the orchestrator on this commit): legs 0 to 3 passed, 12947 tests, 0 failed. **Leg 4 was still running and is
not part of this verdict; it must be green before the merge.** I ran `features/connectors` jest (149 passed) and the type check (clean).

**Draft PR text.** Accurate and neutral; it has no claude.ai link. Two sentences could be more exact (note 4).

The backend ran from the compiled classes with `java`, on the lane database. Both servers are stopped and my test users are deleted by id.

### Verdict: CONFIRM

### Non-blocking notes
1. **Unusual address spellings**: the dialog's sentence and the server can write such an address differently; a small follow-up for the form.
2. **A completion page that was open before the release** shows no address. Its submit can only go to the address the link was made for. D3
   accepts this and I agree.
3. **Rows to add to the table in D3**, all covered by the rule: a token replaces the credential itself; a pending Connector is completed and then
   edited (the first link is refused afterwards); another pending Connector is made and its own link used (the page names its address); name,
   headers, path and key placement (no effect on the address).
4. **PR text.** `PATCH`: add that an edit which also changes the kind to one without a credential is accepted and removes the credential, for a
   token too. "Scripts that replace a credential must send `expectedBaseUrl`": `baseUrl` alone is accepted as well. Fill in `@@RUNS@@`.
5. In "Replace credential" the message sits directly under the hint with no gap (older than this change).
