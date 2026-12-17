## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: the added revocation (D6, its effects on D5 and D12, AC7, AC8, the two specs, tasks 3.7 to 3.12) and whether round 3 is
resolved. Reviewed the uncommitted artifacts on top of `baaa787767730b5da3c7efa7a273f02d73d1a89a`; code was read at that commit
where the executor's edits differ. By reading only: no build, test, server or database was run. The lock findings follow from
PostgreSQL's locking rules and are not reproduced.

### What I verified (with evidence)

**Change request 1 of round 3 is resolved.**

| Path | Order in which it locks rows | Evidence |
| --- | --- | --- |
| Reset | user `FOR UPDATE`, all the user's tokens, then by cascade their `pipeline_runs` rows and families | D6; `EmailLinkTokenRepository.consume`; V74, V147 |
| `DELETE /api/tokens/:id` | one token, then its runs and families by the same cascade | `ApiTokenRepository.revoke` |
| Family create, rotate, and the reuse path | user `FOR KEY SHARE` first (new) | D6; `McpRefreshFamilyRepository` |
| Token create | user `FOR SHARE`, session check, insert | D6 |

- Reset against revoke: cascade triggers fire only after the `DELETE` has locked every token row. While the reset waits for the
  token that a revoke holds, it therefore holds no family or run row the revoke still needs. No cycle.
- Counting the families first is a plain read and takes no row lock, so it does not bring the old order back.
- The reuse path locks family, then token, against the stated order. That is safe against a reset, because `FOR KEY SHARE`
  conflicts with the reset's `FOR UPDATE`, so the two never overlap.
- Two resets of one user wait for each other on the user row.
- `DbContext` sets no isolation level, so statements run at READ COMMITTED: each statement after the lock wait sees what the
  reset committed. The three-statement rule for token creation is right.
- Transactions that hold a `pipeline_runs` row cannot close a cycle through `users`: the guarded snapshot writes
  (`RunSucceededWritesChain`) insert only into tables without a foreign key to `users` (V115, V116), and terminal, heartbeat and
  reaper updates change no foreign key column.
- Task 3.8 now asks for the revoke interleaving, red with the families deleted first. It can be built: lock the token row on a
  second connection, start the reset, then delete the token there.

**Notes of round 3.** 1 (grants to others), 2 (completion links in spec and non-goals; 1 h default and 24 h maximum match
`ConnectorCompletionService`), 3 (accepted window), 4 (field naming) and 5 (session hash, separate statements) are in the
artifacts. 6 to 9 are only partly there, see the notes below.

**Coverage.** AC7 and AC8 each trace to a requirement, scenarios and tasks 3.8 to 3.12. D5, D6, D12, proposal, ticket and both
spec deltas agree. `ApiTokenService.create` is still the only creator of tokens, and `api_tokens` is deleted only by the
revoke and the reuse path today.

### Verdict: CONFIRM

### Non-blocking notes

1. **The accepted `pipeline_runs` window is described as smaller than it is.** The insert can start at any moment between the
   reset's lock on the user and its token delete. It then holds the token and waits for the user, and the reset runs into it.
   That is a few statements, not "inside one statement". The outcome is still acceptable: the insert normally started waiting
   first, so it is normally the side aborted, and it was using a token that is being revoked. Correct the sentence.
2. **One more accepted case to name.** The cascade's `SET NULL` updates several `pipeline_runs` rows. The heartbeat stamp, the
   reaper and run retention also change several rows per statement, in no fixed order, so a rare deadlock is possible there.
   Revoking a token has the same exposure today. The reset rolls back and the link still works.
3. **The `helio_privileged` spec needs a token, a family and a `pipeline_runs` row with `triggered_by_token_id` set** (round 3,
   note 7). Neither D12 nor task 3.8 says so; without them that spec never runs the cascades.
4. **V161 is edited after it was applied to the lane database** (round 3, note 6). Recreate `helio_hel1716`, and update the
   list of statements in the file's header comment.
5. **Give the refused token creation its own text.** `ServiceError.Unauthorized()` defaults to "Invalid email or password".
   Pass "Unauthorized", as `AuthDirectives` answers, and write no `token.create` audit row.
6. **The spec says the session exists "at the moment of the insert".** A plain read leaves a gap for a logout between check and
   insert. Reading the session row `FOR KEY SHARE` closes it and keeps the order user, then session. It does not matter for a reset.
7. **The family count can be one too high** when a revoke commits while the reset waits. Harmless for an audit row.
8. **Task 3.9:** the existing check at `ResetPasswordPage.test.tsx:76` also matches a sentence with the new meaning, so assert the
   new text (round 3, note 8).
9. **Task 3.11:** "existing tests may already prove it" is not true for a code of a client without the refresh grant, according
   to round 3, note 9. Write that one.
