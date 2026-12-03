## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `818c83f5a64931ed82c82ea75b036ad29251e381`. Base resolved live with resolve-review-base.sh (exit 0):
`a6aaa3a5434628d069f3dea78f8ea367d15b85fa`. 4 commits, 64 files. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio
branch=feature/edit-source-config/HEL-1907`. Scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1907/skeptic-final-2/`.

Note: evaluation-2.md reviewed `ef57165d3`, not the round-1 response commit `818c83f5a`. No evaluator report covers 818c83f5a, so I
re-ran its gates myself (below). 818c83f5a touches only 3 frontend files and mutations.txt
(`git diff ef57165d3 818c83f5a --stat -- backend helio-mcp schemas shared-test-fixtures` is empty).

### What I verified (with evidence)

**Gates, fresh, at 818c83f5a**
- Frontend `npm run typecheck`: exit 0. `npm run lint` (`--max-warnings=0`): clean. `prettier --check src/features/sources`: clean.
- Frontend full jest, `--maxWorkers=3`: `Test Suites: 1004 passed, 1004 total; Tests: 11329 passed` (11326 at evaluation-2 + the 3 new tests).
- Backend, lane DB, `sbt -J-Xmx3g testOnly` SourceConfigEditRoutesSpec, SourceConfigEditSpec, SourceConfigEditReinferSpec,
  PatchSetDataSourceNameOnlySpec: `Tests: succeeded 37, failed 0`.
- helio-mcp `updateDataSource` jest: 40 passed.
- Full sbt shards and the full e2e run are not re-run by me. The backend is byte-identical to the commit the evaluator ran them on in
  cycle 1/2, and this round's delta is frontend-only, covered by the full frontend jest above plus my live check.

**Round-1 CR1 (connector shown as a raw UUID): resolved**
- `EditSourceSettingsRest.tsx` now reads `state.connectors.items`, dispatches `fetchConnectors()` when status is `idle`, and shows
  `${name} (${kind})`, with the id only while loading or when not found. That matches the create form's ConnectorSelectField label.
- Tests: "shows the connector as name (kind) once the list resolves, and the id while it loads ..." asserts the id first, then the name,
  then that the id is gone. "keeps the connector id when the connector is not in the list" covers the fallback. Mutation #14 is recorded.
  The tests clearly fail if the resolution is removed.
- Live, on 7339/10246 against helio_hel1907: the readonly value rendered `Orders host (rest_api)` in both themes.

**Round-1 non-blocking note (stale fetchError banner): addressed**
- An effect on `form.touched` clears `fetchError` once the form is touched. After a fetchError save, `rebase` resets `touched` to empty,
  so the banner survives until the next touch and is not cleared at once.
- Live: an endpoint edit, then confirm "Save and re-read", gave the banner `Saved, but the source could not be read: Could not resolve
  host 'hel1907-guard.invalid'` with the button labelled `Close`. Typing a row cap removed the banner and the button went back to `Cancel`.
  The row-cap save then sent a PATCH with no confirm and closed the form. There were exactly 2 PATCHes, both 200.
- Stored config after both edits (psql):
  `{"method":"GET","rowCap":3000,"headers":{"X-Team":"growth"},"endpoint":"/v1/items2","rateLimit":{"maxRetries":2},"pagination":{"style":"link"},"connectorId":"..."}`.
  Unnamed keys (`headers`, `rateLimit`, `pagination`) survived. The dirty-only sending is confirmed end to end.

**Whole change (re-checked rather than inherited)**
- AC1 (decision recorded): design.md D1-D8 and tasks.md owner rulings C1-C6 answer editability, schema re-inference and pipeline impact.
- AC2 (API and UI with create's validation):
  - `SourceConfigValidation.rest`/`.sql` are now the bodies of `SourceService.validateRestCreate`/`validateSqlCreate` (diff of
    SourceService.scala).
  - `SourceConfigEditService` decodes with create's own `restApiConfigPayloadFormat`/`sqlSourceConfigPayloadFormat` and calls the same
    validators. There is no parallel validator.
  - `CreateOnly` refuses connectorId and the SQL connection fields, the password included.
  - `findByIdOwned` is the only lookup, so a non-owner gets the unknown-id 404.
- AC3 (no pagination stays absent): `overlay` only touches named keys. The merge base is `fromDomain(stored)`, so an absent `pagination`
  stays absent. This is asserted in SourceConfigEditSpec (green above).
- HEL-1962 fold-in:
  - `rowCap`/`maxResponseBytes` are editable, and `null` removes the key, so it falls back to the default.
  - The bounds come from create's `toDomain`/`SourceReadLimits`.
  - SourceConfigEditReinferSpec "the next run should read at the new row cap" passed.
  - The surfaces are UI and helio-mcp `update_data_source`.
- CLAUDE.md: the PATCH line was extended, and the HEL-1012 "There is no config update route" sentence was replaced.
- File length: the new UI files are 172, 72, 143 and 280 lines. All are under 400.

**UI / DESIGN.md, live, both themes**
- Before each UI result I checked that no dialog was open and the page was on `http://localhost:7339`. I left the browser on about:blank
  and restored the theme localStorage to `dark`, as I found it.
- Form, dark: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/skeptic-final-2/01-form-dark.png`
- Saved-but-unread banner, dark: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/skeptic-final-2/02-fetcherror-dark.png`
- Form, light: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/skeptic-final-2/03-form-light.png`
- Judgment:
  - The connector line now reads as a meaningful value, like the SQL form's read-only fields.
  - The eyebrow section headings (EDIT SETTINGS / PAGINATION / READ LIMITS), the shared FormField/TextField/Select/KeyValueListField
    controls and the spacing rhythm match sibling panels.
  - Light and dark are at parity.
  - The new CSS has no hardcoded colours: the only literals are `1px` borders on `--app-border-subtle`.
  - Console: 0 errors and 0 warnings during the flow.

**Residue and servers**
- Deleted by exact id:
  - source `5c8760a9-0ed4-4b5e-995a-92ca627fd8fe` (DELETE 204);
  - connector `fecdc69d-efa5-4ecc-ac37-b8ba842745a9` (DELETE 204);
  - user `c6b8a1a2-a14a-479b-b0b7-b4074ec3bf62`, via `buildUserDeleteSql`.
- A re-count of all three returned 0.
- Servers were stopped with stop-servers.sh (`STOPPED ports=7339,10246`).

No mtime-ordering evidence is relied on.

### Verdict: CONFIRM

### Non-blocking notes
- Process gap: no evaluator pass exists for 818c83f5a (evaluation-2 is at ef57165d3). I covered it with fresh gates, but the orchestrator
  may want the audit trail to show that.
- Still open from round 1, not blocking:
  - the fetchError banner uses the error tone although the edit saved (this matches create);
  - red txt files share a commit with the implementation (52cbfc4fc);
  - the `(Some(_), None)` branch in SourceConfigEditRoutes is unreachable.
- Mutation #14's sibling fallback test stays green under the mutation, by design. The resolution test is the one that pins the fix.
