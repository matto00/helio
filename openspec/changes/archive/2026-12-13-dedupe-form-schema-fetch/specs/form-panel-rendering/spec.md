## MODIFIED Requirements

### Requirement: The renderer loads the declared schema and surfaces its loading and failure states

Rendering requires the bound dataset's declared schema. When the signed-in user is the form's owner the renderer SHALL
load it from the dataset's schema route; otherwise it SHALL load only the form's bound field declarations from the
panel's form-schema route and SHALL NOT request any `/api/data-sources/*` route. While it loads, the panel body SHALL
show a loading state; if it cannot be loaded, the panel body SHALL show an inline error with a retry action rather than
rendering fields from the config alone. Each form panel SHALL request its schema at most once per dashboard load, in
every build, including the development build's React.StrictMode mount, unmount and remount; it SHALL request it again
only when the panel's bound source, the panel itself or the viewer's
ownership of the form changes, when the user activates the retry action, or on a new dashboard load. A failed request
SHALL never be reused.

#### Scenario: Schema fails to load
- **WHEN** the declared schema request fails
- **THEN** the panel body shows an error with a retry action and no field controls

#### Scenario: A non-owner's form loads its schema through the panel
- **WHEN** a dashboard editor who is not the form's owner opens a dashboard with a form panel
- **THEN** the form's fields render from the panel form-schema response and no `/api/data-sources/*` request is made

#### Scenario: Each form's schema is requested once per dashboard load
- **WHEN** a signed-in user opens a dashboard holding two form panels bound to two different dataset sources, in the
  development build (under React.StrictMode) or in a production build
- **THEN** exactly one schema request is made per form panel (the owner's `/api/data-sources/:id/schema` and no
  `/api/panels/*/form-schema`; a non-owner editor's `/api/panels/:id/form-schema` and no `/api/data-sources/*`), and
  each form renders its fields

#### Scenario: Retry after a failure requests the schema again
- **WHEN** a form's schema request fails (for example, its source was deleted) and the user activates retry
- **THEN** a new schema request is made rather than the failed result being reused
