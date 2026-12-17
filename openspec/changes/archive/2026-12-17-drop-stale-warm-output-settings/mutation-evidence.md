# Mutation evidence (task 4.2)

Each production change below was reverted in turn (the mutated line was tagged `// MUTATION Mn`, then removed with `git checkout`). The named tests failed with the mutation and pass on the real code. Output listed is the jest failure list from that run (test names, not a full runner dump).

| Mutation | Change | Tests that went red |
| --- | --- | --- |
| M1 | `isWindowFresh` ignores the settings time (window rule off) | 9 of 13 in `warmOutputSettings.test.ts`: both `isWindowFresh against an Output's settings time` tests, both `restoreFromMemory: window rule` tests, and the panel-scope, tab-save, someone-else, floor and restamp-order `applyWarmEntry` tests |
| M2 | `isMetaCurrent` returns true whenever the metadata has an `updatedAt` (metadata rule off) | 4: tab-save counts, someone-else drops only that Output, metadata saved after window captured, the floor |
| M3 | `knownSettingsAt` ignores the local registry | 5: tab-save in `applyWarmEntry`, `isWindowFresh` and `restoreFromMemory`; floor; restamp order |
| M4 | `applyWarmEntry` seeds metadata unconditionally (step 3.4 off) | 4: tab-save counts, someone-else, metadata after window, floor |
| M5a | `evictOutputsSettingsNewerThan` never evicts | 3: both D3a tests in `outputMetaCache.settings.test.ts` and `refreshChangeSignals.test.ts` "evicts the held metadata ..." |
| M5b | scoped `fetchedAt` stamped when the read finishes, not starts | 1: D3a "a per-panel (scoped) entry ... compared with the instant its read STARTED" |
| M5c | `seedOutputMeta` overwrites a newer held entry | 2: both D3b tests |
| M6 | `updateOutput` does not call `noteOutputSettingsSaved` | 3: D4.1 "records the response's own updatedAt and writes through", "never lets an older response lower a newer recorded time", `outputMetaCache.test.ts` "an update then a remount renders the edited config ..." |
| M6b | write-through hook never registered | 3: D4.1 records/writes through, D4.2 saveDraft, the `outputMetaCache.test.ts` remount test |
| M7 | `saveDraft` records nothing | 1: D4.2 "records every Output of the saved definition from the response ..." |
| M8a | `applyPatchSet` records nothing | 2: D4.3 per-id apply and floor-fallback apply |
| M8b | `undoPatchSet` records nothing | 2: D4.3 undo restoring an Output, undo floor fallback |
| M9 | `refreshListsForEdits` sets no floor | 1: D4.4 "all ... sets the floor" |

Cycle 2, against the running app (`hel2172-warm-output-settings-draft.spec.ts`):

| Mutation | Change | Result |
| --- | --- | --- |
| M7-e2e | `saveDraft` records nothing | both draft tests red (A keeps showing the old note after the in-app open) |
| M8b-e2e | `undoPatchSet` raises no floor | the draft Undo test stayed GREEN: `undoPatchSet`'s `invalidateAll()` already forces the in-session metadata re-read, so this e2e is not sensitive to the floor. The floor is guarded by the jest D4.3 cases (M8b above). |

Not mutated here: the backend field (2.1). Its red is `red-backend.txt` (5 of 17 fail with `key not found: settingsUpdatedAt` before the field existed); the same 17 tests pass with it.
