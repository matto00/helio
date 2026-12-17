## ADDED Requirements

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
