## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Scope: the added revocation (D6, its effects on D5 and D12, AC7, AC8, the new spec requirements, tasks 3.7 to 3.12).
Reviewed the uncommitted artifacts on top of `baaa787767730b5da3c7efa7a273f02d73d1a89a`. By reading only: no build, test,
server or database was run, so the deadlock findings below follow from PostgreSQL's lock rules and are not reproduced.

The revocation design is sound except for one thing: it deletes the two tables in an order that can deadlock with the
existing "revoke token" route. The fix is one line of design and one statement less.

### What I verified (with evidence)

| Claim | Result | Evidence |
| --- | --- | --- |
| Credential table is complete | yes for credentials | I listed every `CREATE TABLE` and every table that references `users`. No other table, signed value or cache logs a person in to Helio. One other lasting access path exists (note 1) |
| Deleting the token ends the MCP connection | yes | helio-mcp stores nothing; code, access and refresh seals all hold the PAT (`provider.ts`); V147 cascades the families |
| No backend cache | yes | `AuthDirectives.resolveIdentity` and `confineScopedToken` query by hash on every request |
| helio-mcp 5 minutes | yes | `httpConfig.ts:30` is 300 s. `LivenessCache.isFresh` never extends the time. Only `live` is cached. Tool calls carry the PAT to the backend |
| Unused authorization code | yes | With the refresh grant: create gets `401`, so `invalid_grant`. Without it: a sealed token whose first `/mcp` call has a new cache key, so `checkPat` runs and answers `401`. If the reset lands between authentication and create, the backend answers `404` and helio-mcp hands out an access token only, which also gets `401` |
| Token creation in flight | guard is right | `ApiTokenService.create` is the only creator. `FOR SHARE` conflicts with the reset's `FOR UPDATE` (`lockUser`), and the later statements take a fresh snapshot, so the session is seen as gone |
| Refresh family create or rotate in flight | guard is right | `FOR KEY SHARE` also conflicts with `FOR UPDATE`. Afterwards create selects no token and rotate finds no family (`404`, which the client maps to `invalid_grant`). The reuse path's token delete is covered too |
| Locks on `users` from the app pool | allowed | The app pool uses the migration role, which owns the tables; `users` and `user_sessions` have no row-level security |
| Running as `helio_privileged` | yes | V34 gives BYPASSRLS, V38 the default grants, D12 the explicit ones. Cascades and `SET NULL` run as the table owner with forced row security off, so `pipeline_runs` needs no grant |
| Failure and refused links | yes | One `withSystemContext` transaction; a refused link never reaches `onConsumed` |
| Share links kept | stated honestly | `ShareTokenValidator` is consulted only by `AclDirective` for `PublicDashboardRoutes`, one dashboard per link |
| Connector completion links kept | honest in D6 only | They fill in one pending connector and never replace a stored secret (`isPending` check). Spec and proposal do not mention them (note 2) |

AC7 and AC8 are each covered by a requirement, a scenario and a task (3.8 to 3.12).

### Verdict: REFUTE

### Change Requests

1. **Delete the tokens, not the families first (design D6, first sentence, and "Lock order").**
   - D6 orders "delete the user's `mcp_refresh_families`, then all their `api_tokens`". That locks the family row, then the
     token row.
   - `DELETE /api/tokens/:id` (`ApiTokenRepository.revoke`) locks them the other way round: the token row, then the family
     through the cascade. It takes no lock on `users`, so "users first" does not protect it.
   - A user who revokes a connector token while a reset runs can therefore deadlock. PostgreSQL aborts one side: the reset
     fails with a server error, or the revoke does. D6 says the order is safe and discusses only create and rotate.
   - Fix: after the `users` lock, count the families, then run the single `api_tokens` delete and let the cascade remove
     them. Both paths then go token, then family. The count is exact, because create and rotate wait on the `users` lock.
   - Correct the "Lock order" paragraph to name the revoke route.
   - Add to task 3.8 an interleaving spec: a revoke holds the token row of a connection, the reset starts, the revoke goes on
     to commit; both succeed. It must be red with the families deleted first.

### Non-blocking notes

1. **A lasting access path that the table leaves out.** `resource_permissions` grants to other accounts survive a reset,
   like share links. They are not credentials of this user, so keeping them is right, but add a row so the table is complete.
2. **Say that connector completion links are kept in the spec as well**, and in the proposal's non-goals. Their lifetime is
   1 hour by default but an operator can raise it to 24 (`ConnectorCompletionService.maxExpiry`); D6 says "1 h".
3. **A second, much smaller deadlock window remains; record it as accepted.** A run started with a token inserts one
   `pipeline_runs` row whose foreign keys lock the token and then the user (V74 before V124), while the reset locks the user
   and then the token. The window lies inside one statement. If it hits, the reset rolls back and the link still works.
4. **The audit count of "MCP connections" is a count of refresh families.** A client without the refresh grant has none, so
   its connection shows up only under access tokens. Name the field accordingly.
5. **The route must hand the calling session to the service.** `AuthenticatedUser` carries no session identity, so
   `ApiTokenRoutes` has to pass the cookie's hash. Keep lock, session check and insert as separate statements: in one combined
   statement the session check could use the snapshot from before the wait.
6. **V161 is already applied in the lane database.** Editing it changes its checksum, so recreate `helio_hel1716`.
7. **The `helio_privileged` spec should include a `pipeline_runs` row with `triggered_by_token_id` set**, so the `SET NULL` path
   runs without a superuser.
8. **Copy that is wrong today and must change in 3.9:** `PasswordResetMessages.noticeBody` ("keep working", and the advice to
   revoke unknown tokens) and `ResetPasswordPage.tsx:129`. The check at `ResetPasswordPage.test.tsx:76` matches the old
   sentence as well as a new one, so assert the new meaning. For "if this was not you", share links are what is left to review.
9. **Task 3.11:** `refreshFlow.test.ts:149` and `:257` already cover a code and a refresh token over a dead PAT, and
   `httpApp.test.ts:135` a revoked access token. Only the code of a client without the refresh grant looks untested.
