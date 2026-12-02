## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `d934d4f8c25ab15856bd3633a7ee7ab1bae6f3fb` against the live-resolved base
`a9973993783fb5f2ff937fb2cd88baf3ad5834e7` (`resolve-review-base.sh`, exit 0). Two commits: red `fc7f3a7ed` (specs +
red run only, no main code, `git show --stat`), then the implementation `d934d4f8c`. Spawn-cwd guard: `READY`.

### What I verified (with evidence)

- **AC1: a malformed body gets a fixed 400 that quotes no input.**
  - `TopLevelErrorHandlers.scala:67-89`: the handler maps the rejection list and passes it to the unchanged
    `RejectionHandler.default.mapRejectionResponse`. `Malformed` (unless the cause is `EntityStreamSizeException`) and
    `ValidationRejection(_, Some(cause))` get their text from `BodyDecodeErrors.clientMessage`.
  - `ApiRoutes.scala:916-919` is the only `handleRejections` registration besides HEL-1010's scoped completion
    handler, which is unchanged and already sends fixed text. No sub-route registers its own default handler (grep).
  - `topLevelExceptionHandler` is still a fixed 500.
  - The four (b) route catch sites, the (c) helpers, `RequestValidation` (e) and the hand-rolled decoders (f) all
    now send input-free text (diff read in full).
  - A repo-wide grep of `getMessage` in `backend/src/main` finds no other client-facing decode echo. The remaining
    sites are logs, model/tool channels, `PanelService:341` (it carries `safe`'s sanitised output via
    `PanelPatchOps:40`), and out-of-scope semantic or query-param messages.
- **AC2: a marker test over a representative route set, checking body AND headers.**
  - `MalformedBodyNoEchoSpec.run` (:66-73) scans the status, the body, every response header and the content type.
  - It covers session, PAT, anonymous, optional-auth completion, (b), (c), (e), (f), multipart `values`,
    `entity(as[String])` and NDJSON.
  - I re-ran it with `TopLevelRejectionHandlerNoEchoSpec`, `CuratedDecodeGuardSpec`, `FormPanelSpec`,
    `PanelTypeSpec` and `ProductEventRegistrySpec`: 128 passed, 0 failed.
  - I read all 54 recorded probe responses. None carries the marker.
  - The red run on main is committed in `fc7f3a7ed` (`red-main-MalformedBodyNoEchoSpec.txt`, 42 `FAILED` lines).
  - The specs changed between the red and green commits only by gaining probes and tightening the guard's allowlist
    matching (`c.arg == snippet`). No assertion was weakened (`git diff fc7f3a7ed d934d4f8c -- backend/src/test/.../http/`).
- **AC3: useful detail kept where it is input-free.** Seen in the live probe output:
  - `(field: name)`, `(field: config.dialect)`, `(field: credential)`
  - `dataSourceId must be a string, got an array`
  - `Invalid chartType value. Valid values: bar, line, ...`
  - `edit 'op' must be one of update, delete, create (field: edits)`
  - `Unknown panel type. Valid values: ...`
- **Driver brief.**
  - The planning enumeration is in design.md (a)-(f), and D5 records the decision to keep HEL-1010's handler, with
    reasons.
  - The client survey: a repo-wide grep (excluding `openspec`/`target`/`node_modules`) for the old message strings
    finds no dependent in `frontend`, `helio-mcp` or `e2e`.
  - No status changed: handler unit spec 413/415/405/404 + mixed lists; every probe records its status.
  - No migration.
- **Existing assertions that were updated.** I re-ran `FormPanelRoundTripSpec`, `PanelContentOwnershipSpec`,
  `PanelControlsValidationSpec` and `ApiRoutesSpec`: 246 passed, 0 failed. Each edit removes only a requirement that
  the client's own input be echoed.
- **The `isCurated` cause chain is correct.** spray's `ProductFormats.fromField` re-throws with `msg` and `cause`
  kept. No app code re-wraps a `DeserializationException` with a cause (grep), so an input-bearing outer message
  cannot ride on a curated cause. The `fieldNames` suffix holds only declared member names.
- **M3 / M7 equivalent-mutant claim: I accept it.** Independent check:
  - `domain/panels/*`, `PanelAppearance.scala` and `ChartAppearance.scala` contain zero plain
    `deserializationError` / `DeserializationException(` sites (grep).
  - Every `convertTo` on the `safe` / `applyPatchJson` paths goes to a curated reader: `FormFieldSpec`,
    `FormSubmitSpec`, `FormPanelConfig`, `OutputControlSpec`.
  - A non-object config or appearance decodes to `Empty`; it is not a decode error.
  - So every exception that reaches those two catches is curated, and `d.getMessage == clientMessage(d)` there. No
    input can tell the mutant from the fix.
- **The other mutations are red.** `evidence/mutation-summary.txt` and the per-mutant files record failure counts
  (M11 output read in full).
- **Code quality:** `npm run check:scala-quality` is clean (only pre-existing soft size warnings).
- **UI:** none. The diff is backend-only plus openspec, so Step 4 does not apply and I started no servers.

### Verdict: CONFIRM

### Non-blocking notes

- `MalformedBodyNoEchoSpec.scala` nested-curated test: it never asserts `(field: edits)`. A mutation that drops the
  suffix on the curated branch (`BodyDecodeErrors.scala:22`) would survive (the evaluator noted this too). Add one
  `should include`.
- `CuratedDecodeGuardSpec` allowlist matching is by substring for snippets longer than 4 characters: `control '$key'`,
  `when op is '$op'`, `axisLabels.$axis`. An extra interpolation added to one of those allowlisted lines (e.g.
  `s"control '$key' must be a string, got $other"`) would pass the guard. Tighten it to require that the allowlisted
  snippet be the only interpolation.
- M3/M7: the `clientMessage` call in `PanelConfigCodec.safe` / `PanelAppearance.applyPatchJson` is defence in depth
  that no test pins. A future plain `deserializationError(s"...$x")` in `domain/panels` would be caught only by the
  guard spec, not by a behavioural test.
- The two "unknown step type" probes (`:187-192`) fail on the root fixture before step decoding, so the label
  overstates their coverage (the evaluator noted this too).
- `PanelControlsValidationSpec.scala:103`: the title still says "naming the id".

### Follow-up candidates (not filed)

- Locator labels that quote client strings in decode-adjacent 400s:
  - `ProposalPanelSupport`'s `panel N ('<title>')` prefix (seen live: `panel 1 ('t'): duplicate control id`).
  - `DashboardServiceValidation:68` `panel '<snapshotId>'`.

  These belong to design.md's out-of-scope semantic-echo class, but they sit on paths this change touched.
- The roughly 135-site semantic-validation echo class, and a guard against a future `ErrorResponse(e.getMessage)`
  (both from design.md).
- A malformed `POST /api/auth/login` answers 401, not 400. This is pre-existing: the rejection falls through to the
  authenticated branch.

Evidence logs: `/home/matt/Development/helio/.concertino/scratch/HEL-1924/skeptic-final-1/specs.txt`, `updated-specs.txt`
(self-authenticating test output; no mtime ordering relied on).
