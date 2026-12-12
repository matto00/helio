## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD b5380d7c1e177f0e8a0b8c5244a04ef13feb00ea (change dir untracked, no code diff yet).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ... branch=task/sql-refusal-value-free-test/HEL-2090`.
- **One producer of the message**: `RefinementPatchSetGate.scala` builds `hostMessage` (location + `HostKey.display`) and
  `tlsMessage` (location only). `InlineFetchRoots.Located.location` is `edits[i].roots[j]:`; `HostKey.display` is
  `host:port`. Neither reads `database`, `user` or `password`, so the message does not leak today. The design's
  "green on unmutated code, red evidence by mutation" approach is correct.
- **One caller**: `grep RefinementPatchSetGate backend/src` finds only `RefinementService.scala:140` in main code.
  `service.refine` is called only from `RefinementRoutes.scala:70`. The patch-set apply route does not run the gate, so
  that non-goal is correct. The assistant's `AssistantConnectionGate.refuse` text is a separate message and correctly
  out of scope.
- **Where the message ends up**: on the repair round it is sent to the model (`RefinementPrompt.repairMessage`). If the
  repaired set is refused too, it becomes `ServiceError.UnprocessableEntity(errText2)` with kind `InvalidProposal`.
  `RefinementRoutes.completeRefinement` turns that into `AuthoringErrorResponse(kind, message)`. A failure is never
  persisted: `persistNew`/`persistContinuation` run only on `Right`. So the full-body HTTP assertion in D3 is sound
  (the body is `{kind, message}` and has no patch-set echo that would make it red on correct code).
- **Fixture claims**: `"ro"` occurs inside "roots"/"from"/"refused", so the current values can't support an absence
  check. That is true, and the distinctive constants in D1 fix it. `RefinementEgressFixture`'s SQL listener only
  accepts and closes, so a non-empty password or a different database does not affect the admitted controls. It uses
  the fake name `refine-fixture.test` through the injected resolver (HEL-2088), so no real DNS is involved. The TLS
  host-absence check on the fixture port is safe: the port is >= 1024, and the only digit in the TLS message is the
  `0` of `[0]`.
- **Spec delta**: the MODIFIED header matches `openspec/specs/conversational-refinement/spec.md:136` exactly. Both
  existing scenarios are kept and one is added. Behaviour is unchanged; the delta only makes "credential or database
  name" concrete for SQL and adds the test contract. That is a legitimate clarification, not a reason for
  `skip_specs`. `openspec validate assert-sql-refusal-value-free --strict` prints "valid".
- **ACs covered**: absence of the database and user is asserted by tasks 1.1-1.3. The "a mutation turns it red" check
  is task 1.4.

### Verdict: REFUTE

The plan is close. Two inconsistencies would leave the executor, and later the evaluator reading the mutation
evidence, guessing.

### Change Requests

1. **Resolve the HTTP-layer coverage contradiction.**
   - proposal.md says "for both refusal kinds (host not admitted, TLS consent missing) and at every layer ... and the
     wired `POST /api/refinements` response body".
   - design.md D3 opens with "each row: host refusal and TLS refusal", but its HTTP row adds only "one SQL case ...
     whose host was not typed".
   - tasks.md 1.3 covers the untyped host only.

   Pick one and make all three artifacts agree. Either:
   - add a TLS-refusal SQL case to `RefinementWiredHostGateSpec` (host typed in the message, `tlsMode: "insecure"`,
     no consent, `422`, zero accepts, body omits the values and the host); or
   - state explicitly that the HTTP layer covers the host refusal only, and why: both refusals use the same
     `{kind, message}` envelope, so one case proves the envelope.

   Also note that the wired spec's `refine(...)` helper hardcodes the REST `create`. Task 1.3 should say that the
   helper gets a patch-set (and, for TLS, message) parameter.

2. **State the expected red set per mutation in D4 / task 1.4**, so the evidence can be checked against a
   prediction. For example:
   - database or user into `hostMessage` (SQL branch): red in unit, service and wired;
   - database or user into `tlsMessage`: red in unit and service, and red in wired only if CR1 adds the TLS case,
     otherwise expected green.

   Also say where the mutation goes. `hostMessage` is shared with REST roots, so the simplest mutation that does not
   need extra plumbing is to append `c.database`/`c.user` in the `InlineFetchRoots.Sql(c)` branch of `refusal`
   (`.map(m => s"$m ${c.user}")`). That replaces D4's "thread the config into hostMessage".

### Non-blocking notes

- Name the run-evidence files per mutation (e.g. `mutation-m1-db-into-host.txt`) so 1.4 is easy to audit.
- D2's case-insensitive comparison is fine. The distinctive constants are all lower-case already.
- No servers were started at this gate.
