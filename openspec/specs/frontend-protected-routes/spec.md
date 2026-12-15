## Purpose
Defines the frontend's authenticated-route protection: the ProtectedRoute component's behavior across auth states, which application routes it wraps, and redirect behavior for already-authenticated users visiting public auth pages.

## Requirements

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

### Requirement: App routes wrapped with ProtectedRoute
All existing application routes (`/home`, `/dashboards`, `/dashboards/:id`, `/sources`, `/pipelines`, and
`/pipelines/:id`) SHALL be nested inside `ProtectedRoute`. The `/login` and `/register` routes SHALL remain outside
`ProtectedRoute` (public).

#### Scenario: Dashboard route is protected
- **WHEN** an unauthenticated user navigates to `/home` or `/dashboards`
- **THEN** they are redirected to `/login`

#### Scenario: Sources route is protected
- **WHEN** an unauthenticated user navigates to `/sources`
- **THEN** they are redirected to `/login`

#### Scenario: Login route is public
- **WHEN** an unauthenticated user navigates to `/login`
- **THEN** the login page is rendered without a redirect

#### Scenario: Register route is public
- **WHEN** an unauthenticated user navigates to `/register`
- **THEN** the registration page is rendered without a redirect

#### Scenario: Pipelines list route is protected
- **WHEN** an unauthenticated user navigates to `/pipelines`
- **THEN** they are redirected to `/login`

#### Scenario: Pipeline detail route is protected
- **WHEN** an unauthenticated user navigates to `/pipelines/:id`
- **THEN** they are redirected to `/login`

### Requirement: Already-authenticated users are not shown login/register pages
When `auth.status` is `'authenticated'`, navigating to `/login` or `/register` SHALL redirect the user to `/home`.

#### Scenario: Authenticated user visits /login
- **WHEN** `auth.status` is `'authenticated'` and the user navigates to `/login`
- **THEN** the browser is redirected to `/home`
