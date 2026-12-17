## MODIFIED Requirements

### Requirement: Image panel caption round-trips through the panel API

The `PATCH /api/panels/:id` endpoint SHALL accept an optional `caption` field (string or null) on image
panels and persist it. Absent `caption` SHALL leave the stored value unchanged; a `null`, empty, or
whitespace-only `caption` SHALL clear it (stored as SQL `NULL`). An image panel response's `config`
SHALL include `caption` when a caption is set and SHALL omit `caption` when it is unset, following the
in-repo spray-json `None`-omission convention (fields are absent, not `null`; see
`collection-panel-type`). Because the panel response carries a per-subtype nested `config`, panels of
other types carry no `caption` field at all. The caption SHALL be carried through panel duplication and
dashboard export/import. A subsequent read of the panel (a fresh GET, or the dashboard export) SHALL
return the same caption the PATCH response returned; a PATCH response that reports a caption the store
does not hold is a defect.

#### Scenario: PATCH sets a caption on an image panel
- **WHEN** a PATCH request is sent with `caption: "Source: NASA"` on an image panel
- **THEN** the response `config` includes `caption: "Source: NASA"`
- **AND** a subsequent read of the panel returns `caption: "Source: NASA"`

#### Scenario: PATCH replaces an existing caption
- **GIVEN** an image panel with `caption: "Old caption"`
- **WHEN** a PATCH request is sent with `config: { imageUrl: B, caption: "New caption", imageFit: "cover" }`
- **THEN** a subsequent read of the panel returns `caption: "New caption"` and `imageUrl: B`

#### Scenario: PATCH without a caption leaves it unchanged
- **WHEN** a PATCH request omits the `caption` field on an image panel with an existing caption
- **THEN** the panel's existing `caption` is preserved in the response `config`
- **AND** a subsequent read of the panel returns the existing `caption`

#### Scenario: PATCH with null caption clears it
- **WHEN** a PATCH request is sent with `caption: null` on an image panel that had a caption
- **THEN** the response `config` omits `caption`
- **AND** a subsequent read of the panel omits `caption`

#### Scenario: PATCH with a blank caption clears it
- **WHEN** a PATCH request is sent with `caption: "   "` on an image panel that had a caption
- **THEN** a subsequent read of the panel omits `caption`

#### Scenario: A non-image panel config carries no caption field
- **WHEN** a panel whose type is not `image` is retrieved
- **THEN** its `config` contains no `caption` field

#### Scenario: Duplicating an image panel copies its caption
- **WHEN** an image panel with `caption: "Fig. 1"` is duplicated
- **THEN** the duplicate's `caption` is `"Fig. 1"`
