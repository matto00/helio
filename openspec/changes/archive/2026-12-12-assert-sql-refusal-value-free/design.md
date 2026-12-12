## Context

`RefinementPatchSetGate` (backend/src/main/scala/com/helio/services/patchsets/RefinementPatchSetGate.scala) builds two
refusal texts for an inline `sql` pipeline-create root: `hostMessage` (root location + `HostKey.display`, i.e.
`host:port`) and `tlsMessage` (root location only). Its only caller is `RefinementService.parseAndValidate`; the text
goes to the model as the repair prompt and, if the repaired set is refused too, becomes the
`ServiceError.UnprocessableEntity` message of the `422`. The patch-set apply route does not run this gate.

Tests today:
- `RefinementPatchSetGateSpec` (unit, 140 lines): `sql(host, port, tls)` fixture with `database: "app"`, `user: "ro"`,
  `password: ""`; the TLS case asserts `include("tlsMode") and not include "db.example.com"`; the verify case asserts
  `include("db.example.com:5432")`.
- `RefinementHostGateSpec` (service, 196 lines): `sqlRoot(tlsMode)` with the same values against
  `RefinementEgressFixture` (fake name `refine-fixture.test`, resolved through the injected resolver seam that HEL-2088
  extended to SQL, no real DNS); asserts the host refusal includes `host:port` and the TLS refusal includes `tlsMode`.
- `RefinementWiredHostGateSpec` (HTTP, 114 lines): REST root only, through the real `ApiRoutes`.

None checks the database, user or password. "app" and "ro" are too short to support an absence check ("ro" occurs in
"root"/"refused"/"from"), so a negative assertion on them would be meaningless or self-defeating.

## Goals / Non-Goals

Goals: prove, at every layer the message reaches, that a refused SQL root's message omits its database, user and
password (and, for the TLS refusal, its host), with mutations that put the database or user in turning the tests red.
Non-goals: the in-app assistant's SQL refusals, post-admission preview error text, any change to the message wording.

## Decisions

D1. Distinctive fixture values. Use constants such as database `hel2090dbqxv`, user `hel2090userkzw`, password
`hel2090pwjrn` (letters/digits only, so they are valid JDBC/URL values and cannot appear by accident in any fixed
message text or host). The host stays the fixture's fake name; the host refusal still asserts `host:port` is present.
For the service-level admitted controls (typed-URL case, consent case) the listener only accepts and closes, so a
non-empty password is harmless; the typed `sqlUrl` keeps whatever database segment it has (`/app`) — user text is not
the message, and the gate keys on host:port only.

D2. One assertion helper per spec (or a tiny shared test object if two specs need it), e.g.
`assertNoSqlValues(message)` checking each value with `should not include`, case-insensitively (lower-case both sides),
so a mutation that interpolates a value in any case is caught.

D3. Coverage matrix (each row: host refusal and TLS refusal):
- unit `RefinementPatchSetGateSpec`: the gate's returned string directly;
- service `RefinementHostGateSpec`: the final `422` message after the repair round (both existing sql cases);
- HTTP `RefinementWiredHostGateSpec`: add two SQL cases driving `POST /api/refinements`: (a) host refusal, an inline
  sql root whose host was not typed; (b) TLS refusal, the root's `sqlUrl` typed in the message but `tlsMode:
  "insecure"` with no consent. Each asserts `422`, zero SQL accepts on the fixture, and that the full response BODY
  (`{kind, message}`, not only the message field) omits the values; (b) also omits the host. The `refine(...)` helper,
  which today hardcodes the REST `create` and the message text, gains patch-set and message parameters (REST case
  passes its current values, so it is unchanged).
The TLS-refusal host-absence check (fake host name and its port) is at all three layers.

D4. Red evidence = mutations, since the message does not leak today (a pure absence assertion is green on correct
code). Each mutation is a temporary edit in the `InlineFetchRoots.Sql(c)` branch of `RefinementPatchSetGate.refusal`
(no plumbing; `hostMessage` itself is shared with REST and stays untouched):
- M1 `mutation-m1-db-into-host.txt`: `...sqlDecision(...).left.toOption.map(hostMessage(located, _)).map(m => s"$m ${c.database}")`
- M2 `mutation-m2-user-into-host.txt`: same, `${c.user}`
- M3 `mutation-m3-db-into-tls.txt`: `Some(s"${tlsMessage(located)} ${c.database}")`
- M4 `mutation-m4-user-into-tls.txt`: same, `${c.user}`
Expected red set per mutation (all three spec files run each time): M1/M2 red in the unit host-refusal case,
the service host case and the wired host case; M3/M4 red in the unit TLS case, the service TLS case and the wired TLS
case. Every other test stays green under each mutation. The evidence is checked against this prediction; a mismatch is
a finding. Save each run's output as `.txt` in the change dir, revert, show green (`green-run.txt`). Commit the red runs
before the final green commit (C12). If any spec is already red on unmutated code, that is a leak: fix it in
`RefinementPatchSetGate` in this PR and record it as a finding.

D5. No production edit expected. Files stay under 400 lines (largest, `RefinementHostGateSpec`, grows by ~15 lines).

## Risks

- A mutation that drops the gate entirely (no refusal) would also make the absence checks vacuously pass; the existing
  refusal and zero-accept assertions stay, so the absence check always runs on a real refusal message.
- The wired spec's SQL control needs the SQL seam already passed (`sqlUrlResolveHost`/`sqlUrlIsBlocked`); no admitted
  control is strictly needed there (the service spec owns the zero-vs-control pairing), but the zero-accept assertion
  must be paired with the service spec's control to be meaningful — noted in the test comment.

## Planner Notes

- Self-approved: adding a SQL case to the wired spec (beyond the ticket's single named test) because the `422` body is
  what the user actually sees; the driver brief asked for every surface that carries the message.
- Self-approved: spec delta names `user`/`password` explicitly and adds a scenario; behaviour is unchanged.
