## MODIFIED Requirements

### Requirement: ProtectedRoute guards authenticated-only pages
The frontend SHALL provide a `ProtectedRoute` component that wraps React Router routes. It SHALL render its children (via `<Outlet />`) only when `auth.status` is `'authenticated'`. When `auth.status` is `'idle'` or `'loading'` it SHALL render a loading indicator, and SHALL add a short text saying the session is still being checked once that has lasted several seconds. When `auth.status` is `'unauthenticated'` it SHALL render `<Navigate to="/login" replace />`. When `auth.status` is `'unavailable'` it SHALL render an error state with a Retry button that runs the session check again, and SHALL NOT redirect. While a check started by that button runs, the error state SHALL stay, with the button disabled and saying it is retrying, instead of the loading indicator.

#### Scenario: Authenticated user sees protected content
- **WHEN** `auth.status` is `'authenticated'` and the user navigates to a protected route
- **THEN** the route's content is rendered normally

#### Scenario: Unauthenticated user is redirected to login
- **WHEN** `auth.status` is `'unauthenticated'` and the user navigates to a protected route
- **THEN** the browser is redirected to `/login` with `replace` so the protected path is not added to history

#### Scenario: Auth rehydration in progress shows loading
- **WHEN** `auth.status` is `'idle'` or `'loading'` and the user navigates to a protected route,
  and the check was not started by the error state's Retry button
- **THEN** a loading indicator is shown and no redirect occurs until the status resolves

#### Scenario: A slow session check explains itself
- **WHEN** the session check is still unresolved after several seconds
- **THEN** the loading indicator is joined by a text saying the session is still being checked

#### Scenario: The session check could not be completed
- **WHEN** `auth.status` is `'unavailable'` on a protected route
- **THEN** an error state with a Retry button is shown, the login form is not, and the URL is unchanged

#### Scenario: Retry succeeds
- **WHEN** the user presses Retry and the session check answers `200`
- **THEN** the button shows that it is retrying while the check runs, and the page the user asked for is then rendered
