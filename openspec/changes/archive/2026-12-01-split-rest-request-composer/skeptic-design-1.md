## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 3f571fff1abbd2b7f1e2917478dea643800e81c5 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/split-rest-request-composer/HEL-1903`.
- **Driver size and block lines** (`wc -l`, `cat -n` of `RestApiConnectorDriver.scala`): 626 lines. joinUrl 102-110, composeRequest..injectAuthQueryParam 153-276, toRows/toRowsEither 291-332, issuer 334-419, buildEphemeralRequest 552-573 (comments start at 552/556). Design's line map is correct.
- **Q1 sizing estimate**: composition = 124 (153-276) + 22 (552-573) + joinUrl body (~6 net, after the D2 one-line delegate) + 2 blank lines 277-278 = ~154 removed -> ~472. The planner's "~475" is right; composition alone cannot meet "both files within the line guide". Moving the issuer (334-419 = 86 lines, plus ~2 lines for `private val issuer = new RestRequestIssuer(...)`) lands at ~388, so D5 (toRowsEither) is very likely unneeded. The issuer is the right second move: it is a coherent unit (guard + pinned pool + status branch + body read), already narrowly coupled (needs only resolveHost/isBlocked/system), and RestPagedFetch already consumes it as a function value. Moving toRowsEither first would have been the weaker choice (it is response shaping called by four driver sites, and moving it alone does not reach 400). A legitimate sizing correction: the AC is the contract, same package, no behaviour change.
- **Q2 log category / other observables**:
  - Driver logger is `LoggerFactory.getLogger(getClass)`. `classOf[RestApiConnectorDriver]` is identical only if the driver is never subclassed: grep for `extends RestApiConnectorDriver` and anonymous `new RestApiConnectorDriver(...) {` in src -> none. No logback config names this category (grep of main/test logback*.xml: no hit). D4 is correct and sufficient.
  - `Materializer(system)` returns the system-wide `SystemMaterializer` materializer, so a second call in the issuer creates no new materializer instance; `system.executionContext` is the same EC the driver's private implicit uses. Note several public driver methods (`testConnection`, `inferSchema*`, the paged `fetch`) take their own `implicit ec` parameter, but the issuer methods today are class members resolved against the class-level `ec`, not the caller's — so D3's derivation from `system` reproduces today's binding exactly.
  - `RestResponseReads.countWithinLimit` needs `implicit system: ActorSystem[_]`; D3's `(implicit system)` constructor provides it.
  - `issuePage` default args (`afterGuard`, `bodyTimeout = () => Some(30.seconds)`) preserved per D3; RestPagedFetch receives an explicit 3-arg lambda, unaffected.
  - `joinUrl` is public and cited by `RestSourceConnectorMigration.scala:72`; D2 keeps the delegate. Good.
  - Composer is pure (no Future/implicit needed by composeRequest/buildEphemeralRequest); D1 holds.
- **Q4 red proof**: both suggested mutations are actually covered by existing unedited specs: auth-query shadowing at `RestApiConnectorDriverQueryParamsSpec.scala:189-196`; 3xx-as-success at `RestConnectorEgressGuardSpec.scala:234-239` (302 must be `Left` containing "302"). For a verbatim move, "a mutation inside moved code is caught" proves the spec list exercises the moved code through the new seam — the meaningful red available for a refactor. Adequate.
- **Q3 spec list (tasks 1.1)**: all 22 listed files exist. But I enumerated every test file that constructs a real (non-`fetchOverride`) `RestApiConnectorDriver` against a bound localhost server, i.e. exercises composer + issuer end to end. Four such specs are missing from the list (see CR1).
- **Placeholders / contradictions / scope**: none found. Proposal, design and tasks agree; non-goals cover RestPaginatedRunSpec (HEL-1902) and bug fixes; 3.4 requires an empty `backend/src/test` diff. `skip_specs: true` appropriate (no API/schema delta).

### Verdict: REFUTE

### Change Requests

1. **tasks.md 1.1 (and D6's "fixed spec list"): add the four specs that drive the moved composer/issuer through real HTTP and are not on the list.** Each builds a real driver (no `fetchOverride`) and binds a localhost server:
   - `services/proposals/ProposalDryRunParitySpec.scala` (line 98 server, line 121 driver) — the HEL-1638 "identical request for dry run and run" property that D1 explicitly relies on to justify the object shape; it is the most direct test of `composeRequest` parity and must be in the before/after evidence.
   - `services/sources/RestSourceConnectorMigrationSpec.scala` (lines 88, 117) — the `joinUrl` round-trip D2 cites as the reason to keep the public delegate.
   - `api/routes/pipelines/PipelineApplyProposalRemoteErrorCapSpec.scala` (lines 32, 35) and `services/assistant/AssistantToolExecutorRemoteErrorCapSpec.scala` (lines 33, 38) — non-2xx `RestResponseReads.errorText` path through `issuePage`, i.e. moved issuer code.
   The AC's "full REST driver ... specs" is evidenced only by this list; a list that omits the spec testing the very invariant the design leans on is not the full set. Update 1.1 and 3.3 accordingly (before.txt/after.txt must list them with non-zero counts).

### Non-blocking notes

- After D1-D3 the driver should be ~388 lines; the executor should record the actual `wc -l` and only apply D5 if genuinely > 400.
- Per lane rule R17, before.txt/after.txt should show each suite's own test count (sbt 2 caching can produce zero-test green runs); tasks 1.1 says "counts recorded" — make sure per-suite, not aggregate.
- CONTRIBUTING.md:24's soft budget is ~250 lines; reading "line guide" as the ~400 split threshold matches the ticket's own wording ("400-line guide"). Fine; the new files will be well under 250 anyway.
