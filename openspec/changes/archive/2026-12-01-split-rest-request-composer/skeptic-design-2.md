## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 3f571fff1abbd2b7f1e2917478dea643800e81c5 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/split-rest-request-composer/HEL-1903`.
- **Round-1 CR1 addressed**: tasks.md 1.1 now lists ProposalDryRunParitySpec, RestSourceConnectorMigrationSpec,
  PipelineApplyProposalRemoteErrorCapSpec, AssistantToolExecutorRemoteErrorCapSpec. Every listed file exists under
  `backend/src/test/scala/com/helio/` (existence loop: all present).
- **Driver size and block map**: `wc -l` = 626. Grep of definitions: `joinUrl` def at 105 (doc from ~102),
  `composeRequest` 157 (doc 153) through `injectAuthQueryParam` 269-276, `toRowsEither` 308, `guardedPoolSettings` 344,
  `issueAndParse` 349, `issuePage` 355, `issueTest` 404, `buildEphemeralRequest` 564 (doc 552). The design's line map is
  right within doc-comment offsets. Sizing (~472 after composition, ~388 after the issuer) still holds; the issuer is
  the right second move (same reasoning as round 1, re-checked: it needs only resolveHost/isBlocked/system).
- **No external callers of the private methods**: grep for `composeRequest|injectAuthQueryParam|buildEphemeralRequest|issuePage|issueAndParse`
  outside the driver finds only COMMENTS, no code. That is the source of CR2 below.
- **Spec-list completeness re-derived cold**: for every test file constructing `new RestApiConnectorDriver`, I counted
  server bindings (`newServerAt|bindFlow|bind(`) and `fetchOverride` use. Every file with a bound localhost server is on
  the list except `api/routes/sources/DataSourceRoutesSpec.scala` (binds at line 160). That spec's own comment
  (lines 284-291) states `testConnectionEphemeral` ignores `fetchOverride`, so its "POST /api/sources/test" REST cases
  (lines 1311-1360, including bearer auth on the ephemeral request) run the real `buildEphemeralRequest` (composer)
  and `issueTest` (issuer) against its localhost server. See CR1.
- **List count**: tasks.md 1.1 enumerates 9 + 6 domain/connectors, 4 pipelines, 5 sources, 1 proposals, 1 routes,
  1 assistant = **27** files, but tasks 1.1, 3.3 and design D6 all say "26 files". See CR1.
- **Red-proof plan**: unchanged from round 1 and still meaningful. For a verbatim move, a mutation inside the moved
  code caught by unedited specs proves the specs exercise the new seam. Both suggested mutations are covered
  (QueryParamsSpec:189-196 auth shadowing; RestConnectorEgressGuardSpec:234-239 302 must be Left).
- **D4 log category, D3 implicit derivation, D2 joinUrl delegate**: re-checked; driver logger is `getLogger(getClass)`,
  no subclass of the driver exists, `RestSourceConnectorMigration` uses public `joinUrl`. Sound.
- **Premise evidence** (`.concertino/runs/HEL-1903/evidence/premise-validation.md`): consistent with the tree; its
  "pagination parameters is stale" finding is correct (paging composition is already in RestPagination/RestPagedFetch).

### Verdict: REFUTE

### Change Requests

1. **Spec list (tasks.md 1.1, 3.3; design.md D6): add `api/routes/sources/DataSourceRoutesSpec.scala` and fix the
   count.** D6 claims the list includes "every spec that drives a real, non-`fetchOverride` driver over localhost
   HTTP". DataSourceRoutesSpec does exactly that through `testConnectionEphemeral` (which by design ignores
   `fetchOverride`; spec lines 284-294, cases at 1311-1360), hitting moved `buildEphemeralRequest` and moved `issueTest`
   with bearer auth. Either add it to the list, or narrow D6's completeness claim and state why it is excluded. Then make
   the stated file count match the enumerated list (it is 27 today, 28 with this spec) in tasks 1.1, 3.3 and D6, so
   before.txt/after.txt are checked against an unambiguous number.

2. **Do not rename the moved private methods (design.md D1: `composeRequest` -> `compose`,
   `buildEphemeralRequest` -> `ephemeral`).** C1 says "moved code is verbatim", and the ticket itself names
   `composeRequest`. More concretely, `buildEphemeralRequest` is cited by name in comments the plan cannot or does not
   update: test files `domain/model/RestApiConfigSpec.scala:8`, `domain/connectors/RestApiConnectorDriverBodySpec.scala:36,169,171`
   (171 is a test DESCRIPTION string: "buildEphemeralRequest structural guards (3.3)") — C2 forbids editing them — and
   main files `domain/model/model.scala:369`, `services/sources/SourceService.scala:135,394`. A rename leaves every one of
   those dangling. Keep the original names (`RestRequestComposer.composeRequest`, `RestRequestComposer.buildEphemeralRequest`,
   and likewise unchanged names for the other moved members), and update design D1 accordingly. If any main-file comment
   still needs touching (e.g. one that says the method lives on the driver), list it explicitly in tasks.

### Non-blocking notes

- Expect the driver at ~388 lines after D1-D3; record the actual `wc -l` and apply D5 only if genuinely > 400.
- Per lane rule R17, before.txt/after.txt must show each suite's own non-zero test count (sbt 2 caching).
- `ContentSourceSupport.scala:143` and several spec comments cite `issueAndParse`/`issueTest` as on
  `RestApiConnectorDriver`; with names kept they stay findable by grep. Acceptable under C2.
