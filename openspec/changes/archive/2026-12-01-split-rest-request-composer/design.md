## Context

`backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` (626 lines at main 3f571fff1).
Blocks by line: `joinUrl` 102-110; `composeRequest` + `resolveTemplatedRequestParts` + `resolveQueryParams` +
`resolveHeaderMapValues` + `buildAuthHeaders` + `injectAuthQueryParam` 153-276; `toRows`/`toRowsEither` 291-332;
issuer (`guardedPoolSettings`, `issueAndParse`, `issuePage`, `issueTest`) 334-419; `buildEphemeralRequest` 552-573.
Prior splits followed the same shape: `RestResponseReads` (HEL-1877), `RestPagedFetch`/`RestPagination` (HEL-1013).
Pagination parameter composition already lives in `RestPagination`/`RestPagedFetch`; the driver's only paging
composition is passing `injectAuthQueryParam` to `RestPagedFetch` as the per-page auth re-application.

## Goals / Non-Goals

**Goals:** driver <= 400 lines (`wc -l`), every new/changed file <= 400; byte-identical behaviour; every existing spec
unedited and green before and after.
**Non-Goals:** see proposal.md. No renames of public driver methods, no signature changes, no comment rewrites beyond
what a moved doc comment needs to stay accurate (a `[[link]]` to a moved method).

## Decisions

**D1. `RestRequestComposer` is an `object` of pure functions.** Composition reads only its arguments (`RestApiConfig`,
`Connector`, credential value, `EphemeralRestConfig`); no `ActorSystem`, repo or logger. Moved bodies verbatim and
under their ORIGINAL names (no renames: comments in main and test files cite `composeRequest`/`buildEphemeralRequest`
by name, and test files may not be edited): `joinUrl`, `composeRequest`, `resolveTemplatedRequestParts`,
`resolveQueryParams`, `resolveHeaderMapValues`, `buildAuthHeaders`, `injectAuthQueryParam`, `buildEphemeralRequest`.
Comments elsewhere that cite these names stay valid and are not edited. Visibility: the entry
points the driver calls are `private[connectors]`, the rest `private`. Alternative (a class taking the connector) was
rejected: no state to hold, and an object keeps the HEL-1638 "identical request for dry run and run" property obvious.

**D2. The driver keeps `def joinUrl` as a one-line delegate.** It is public on the class (documented as the join
`RestSourceConnectorMigration` round-trips through); removing it would change the public surface.

**D3. `RestRequestIssuer` is a `private[connectors] final class`** constructed by the driver with
`(resolveHost, isBlocked)(implicit system)`; it holds `guardedPoolSettings`, `issuePage` (same default arguments),
`issueAndParse`, `issueTest`, moved verbatim. It needs an implicit `ExecutionContext`/`Materializer`; it derives them
from `system` exactly as the driver does today (`system.executionContext`, `Materializer(system)`). Rejected: passing
the driver's own `ec`/`mat` in (more plumbing, same values).

**D4. Log category is preserved.** Moved code that logs (`issuePage`, `issueTest`, and `toRowsEither` if moved) uses
`LoggerFactory.getLogger(classOf[RestApiConnectorDriver])`, so every log line keeps the category
`com.helio.domain.connectors.RestApiConnectorDriver`. Log category is observable in production log search; changing
it is a behaviour change by this ticket's definition.

**D5. `toRowsEither` moves only if needed.** After D1-D3, measure the driver. If > 400, move the `toRowsEither` body
into `RestResponseReads.toRowsEither(json, rootSelector)` (D4 logger) and keep the driver's `toRows`/`toRowsEither`
as delegates with their doc comments. Otherwise leave it.

**D6. Evidence for "behaviour unchanged".** The same fixed 28-file spec list (tasks.md 1.1, including every spec that
drives a real, non-`fetchOverride` driver over localhost HTTP) runs unedited on the base commit
(before) and on the final head (after), with per-file pass counts recorded as `.txt` under the change's `evidence/`.
Red proof (C12, pure refactor): at least two deliberate mutations, one inside moved `RestRequestComposer` code (e.g.
drop the `filterNot` in `injectAuthQueryParam`, or let source headers win over auth headers) and one inside moved
`RestRequestIssuer` code (e.g. treat 3xx as success), each caught by the unedited specs; failing output recorded as
`.txt`, the mutation reverted and never committed.

## Risks / Trade-offs

- [A moved method silently picks up a different implicit (`ec`) or default argument] -> verbatim move, D3 derivation,
  and the before/after spec runs.
- [Hidden callers of private methods via reflection or of `composeRequest` by name] -> grep shows none outside the file.
- [Sibling HEL-1896 tightens the inline-FQN check] -> new code uses imports only, no inline FQNs.
- [HEL-1902 merges first] -> merge main, re-run the spec list.

## Planner Notes

- Self-approved: adding `RestRequestIssuer` (and possibly moving `toRowsEither`) beyond the ticket's named
  `RestRequestComposer`, because composition alone (~155 lines) cannot satisfy the AC "both files within the line
  guide" (premise-validation.md). Same files, same package, no behaviour change: a sizing correction, not new scope.
- "Line guide" read as CONTRIBUTING.md:24's ~400-line split threshold, the number the ticket itself cites.
