## MODIFIED Requirements

### Requirement: Kept drafts end with the session
Kept pipeline drafts SHALL be removed from the tab whenever the app treats the session as ended: an explicit logout,
an API call returning `401` because the session expired, or a page load whose session check answers `401`,
or a sign-in that succeeds while the load's session check is still unresolved.

#### Scenario: Session expires while a draft is kept
- **WHEN** a kept draft exists for a pipeline and an API call returns `401` (not an `/api/auth/me`, `/api/auth/mfa` or `/api/auth/login` call)
- **THEN** no kept draft remains in the tab's storage, and the next user who signs in does not see it

#### Scenario: Session expired before a reload
- **WHEN** a kept draft exists, the session expires, and the tab is reloaded
- **THEN** the kept draft is removed when the load's session check answers `401`, before anyone signs in again

#### Scenario: Another user signs in over an unresolved session check
- **WHEN** a draft is kept, the tab reloads, the session check gets no answer, and a user signs in
- **THEN** the kept draft is removed before that user's app renders

#### Scenario: A temporary failure keeps the draft
- **WHEN** a draft is kept, the tab reloads, and the session check fails without a `401`
- **THEN** the kept draft is still there when a retry signs the user back in
