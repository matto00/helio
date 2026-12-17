## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (branch bug/image-panel-caption-patch/HEL-1588; the change dir is untracked). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/image-panel-caption-patch/HEL-1588`. No servers were started and no DB was touched. All findings come from static reads of the tree.

### What I verified (with evidence)

1. **D1 root cause, PATCH path.** `PanelPatchOps.scala:56` writes `byId.map(r => (configColumnsOf(r), r.lastUpdated)).update((configColumnValuesOf(domainToRow(updated)), now))`. `PanelRepository.scala:286-322` lists 10 columns: content, image_url, image_fit, divider_weight, divider_orientation, divider_color, output_id, form_config, output_controls, group_config. `image_caption` is not among them. `PanelTable` declares `imageCaption` at line 376 and includes it in `*` at line 386. `PanelRowMapper.scala:85` maps `i.config.caption` to the row, and line 139 reads it back. The PATCH request gets to the codec as a raw `JsValue`: `UpdatePanelRequest.config: Option[JsValue]` (PanelProtocol.scala:119) goes to `ResolvedPanelPatch.configPatch` (PanelServiceHelpers.scala:44), then `PanelConfigCodec.applyConfigPatch`, then `ImagePanelConfig.Patch.decode` (ImagePanel.scala:83-89, which handles absent, null, blank and value). Nothing upstream drops `caption`. The tuple omission is the only point where it is lost.
2. **D1 root cause, batch path. A batch config patch carrying only `caption` does reach `ImagePanelConfig.Patch.decode`.** `PanelBatchItem.config: Option[JsValue]` (PanelProtocol.scala:127-133) passes through `PanelBatchWrites.scala:91` unchanged. The batch `fields` list is never used to filter config (git grep finds no `fields.contains` in the panel services). In `PanelMutationRepository.scala:139-158`, `item.config.foreach` calls `applyConfigPatch(rowToDomain(row), configJson)`, which reaches the `ImagePanel` arm (PanelConfigCodec.scala:93) and so `ImagePanelConfig.Patch.decode`. With only `caption`, url and fit decode to `None` (leave), so `applyPatch` keeps them. The write at lines 155-157 uses the same tuple, so D1 fixes both paths with one edit.
3. **Other write paths that touch panel config columns.** None of them uses a different column list:
   - Duplicate: `PanelMutationRepository` copies the whole row (`source.copy(...)`, `table += newRow`).
   - Create, batch create and snapshot restore: these insert through the full `*` projection.
   - Group membership: `PanelGroupDbio` writes `group_config` only, which is a group-specific write.
   - Patch-set apply and undo: these go through `PanelService` and the same PATCH path. `PatchSetUndoInverse.optionalConfigFieldNames` already adds an explicit `caption: null` for image panels (lines 52-56), so undo of a caption set will also work once D1 lands.
   - Proposals apply: creates panels through the insert path. `DashboardApplyProposalConfigSpec:62-72` already asserts a created caption.
   - `PanelRepository.replace`: named in the tuple's doc comment and in the base `panel-batch-update` spec, but it no longer exists (`git grep "def replace"` finds nothing in persistence/panels).
4. **D2 feasibility.** The project uses Slick 3.5.2 (backend/build.sbt:286). `Table#create_*` (an `Iterable[FieldSymbol]` that DDL generation uses) enumerates the `*` projection's columns, including this HList `mapTo` shape. The tuple's columns can be pulled from `TableQuery[PanelTable].map(configColumnsOf).toNode` by collecting `Select(_, FieldSymbol)`. Arithmetic check: `*` has 20 columns. The 9-name allow-list plus the 11-column tuple after D1 adds up to 20. On main the guard goes red on exactly `image_caption`. Removing any other tuple column also goes red, so the guard can fail. The fallback (explicit list plus `PanelRow.productArity == 20`) can also fail, because adding a `PanelRow` field changes the arity.
5. **Spec deltas against HEL-1566's conventions** (archive 2026-12-17-default-chart-rendering/design.md:17-25, 173-185). Absent leaves the value alone, `null` clears it, and an unset value is omitted on the wire. The `image-panel-type` MODIFIED requirement matches the base header "Image panel caption round-trips through the panel API" (base spec line 148). It keeps every base scenario and adds read-back, replace and blank-clear scenarios. The conventions are followed.
6. **AC coverage.**
   - AC1 is covered by D1, D3 and tasks 1.2 and 2.1.
   - AC2 is covered by D3 and task 1.2. There are no existing route-level image PATCH specs for `imageUrl`/`imageFit`: `PanelContentOwnershipSpec` covers markdown `content` and image create only. D3's "else add a new spec beside it" fallback therefore applies.
   - AC3 is covered by D5, task 3.4 and the D2 guard.
7. **helio-mcp seam.** `helio-mcp/src/helioApi/panels.ts:105-106` `updatePanel` sends `patch` verbatim. `writeEdits.ts:60` documents the null-or-blank clear, and the backend decode does the same.
8. **No placeholders, TBDs or deferred decisions** in proposal, design or tasks. No migration is needed: the column exists since V59.

### Verdict: CONFIRM

### Non-blocking notes

1. **Factual correction in design.md Context, bullet 3, and proposal.md "Why".** Both say the 200 body is built "from the in-memory domain value, so the 200 body shows the new caption." The code does not do that:
   - PATCH re-reads the row after the write (`PanelPatchOps.scala` `result <- byId.result.headOption`).
   - Batch re-selects too (`PanelMutationRepository` `.andThen(table.filter(_.id inSet panelIds.toSet).result)`).
   So the PATCH response today should also show the OLD caption, and the red run will likely fail on the response assertion as well as the read-back. The Risks line about existing specs that assert only the PATCH body is also off: there is no route-level caption PATCH spec at all (the backend caption tests are `PanelSpec` decode and `PanelRowMapperSpec`). This does not change the fix. Record what the red run actually shows instead of the predicted body.
2. **Spec delta shape for `panel-batch-update`.** proposal.md says the existing parity requirement "gains a guard", which reads as a MODIFIED change to "Config-patch batch updates persist every typed-config column". The delta instead ADDs a new requirement, and its "every typed-config column ... MUST be written" clause repeats the base requirement. Making it a MODIFIED change to the base requirement would also let it drop the stale `PanelRepository.replace` reference, since that method no longer exists. The tuple's doc comment in PanelRepository.scala names `replace` too; fix it during D1's doc-comment update.
3. **D4 scope.** `helioApi/panels.ts` forwards `patch` verbatim, but a strip or omission could just as easily happen in the tool layer (`helio-mcp/src/tools/writeEdits.ts`, the `update_panel` handler). Check that file too.
4. **AC3 list (D5).** List the `text` panel's `content` with markdown's, because both use the `content` column. Also record the write-path sweep from item 3 above (duplicate, create, snapshot restore, group membership, patch-set apply and undo, proposals apply) as "checked" in the PR body. The driver brief asks for that list.
5. **File length.** `PanelRepository.scala` is 388 lines on main. D1 adds about 2-3 lines. Keep it at or under about 400, or split it as Fix-in-PR requires.

### Change Requests
None.
