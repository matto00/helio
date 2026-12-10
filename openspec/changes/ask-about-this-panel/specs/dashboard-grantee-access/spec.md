## MODIFIED Requirements

### Requirement: Grantees can ask about a shared dashboard

A grantee's shell SHALL offer "Ask about this panel" on each Output panel of a dashboard shared with them (the panel's
⋮ menu item on the desktop grid and the panel detail modal's header button, which also serves the phone stack), for
both `viewer` and `editor` roles; Ask is not an owner-only action. The dashboard toolbar SHALL NOT offer "Ask about
this dashboard". Pinning an answer SHALL remain governed by the server's `pin` field.

#### Scenario: Viewer sees the Ask entry

- **WHEN** a viewer grantee opens a shared dashboard
- **THEN** each Output panel offers "Ask about this panel", no "Ask about this dashboard" entry is present, and share,
  delete, duplicate and editing controls remain absent
