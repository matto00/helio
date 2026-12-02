## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `6886d4a30322ed54cfbbd04f78c384a8f3e2732e`. The only new commit since cycle 1 is `6886d4a30`, which is
test-only. The production code is the code PASSed in evaluation-1.md.

### Phase 1: Spec Review — PASS

- `git show --stat 6886d4a30` touches only three paths under `backend/src/test/` plus openspec/evidence files. There
  is no `backend/src/main` change, so evaluation-1's Phase 1 findings stand unchanged.
- Each cycle-1 non-blocking item is addressed:
  1. **Field path.** `MalformedBodyNoEchoSpec.scala:257-258` now asserts `b2 should include("(field: edits)")`.
  2. **Step-config probes.** The two probes now carry a valid static root and a wrongly typed `filter.conditions`
     marker, and they really reach step decoding. I re-ran them; the recorded responses are:
     - `422 step 1: Invalid 'filter' config: 'conditions' must be an array of {field, operator, value} objects, got a string.`
     - `422 Step 's': Invalid 'filter' config: ... got a string.`

     The marker is absent from both. `expect = 422` is the existing status of that semantic step-config check, which
     this change does not touch, so no status changed. Both probes are relabelled honestly ("step config wrong type").
  3. **Test title.** The `PanelControlsValidationSpec.scala:103` title no longer claims the id is named.
- Also tightened: the `CuratedDecodeGuardSpec` allowlist now pins the exact extra interpolations each entry may carry
  (a `Set[String]` per entry). An added `$other` on an allowlisted line therefore fails instead of riding on the
  line's snippet match.

Issues: none.

### Phase 2: Code Review — PASS

- **Gates (fresh).** I ran `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.http.* com.helio.api.routes.panels.PanelControlsValidationSpec"`
  in the lane DB with `ANTHROPIC_API_KEY` empty. Result: 254 passed, 0 failed. `hel1468-guard` reports
  `failed=0 aborted=0`. Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1924/eval2/cycle2.txt`.
  No production code changed, so cycle 1's six-shard run (6711 passed) still covers it.
- **M17 evidence is consistent and the mechanism is sound.** `mutation-M17.txt` shows exactly the nested-curated test
  red (1 failed of 68). The curated branch of `BodyDecodeErrors.clientMessage` is the only place that appends
  `(field: ...)` for a curated message. The live response contains `(field: edits)` (seen in cycle 1 and again in this
  run, where the test passes). Dropping the suffix therefore fails the new assertion.
- **M18 evidence is consistent and the mechanism is sound.** `mutation-M18.txt` shows the
  `pass only literals, jsonKindName and declared constants` case red. By the new `allowed` code
  (`CuratedDecodeGuardSpec.scala:95-102`), an argument containing the allowlisted snippet `control '$key'` plus
  `$other` fails, because `other` is neither generic-allowed nor in that entry's `Set("key")`.

  I checked that every current allowlisted call still passes:
  - `err` and `_` contain no interpolation.
  - `axisLabels.$axis` permits `axis`.
  - `control '$key'` permits `key`.
  - The `recognizedOps` entry permits exactly `recognizedOps.mkString(", ")`.
  - `when op is '$op'` permits `op`.
  - `OnlyOnOutputPanel` contains no interpolation.
- I did not re-execute M17/M18 myself: that would mean editing the worktree, which this role forbids. The evidence
  files show the expected single red test each, and each mutation's effect follows directly from the code read above.
- **Quality.** The guard refactor is DRY: `genericInterpolationOk` is extracted and reused by both checks. Nothing
  else changed.

Issues: none.

### Phase 3: UI Review — N/A

There are no `frontend/**`, `schemas/**`, `openspec/specs/**` or `ApiRoutes.scala` changes.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- The cycle-1 style nits (single-selector import braces, import ordering, `hops > 16`) and the `POST /api/pipelines`
  wrong-typed-`name` missing field path remain. All optional.

### Follow-up candidates (unchanged from evaluation-1.md; not filed)

- The semantic-validation echo class: about 135 sites quote input after a successful decode.
- A guard against a future route writing `ErrorResponse(e.getMessage)` directly.
- A malformed `POST /api/auth/login` body answers 401 instead of 400. This predates the change.
