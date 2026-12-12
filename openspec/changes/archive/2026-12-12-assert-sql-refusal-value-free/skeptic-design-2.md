## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD b5380d7c1e177f0e8a0b8c5244a04ef13feb00ea. The change dir is untracked and there is no code diff yet.

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ... branch=task/sql-refusal-value-free-test/HEL-2090`.
- **Round-1 CR1 (HTTP coverage contradiction): resolved.**
  - proposal.md, design.md D3 and tasks.md 1.3 now all say the same thing: both refusal kinds at the wired layer.
    - (a) host refusal: the host is not typed.
    - (b) TLS refusal: the `sqlUrl` is typed, `tlsMode: "insecure"`, no consent.
  - Each case asserts `422`, zero SQL accepts, and a full `{kind, message}` body that omits the values. Case (b) also checks
    that the host is absent.
  - The `refine(...)` helper gaining patch-set and message parameters is now explicit (D3, 1.3). The helper does hardcode
    the REST `create` and the message today (`RefinementWiredHostGateSpec.scala:77-82`).
  - Both wired cases are feasible:
    - The wired `Canned` transport repeats its last text (`:47`), so the repair round returns the same refused set and the
      request ends in a `422`.
    - The error body is `AuthoringErrorResponse(kind, message)` (`DashboardAuthoringProtocol.scala:51`), built from
      `UnprocessableEntity(errText2)` (`RefinementService.scala:189`). There is no patch-set echo that could make a
      correct-code assertion red.
    - In case (b) the typed message holds `fx.sqlUrl` = `postgresql://refine-fixture.test:<port>/app`
      (`RefinementEgressFixture.scala:61`). It does not contain "insecure", so consent stays false.
- **Round-1 CR2 (mutation placement and prediction): resolved.**
  - D4 now puts M1-M4 in the `InlineFetchRoots.Sql(c)` branch of `refusal` (`RefinementPatchSetGate.scala:52-54`), and
    `hostMessage` is left untouched.
  - The snippets compile: `c` is `SqlSourceConfigPayload`, whose `database: String` and `user: String` are at
    `SourceConfigPayloads.scala:15-16`.
  - Each mutation names its evidence file.
  - The predicted red sets are correct. M1/M2 turn the host case red in the unit, service and wired specs. M3/M4 turn the
    TLS case red at all three layers.
  - "Every other test stays green" holds:
    - In the unit spec, the only other `sql(...)` use is the listing test at line 50, which reads no message.
    - The service controls (typed host, and consent) are admitted, so they produce no message.
- **The message does not leak today**: `hostMessage` and `tlsMessage` (`RefinementPatchSetGate.scala:57-65`) read only
  `located.location` and `HostKey.display`. Red evidence by mutation is therefore the right approach, and D4 still
  handles the case where a check turns out to be already red.
- **Fixture values**: the current `"app"`/`"ro"` (unit `:28`, service `:53`) can't support an absence check. D1's
  distinctive lower-case alphanumeric constants fix that.
  - The TLS host-absence check against port 5432 at the unit layer is safe: the only digit in the TLS message is the `0`
    of `[0]`.
  - The fixture's ephemeral port is >= 1024, so the same holds at the service and wired layers.
- **Spec delta**: `openspec validate assert-sql-refusal-value-free --strict` prints "valid". The modified requirement
  keeps both existing scenarios and adds a SQL scenario. Every clause of that scenario is covered by tasks 1.1-1.3:
  - the refusal text;
  - the 422 body;
  - database, user and password;
  - no host on the TLS refusal.
- **AC trace**:
  - AC1 (database and user are absent) is covered by tasks 1.1-1.3.
  - AC2 (a mutation adding either one turns the test red) is covered by task 1.4, with a prediction to check against.
- **Placeholders**: none. There are no TODOs or deferred decisions. Each spec file stays under 400 lines: they are
  currently 140, 196 and 114.

### Verdict: CONFIRM

### Non-blocking notes

- The wired zero-accept assertions have no admitted control inside the wired spec. The design says so and relies on the
  service spec's pairing, which is acceptable. The executor should keep the promised comment in the test.
- In the wired SQL cases, give the seeded roots the same distinctive constants as the other layers. Task 1.3 implies
  this but doesn't say it.
- No servers were started at this gate.
