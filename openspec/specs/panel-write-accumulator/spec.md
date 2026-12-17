# panel-write-accumulator Specification

## Purpose
TBD - created by archiving change batch-panel-flush. Update Purpose after archive.

## Requirements

### Requirement: Panel field changes accumulate in Redux before flushing
The frontend MUST accumulate panel title and appearance changes in a
`pendingPanelUpdates` map in Redux state rather than dispatching individual
`PATCH /api/panels/:id` calls immediately on each interaction.

#### Scenario: Title change is accumulated
- **WHEN** the user commits a panel title edit (Enter or blur)
- **THEN** the new title is merged into `pendingPanelUpdates[panelId]` in Redux
- **AND** the panel's displayed title updates immediately (optimistic)
- **AND** no `PATCH /api/panels/:id` call is issued at that moment

#### Scenario: Appearance change is accumulated
- **WHEN** the user saves panel appearance settings in PanelDetailModal
- **THEN** the updated appearance is merged into `pendingPanelUpdates[panelId]`
- **AND** the panel's displayed appearance updates immediately (optimistic)
- **AND** no `PATCH /api/panels/:id` call is issued at that moment

#### Scenario: Multiple field changes for the same panel are merged
- **WHEN** the user changes a panel's title and then its appearance before the debounce fires
- **THEN** both changes are present in `pendingPanelUpdates[panelId]` as a merged object
- **AND** the flush sends a single batch entry for that panel containing both field updates

### Requirement: Accumulated panel changes are flushed via batch endpoint on a debounce
The frontend MUST flush the `pendingPanelUpdates` map to `POST /api/panels/updateBatch`
on a 30-second `setInterval` whenever the map is non-empty, using the existing `updatePanelsBatch` thunk.
The timer MUST reset to 30 seconds after any manual "Save now" flush.
The flush lifecycle (interval, dashboard-switch flush, Save-now registration) MUST be owned by a component that is
mounted whenever a dashboard view renders, independent of the grid container width — it MUST NOT be gated on the
desktop grid (≥768px) being mounted.

#### Scenario: Pending updates are sent after 30-second interval
- **GIVEN** one or more panel field changes have been accumulated
- **WHEN** 30 seconds elapses since the last flush (auto or manual)
- **THEN** the frontend dispatches `updatePanelsBatch` with all pending changes
- **AND** `pendingPanelUpdates` is cleared after a successful response

#### Scenario: Accumulating changes does not reset the auto-save timer
- **GIVEN** the 30-second interval is running
- **WHEN** another panel change is accumulated
- **THEN** the interval continues on its current schedule (changes do not extend the timer)

#### Scenario: Failed flush retains pending updates for retry
- **GIVEN** `updatePanelsBatch` rejects (network error or server error)
- **WHEN** the rejection is handled
- **THEN** `pendingPanelUpdates` is NOT cleared
- **AND** the next interval tick retries the flush with the same pending data

#### Scenario: Pending updates are discarded on dashboard navigation
- **GIVEN** there are pending panel updates in Redux
- **WHEN** the PanelGrid component unmounts (user navigates away)
- **THEN** the interval timer is cancelled
- **AND** any un-flushed updates are discarded (no flush on unmount)

#### Scenario: Appearance edit staged at phone width flushes like desktop
- **GIVEN** the grid container width is below 768px (mobile stack is rendered)
- **WHEN** the user saves an appearance (or title) edit in the panel detail modal
- **AND** the 30-second interval elapses (or "Save now" is clicked)
- **THEN** the frontend dispatches `updatePanelsBatch` with the staged changes
- **AND** `pendingPanelUpdates` is cleared after a successful response

#### Scenario: Pending updates survive a shell switch (resize below 768px mid-edit)
- **GIVEN** panel field changes were accumulated while the desktop grid (≥768px) was rendered
- **WHEN** the container width drops below 768px before the next flush (desktop grid unmounts, stack mounts)
- **THEN** the pending updates are NOT stranded — the next interval tick or "Save now" flushes them via
  `updatePanelsBatch`

### Requirement: The batch flush payload covers all accumulated field types
The `updatePanelsBatch` request MUST include all field types present across all pending panels
in a single call, using the `fields` envelope from the `UpdatePanelsBatchRequest` type.

#### Scenario: Fields list is derived from accumulated changes
- **GIVEN** pending updates include title changes for some panels and appearance changes for others
- **WHEN** the flush fires
- **THEN** the request `fields` array contains `["title", "appearance"]`
- **AND** each panel entry in the `panels` array carries only the fields that were changed for it

### Requirement: lastSavedAt timestamp is tracked in panelsSlice
The frontend MUST store a `lastSavedAt: number | null` field in `panelsSlice` state
that is set to `Date.now()` whenever `updatePanelsBatch` fulfills successfully.

#### Scenario: lastSavedAt is updated on successful flush
- **WHEN** `updatePanelsBatch` fulfills
- **THEN** `state.lastSavedAt` is set to the current Unix timestamp in milliseconds

#### Scenario: lastSavedAt starts as null
- **WHEN** the application initializes
- **THEN** `state.lastSavedAt` is `null`

### Requirement: A server panel response never hides a still-pending staged edit

When a single-panel save response (a typed subtype save such as output controls, text, markdown, image, divider or
form content, or a title/appearance PATCH) or a batch save response replaces a panel in the client's panel list, the
client SHALL re-apply that panel's still-pending staged update on top of the server copy, using the same shallow
appearance merge used when the edit was staged. The staged update SHALL remain pending and SHALL be sent by the batch
flush exactly once; the subtype save request SHALL NOT carry staged title or appearance fields.

#### Scenario: Staged title survives an output-controls save in the same modal save
- **WHEN** the user edits a panel's title and its output controls in the panel detail modal and saves
- **THEN** the panel shows the new title immediately, after the output-controls save response arrives, and after
  the batch flush completes

#### Scenario: Staged appearance key survives a subtype save without losing stored keys
- **WHEN** a staged appearance patch changes only `background` and a subtype save response then replaces the panel
- **THEN** the panel shows the staged `background` and keeps every other appearance key from the server copy

#### Scenario: Staged fields are flushed exactly once
- **WHEN** the batch flush runs after a modal save that staged a title and saved output controls
- **THEN** exactly one batch request carries the staged title, the output-controls request carries no title or
  appearance, and no later flush re-sends the title

#### Scenario: A panel with nothing staged takes the server copy verbatim
- **WHEN** a subtype save response arrives for a panel with no pending staged update
- **THEN** the local panel equals the server copy

### Requirement: A staged edit for a panel that no longer exists never blocks other panels' saves

The client SHALL drop a panel's staged update from the pending batch when that panel no longer exists:
- when its own delete succeeds;
- when a complete read of a dashboard's panel list, made while the loaded panel items belong to that dashboard, no
  longer returns a panel that was in those items;
- when a batch save answers `404` and a complete fresh read of the panel list of the dashboard that batch was sent
  for no longer returns a panel that was both in the failed batch and in that dashboard's loaded items.

A read is complete only when it returns fewer panels than the page limit the client requested. A failed delete, an
incomplete read, or a failed recovery read SHALL drop nothing. Staged updates for panels that still exist, and staged
updates of any other dashboard, SHALL be kept and sent by the next batch flush.

#### Scenario: Deleting one edited panel lets the other edited panel save
- **WHEN** the user stages a title change on panels A and B, deletes A with its own Delete action, and saves
- **THEN** the batch request carries only B's update, the save succeeds, and B's new title survives a reload

#### Scenario: A delete through an applied change set has the same result
- **WHEN** the user stages a title change on panels A and B and an applied change set deletes A, after which the
  loaded dashboard's panel list is read again without A
- **THEN** A's staged update is dropped, B's is kept, and the next save carries only B's update and succeeds

#### Scenario: A failed delete keeps the staged edit
- **WHEN** the user stages a title change on panel A and the delete of A fails
- **THEN** A stays on the dashboard with its staged title, and the next save sends it

#### Scenario: A panel deleted by another client
- **WHEN** a batch save for dashboard X answers `404` because one of its panels was deleted elsewhere
- **THEN** the client reads X's panel list once, drops only the staged updates of panels that were in the failed
  batch, in X's loaded items and absent from the complete fresh list, keeps every other staged update, and the next
  save sends the rest

#### Scenario: A partial panel-list read drops nothing
- **WHEN** a panel-list read returns as many panels as the requested page limit
- **THEN** no staged update is dropped

#### Scenario: Staged edits of another dashboard are never dropped by a 404 recovery
- **WHEN** a batch save for dashboard X answers `404` while staged edits of dashboard Y are also pending
- **THEN** Y's staged updates are kept

#### Scenario: A failed recovery read drops nothing
- **WHEN** a batch save answers `404` and the recovery read of the panel list fails
- **THEN** no staged update is dropped and the failure stays visible

#### Scenario: A 404 that names no missing panel keeps every staged edit
- **WHEN** a batch save answers `404` and every pending panel is still in the fresh panel list
- **THEN** no staged update is dropped and the failure stays visible
