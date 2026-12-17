## Context

See proposal.md (Why). Current state on main 9b00c2019:

- `PatchSetUndoConflictCheck.checkOne` and `PatchSetUndoService.restoreOne` have arms for `output create` only. Any
  other `(kind, op)` falls through to `"edit N: no undo path for target.kind '<kind>' op '<op>'"`. Phase 1 returns it
  as `ServiceError.Conflict` (409) joined with `; `.
- `undoPatchSet` (`patchSetsSlice.ts`) rejects with `err.response.data.message` verbatim; both Undo call sites
  (`PatchSetReviewPage.tsx` `handleAccept`, `assistant/ui/proposalCard/useOnApplied.ts`) push it as the error toast.
  The two call sites duplicate the "Applied." + Undo toast.
- The apply journals an Output `update` with `priorState = outputResponseFrom(existing, existingConfig)` (full name
  and config, `PatchSetOutputResolvers.resolveOutputUpdate`) and `resultingState` the same shape after the write
  (`PatchSetApplyForward`). The mid-apply rollback reverts it with a config MERGE (a defect, see D1a):
  `outputService.update(id, UpdateOutputRequest(name, config), user, OutputConfigWritePolicy.RestorePriorStored)`
  (`PatchSetApplyRollback.scala:185`).
- The apply journals an Output `delete` with `config` deliberately emptied (HEL-946), and the delete cascades to every
  placement panel (V94 `ON DELETE CASCADE`). The rollback already calls it `unrecoverable`.
- `PatchSetUndoService` has no `OutputService`; it is built in `ApiRoutesPipelineWiring.scala:330`.

## Goals / Non-Goals

**Goals:** Output update undo works; Output delete is refused up front and the UI never offers an Undo that will fail
for a structural reason; no user-facing undo text names an internal kind. **Non-Goals:** recreating deleted Outputs;
changing the undo request/response schema; rewording conflict reasons for API/MCP callers.

## Decisions

### D1. The two options, with cost (driver asked the design gate to judge)

- **Option R (restore).** Output `update`: add a restorer that writes the journaled prior name + stored config back
  as a whole-config replace (D1a), and a Phase-1 check comparing live `name` + stored config to
  `resultingState` (`outputRepo.findById` + `findConfigById`). Outcome status `restored` already exists in
  `schemas/patch-sets/patch-set-undo-response.schema.json`, so **no API contract change**. Cost: ~90 backend lines (restorer,
  check, replace-write helper), one defaulted constructor parameter, one wiring line, ScalaTest specs. Output `delete` under R would need new journaling (config
  and placements) — a contract-adjacent change to the journal and a multi-resource recreate. Not done.
- **Option U (unavailable with plain text).** Server refuses Output update/delete with plain text; client hides Undo
  for sets containing them. Cost: smaller backend, same frontend work. Users lose an undo the system can already do.

**Chosen: R for `update`, U for `delete`.** R needs no new or changed API contract (driver's condition for choosing U
is not met). `delete` is U because restoring it needs new journal content. The UI rule (D3) covers what stays
unavailable.

### D1a. Restore is a whole-config REPLACE, not the rollback's merge (skeptic-design-1 CR1)

`OutputService.update` shallow-merges a config patch into the live config (`OutputConfigValidation.mergeConfig`,
`existing.fields ++ patch.fields`), so passing the prior config as a patch leaves any top-level key the apply ADDED in
place. The rollback arm (`PatchSetApplyRollback.scala:187`) has the same latent defect, so it is not evidence.

- Add `OutputService.restorePrior(id, priorName, priorConfig, user)`: writes the name and the journaled stored config
  VERBATIM after one `LegacyOutputFormat.normaliseRestored(kind, priorConfig)` (normalised once, never merged), through
  `outputRepo.updateOwned` (keeps the RLS owner + HEL-1882 owner/editor check: a revoked caller gets NotFound), records
  the `output.update` audit line, and calls `triggerBackfill` like `update`. No validation (restoring stored state is
  never refused, HEL-1313 D9). `OutputService.scala` is 390 lines: put the body in a new
  `services/pipelines/OutputRestore.scala` helper and keep a thin forwarder, so `OutputService.scala` stays <= 400.
- `PatchSetUndoService` gets `outputService: OutputService = null` (default, after `draftRestore`, like it; all 17
  constructor sites stay valid); `ApiRoutesPipelineWiring` passes it. A null service makes the output-update arm return a Left
  (Phase-2 `failed`), never a crash.
- **The mid-apply rollback arm is fixed in the same PR** with the same `restorePrior` call (same root cause, one-line
  reuse), with its own test.

### D2. Server text

- Add `"output"` to `UnrecoverableDeleteKinds`. Its message stays the existing unrecoverable text for API callers.
- Replace both catch-all strings (`PatchSetUndoConflictCheck.scala:101`, `PatchSetUndoService.scala:135`) with
  `s"edit ${edit.index}: this change can't be undone"` — no `target.kind`, no kind/op. Both catch-all arms log one
  `warn` line with the kind and op (Phase 1 does not log today; after this change the arm is unreachable for every
  schema pair, so the log line is the only trace if a new kind is added without an arm).
- Conflict reasons stay as written (`edit 0 (panel create): 2 panel(s) were added ... "Sales" on dashboard "Q3"; remove
  or rebind them before undoing`): helio-mcp's `undo_patch_set` returns them to agents, and the spec makes them name
  what blocks the undo. The UI shows their human part (D4).

### D3. Undo offered only when undoable (client)

A pure `canUndoPatchSet(patchSet)` / `undoUnavailableReason(patchSet)` in `features/patchSets/undoSupport.ts`, listing
the supported `(kind, op)` pairs mirrored from `restoreOne` (panel c/u/d, dashboard c/u, dataSource c/u, pipeline c/u,
pipelineStep c/u/d, output c/u). A comment on both sides names the other file. A Jest test asserts every pair in the
patch-set schema's kind enum x op is classified. The reason text names the plain noun of the first unsupported edit:
"Applied. Undo isn't available: removing an Output can't be undone." (Output, dashboard, data source, pipeline).

A shared `appliedToast(...)` in `features/patchSets/ui/appliedToast.ts` builds the toast for both call sites: with
the Undo action when `canUndoPatchSet`, otherwise an info/success toast with the reason and the default auto-dismiss
extended to the existing `KEPT_TOAST_DURATION_MS`-style long duration. Both `PatchSetReviewPage.tsx` and
`useOnApplied.ts` call it, removing the duplicate.

### D4. Refused undo text (client)

The user keeps the actionable detail; internal tokens never reach them (skeptic-design-1 CR2). A pure
`undoRefusalText(status, serverMessage)` in `features/patchSets/undoRefusalText.ts`, called by `undoPatchSet`'s
rejection:

1. Strip, everywhere in the message, the fixed prefixes the reason builders emit: `edit <n> (<kind> <op>): ` and
   `edit <n>: ` (regex `/edit \d+(?: \([A-Za-z]+ [a-z]+\))?: /g`). The message is NOT split on `; `: the builders put
   `; remove ... before undoing` inside one reason.
2. If the remainder, ignoring text inside double quotes (user-chosen names such as "iPhone sales"), still holds an
   internal token, the WHOLE message falls back (one id-bearing reason beside a detailed one still falls back). Tokens: `target.kind`, a UUID, `edit <n>`, a camelCase
   kind/field identifier (`dataSource`, `pipelineStep`, `secondaryInput`, `newId`), `journal`, `restore failed`,
   `structurally unrecoverable`, `create API`.
3. 409 with a clean remainder → `Nothing was undone: <remainder, first letter capitalised>.` 409 that falls back →
   `Nothing was undone: something this change touched has been edited or removed since.` 404 → `Nothing was undone:
   this change is no longer available to undo.` Other/network → `Couldn't undo this change. Try again.`

Builders that give detail: `PatchSetUndoBoundPanels` (panel titles + dashboard names, counts), `PatchSetUndoLaterChildren`
(Output / step / alert-rule / root names, schedule), `PatchSetUndoDatasetLaterWork` (inline source names, row counts,
uses). Builders that fall back (they carry ids or internal words): `checkPanel` /
`checkDashboard` / `checkDataSource` / `checkPipeline` / `checkPipelineStep*` ("<kind> <id> was changed / renamed / no
longer exists"), `missing` (journal), the unrecoverable-delete text, the D2 catch-all. (`boundDuringUndo` and
`restoreFailed` are Phase-2 strings that never reach a 409.) The pipeline
draft undo (`DraftRestore`, 409 `PATCH_SET_STALE`) is a different flow and is unchanged. `PatchSetUndoResponse` partial outcomes
(`failed`/`notAttempted` on a 200) are out of scope here; see Planner Notes.

### D5. Every surface of the raw kind text (driver item; each fixed or checked)

| Surface | Status |
| --- | --- |
| In-conversation proposal card Undo (`useOnApplied.ts`) | fixed (D3, D4) |
| Review page Undo (`PatchSetReviewPage.tsx`) | fixed (D3, D4) |
| Server catch-all text, conflict check and restore (both arms) | fixed (D2) |
| Other kinds reaching the catch-all (dashboard/dataSource/pipeline delete) | checked: already unrecoverable text, UI hides Undo (D3) |
| helio-mcp `undo_patch_set` tool error | checked: agent audience, gets D2 text; no UI |
| Draft-save undo (`pipelineDefinition`) | checked: separate path, no kind text |
| e2e `hel2043-matrix-rows.ts` output-update row (`undone: null`) | fixed: now expects the restored name |
| e2e matrix delete rows (`undone: null`) + `hel2043-refresh-matrix.spec.ts` undo tests (~105, ~118) | fixed: the spec asserts no Undo button for rows whose set can't be undone instead of clicking it |
| `e2e/hel2043-output-board.spec.ts:104-118` ("Undo ... keeps the applied state") | fixed: now expects "Old note" after Undo and after reload |
| `e2e/hel2043-open-page.spec.ts` (clicks Undo when `undone !== null`) | checked/fixed: output-update row now undoes; run in full |
| Review page spec `patch-set-preview` "Accept SHALL offer Undo" | fixed: MODIFIED delta (Undo only when undoable) |
| Base spec `patch-set-undo` V117 requirement ("stored config merged with the captured config" for rollback) | fixed: MODIFIED delta (captured config written whole) |
| `PatchSetReviewPage.undoCache.test.tsx:105-134` (refused undo shows server text verbatim) | fixed: expects the D4 sentences (409 detail case + no-status case) |
| `patchSetsSlice.test.ts:113-124` | checked: reducer-only, the D4 mapping is in the thunk; unaffected |
| Mid-apply rollback of an Output update (`PatchSetApplyRollback`) | fixed (D1a, same merge defect) |

## Risks / Trade-offs

- [Client list drifts from server arms] → schema-enum exhaustiveness test plus cross-reference comments.
- [Restored config carries V117/V118-repaired keys] → `normaliseRestored` once, in `restorePrior` only.
- [An insight Output's `reads.outputs` restored to a since-deleted Output] → restoring stored state is never refused
  (HEL-1313 D9, same as rollback); the Phase-1 check refuses if the insight itself changed since the apply.
- [Server reason wording changes and leaks a new internal token] → fallback token list + jest cases per builder shape.

## Planner Notes

- Self-approved: R for update / U for delete (driver: escalate only if U were wrong for users; R is better and
  contract-free). Rollback fixed in-PR (same root cause). No migration (V167 reserved by the driver, unused).
- Assistant files touched: only `assistant/ui/proposalCard/useOnApplied.ts`; none of HEL-1875's files.
- Observed, not fixed: a 200 undo with a `failed` edit still toasts "Undone." (`undoToast.ts`). Raised as follow-up
  triage at delivery.
- File lengths: `OutputService.scala` 390 (body goes to new `OutputRestore.scala`), `PatchSetUndoService.scala` 233,
  `PatchSetUndoRestorers.scala` 199, `PatchSetUndoConflictCheck.scala` 293, `PatchSetApplyRollback.scala` 391,
  `patchSetsSlice.ts` 375 — each stays <= 400 or is split in this PR.
