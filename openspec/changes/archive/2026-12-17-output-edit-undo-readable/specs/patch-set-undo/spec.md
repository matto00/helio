## MODIFIED Requirements

### Requirement: A structurally-unrecoverable delete edit SHALL refuse the whole undo, never a partial restore
Before restoring anything, undo SHALL treat a journaled `delete` edit whose kind has no restoring
create API (`dashboard`/`dataSource`/`dataType`/`pipeline`/`output`) as a Phase-1 blocker, identically to a
conflict — refusing the entire undo rather than restoring the application's other edits while leaving
that one unrestored.

#### Scenario: An application containing an unrecoverable delete-kind refuses the whole undo
- **WHEN** `POST /api/patch-sets/:id/undo` is called on an application that includes a `pipeline`
  delete edit
- **THEN** the call is rejected, naming that edit as structurally unrecoverable, and every resource
  in that application — including ones an update/create edit touched — remains unrestored

#### Scenario: An application containing an Output delete refuses the whole undo
- **WHEN** `POST /api/patch-sets/:id/undo` is called on an application that includes an `output` delete edit
- **THEN** the call is rejected with a conflict naming that edit as unrecoverable, nothing is restored, and the
  reason text does not contain `target.kind`

### Requirement: Restored Output configs SHALL NOT reintroduce V117-repaired dead config keys
Whenever a patch-set undo or mid-apply rollback writes a previously captured Output config back to storage, the
backend SHALL first apply the same rename/drop mapping that migration V117 applies (HEL-1387), so the written config is
exactly what V117 would have produced from the config being written (the captured config, written whole and never
merged with the stored config, for an undo recreate, an Output update undo and a mid-apply rollback). The journal
itself SHALL NOT be rewritten.

#### Scenario: Undoing a pre-V117 step delete renames a dead metric label
- **WHEN** a `pipelineStep` delete journaled with a bound metric Output whose config holds `"metricLabel": "Revenue"`
  and no `label` is undone
- **THEN** the recreated Output's config holds `"label": "Revenue"` and no `metricLabel`

#### Scenario: Dead keys with no live equivalent are dropped on restore
- **WHEN** the journaled config of a restored table Output holds `tableDensity` and `columnWidths`
- **THEN** the recreated Output's config holds neither key and every other key is unchanged

#### Scenario: A non-null live key is never overwritten on restore
- **WHEN** the journaled config of a restored metric Output holds both `"label": "Live"` and `"metricLabel": "Old"`
- **THEN** the written config holds `"label": "Live"` and no `metricLabel`

#### Scenario: The restore mapping matches V117 exactly
- **WHEN** any Output kind and config is passed through V117's repair and through the restore-time normalisation
- **THEN** both produce the identical config

## ADDED Requirements

### Requirement: Undo of an Output update SHALL restore the Output's previous name and settings
Undo SHALL restore an `output` `update` edit's target to the name and config captured immediately before the apply,
and SHALL refuse the whole undo as a conflict when that Output's name or config changed, or the Output was removed,
since the apply.

#### Scenario: An Output rename and settings change are undone
- **WHEN** a patch set that renamed an Output and changed its config was applied, and nothing changed that Output since
- **AND** `POST /api/patch-sets/:id/undo` is called
- **THEN** the response reports that edit `restored` and the Output has its pre-apply name and config again

#### Scenario: A config key the apply added is gone after the undo
- **WHEN** an applied patch set added a top-level config key the Output's stored config did not have before
- **AND** `POST /api/patch-sets/:id/undo` is called
- **THEN** the Output's stored config equals its pre-apply stored config exactly, without the added key

#### Scenario: A mid-apply rollback of an Output update restores the config exactly
- **WHEN** a patch set updates an Output (adding a top-level config key) and a later edit in the same set fails
- **THEN** the rollback leaves the Output's name and stored config equal to their pre-apply values exactly

#### Scenario: An Output edited since the apply refuses the undo
- **WHEN** an Output updated by an applied patch set was renamed by something else afterwards
- **AND** `POST /api/patch-sets/:id/undo` is called
- **THEN** the call is rejected as a conflict and the Output keeps its current name and config

### Requirement: The UI SHALL offer Undo only when the patch set can be undone, and SHALL never show internal kinds
After an apply, the UI SHALL offer the Undo action only when every edit in the applied set is of a kind and operation
undo supports; otherwise it SHALL say in plain words that Undo isn't available and why. When the server refuses an
undo, the UI SHALL say nothing was undone and SHALL keep the reason's human detail (the names of the panels, Outputs,
alert rules or sources that block it, and what to do), but SHALL NOT show an edit number, an internal kind or
operation name, an id, or `target.kind`; a reason that cannot be shown without one SHALL be replaced by a plain
sentence. This holds in the assistant conversation and on the patch-set review page.

#### Scenario: A set that deletes an Output offers no Undo
- **WHEN** a patch set that deletes an Output is applied from the assistant conversation or the review page
- **THEN** the confirmation has no Undo action and states that removing an Output can't be undone

#### Scenario: A refused undo keeps the blocking panel's name and drops internal tokens
- **WHEN** the user presses Undo and the server refuses because a panel titled "Sales" on dashboard "Q3" was added to
  an Output the set created
- **THEN** the UI says nothing was undone and shows "Sales" and "Q3" and the instruction to remove or rebind them,
  without `edit 0`, `(output create)`, or `target.kind`

#### Scenario: A refused undo whose reason carries an id shows a plain sentence
- **WHEN** the server refuses because a panel the set updated was changed since (its reason names the panel by id)
- **THEN** the UI says nothing was undone because something the change touched was edited or removed since, with no id,
  `edit 0`, or resource kind identifier such as `dataSource` or `pipelineStep`
