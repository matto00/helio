## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `6886d4a30322ed54cfbbd04f78c384a8f3e2732e` against the live-resolved base
`a9973993783fb5f2ff937fb2cd88baf3ad5834e7` (`resolve-review-base.sh`, exit 0). Spawn-cwd guard: `READY`.
The branch has three commits: red `fc7f3a7ed`, implementation `d934d4f8c`, and the test-only tightening `6886d4a30`.

### What I verified (with evidence)

- **The round-2 delta is test-only.** `git diff d934d4f8c HEAD --stat` touches only:
  - `CuratedDecodeGuardSpec.scala`
  - `MalformedBodyNoEchoSpec.scala`
  - `PanelControlsValidationSpec.scala` (title only)
  - openspec/evidence files

  There is no `backend/src/main` change, so the production code is the code CONFIRMed in skeptic-final-1.md. I read
  the full diff.
- **Production core, re-read cold.**
  - `TopLevelErrorHandlers.scala`: the handler sanitises the rejection list, then delegates to the unchanged default.
    A 413 (`EntityStreamSizeException`) passes through untouched.
  - `BodyDecodeErrors.clientMessage`: maps a parse error to a fixed sentence. A non-curated decode error gets a fixed
    sentence plus the declared field names. A curated error keeps its message.
  - `CuratedDecode`: the curated marker travels on the cause chain.
  - The four `DataSourceRoutes` catches and the four `SourcePreviewRoutes` catches now use `clientMessage`.
  - `RequestValidation` no longer interpolates input.
  - Two grep checks:
    - `ApiRoutes.scala:919` is the only global `handleRejections`. The only other one is HEL-1010's scoped handler at
      `ConnectorCompletionRoutes:53,65`.
    - No app code mints a `ValidationRejection` itself.
  - No `require(` appears in any protocol/request case class, so the `ValidationRejection(_, Some(cause))` remap does
    not swallow a useful `require` message.
- **Cycle-1 non-blocking notes are closed, and the fixes hold up.**
  1. **Field path.** The nested-curated test now asserts `(field: edits)` (`MalformedBodyNoEchoSpec.scala:257-258`).
     M17 (drop the suffix) turns exactly that test red: `evidence/mutation-M17.txt`, 1 failed of 68.
  2. **Guard allowlist.** `allowed` now also requires every interpolation on an allowlisted line to be
     generic-allowed or in that entry's own `Set`. A line like `control '$key' ... $other` now fails. M18 shows the
     guard test red (`evidence/mutation-M18.txt`).

     I checked each entry's `Set` against its snippet. Each permits only the expression its reason names: `axis`,
     `key`, `op`, and `recognizedOps.mkString(", ")`.
  3. **Step-config probes.** The two probes now carry a valid static root and really reach step decoding. My run
     shows both as `422 ... 'conditions' must be an array ... got a string.`, with the marker absent.
     - 422 is the existing status of that semantic check, so no status changed.
     - The removed "unknown step type" probes never reached step decoding (skeptic-final-1 finding), so no coverage
       was lost.
     - Unknown-kind text (`PipelineStep.scala:338,422` `Unknown step op: '$kind'`) is post-decode semantic
       validation. design.md:43-65 puts it out of scope.
- **AC1–AC3 and the driver brief.** These were traced in skeptic-final-1.md against the identical production code.
  I re-confirmed the AC2 mechanism: the spec still scans status, body, every header and the content type.
  The red run on main is committed (`red-main-MalformedBodyNoEchoSpec.txt`, 42 `FAILED`).
- **Gates (fresh, my own run).** I ran the command below in the lane DB `helio_hel1924`, with `ANTHROPIC_API_KEY`
  empty, `-J-Xmx3g` and `nice -n 19`. Result: **336 succeeded, 0 failed**, exit 0.

  ```
  sbt "testOnly com.helio.api.http.* PanelControlsValidationSpec FormPanelRoundTripSpec PanelTypeSpec FormPanelSpec ProductEventRegistrySpec"
  ```

  Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1924/skeptic-final-2/specs.txt`.
- **Quality.** `npm run check:scala-quality` reports `clean` (soft size warnings only, pre-existing).
- **UI.** None. The diff has no `frontend/`, `schemas/`, `helio-mcp/` or `e2e/` path (grep of `--name-only`), so
  Step 4 does not apply. I started no servers.
- **Evidence.** All of it is self-authenticating test output and line citations. I rely on no mtime ordering.

### Verdict: CONFIRM

### Non-blocking notes

- Defence in depth for M3/M7 (`PanelConfigCodec.safe` / `PanelAppearance.applyPatchJson`) is still pinned only by
  the static guard spec, not by a behavioural test. This is unchanged from round 1 and acceptable.
- The new step-config probe responses quote the client-supplied step id (`Step 's'`). That is the out-of-scope
  semantic locator class, not body input of a malformed body.

### Follow-up candidates (not filed)

These are unchanged from skeptic-final-1.md:
- Semantic-validation echo class: about 135 sites. It includes `Unknown step op: '$kind'`, the `panel N ('<title>')`
  and `Step '<clientId>'` locators, and `DashboardServiceValidation:68`.
- A guard against a future `ErrorResponse(e.getMessage)`.
- A malformed `POST /api/auth/login` body answers 401, not 400 (pre-existing).
