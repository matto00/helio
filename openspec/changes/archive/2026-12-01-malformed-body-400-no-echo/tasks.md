## Tasks

### Tests (red first)

- [x] 1.1 Write `MalformedBodyNoEchoSpec` (design.md D6) covering every listed route mechanism, body AND header scan
- [x] 1.2 Write the handler unit spec (D6 list, including the mixed-rejection precedence cases) and the D3b curated-guard source-scan spec
- [x] 1.3 Run them on unmodified main code; commit the red output as `.txt` under the change's `evidence/` before any fix

### Backend

- [x] 2.1 Add `BodyDecodeErrors.clientMessage` (D1) and `curatedDecodeError`/`CuratedDecodeMarker`/`isCurated`, promote `jsonKindName` (D3)
- [x] 2.2 Rework `topLevelRejectionHandler` per D2 (map the rejection list, then the unchanged default; 413 untouched)
- [x] 2.3 Replace `e.getMessage` at the (b) catch sites: SourcePreviewRoutes, DataSourceRoutes, SourceRoutes, ConnectorEntityRoutes
- [x] 2.4 Replace `getMessage` at the (c) sites: PanelConfigCodec.safe, PanelAppearance, ProposalPanelSupport (:96, :99), PatchSetApplyResolvers; leave PanelService:341
- [x] 2.5 Audit every request-path `deserializationError`/`DeserializationException(` site (D3): convert, rewrite or leave; list each file in the PR
- [x] 2.6 `PipelineProtocol` roots: curated `roots is required` instead of `obj.fields("roots")`
- [x] 2.7 RequestValidation: drop the quoted value from the four enum messages (D4a)
- [x] 2.8 Leave ConnectorCompletionRoutes' scoped handler byte-identical (D5)
- [x] 2.9 Apply D3a (eight variable-argument sites) and D4b (UserPreferencesRoutes, DashboardTabsPrefs, ProductEventRegistry key/name echoes), incl. OutputPanel validateList/duplicateIdCheck

### Tests (green + mutations)

- [x] 3.1 New specs green; update only existing assertions that required echoed input, naming each in the PR
- [x] 3.2 Run mutations M1-M16 (D6), each red; commit the outputs as `.txt` evidence
- [x] 3.3 Run the affected existing backend specs (panels, patchsets, proposals, sources, connectors, completion, pipelines create) in shards under the timeout
