## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 043285d28bd82618cf70fbe8ed1ab85353d04cb0. The change dir is untracked, so I read the artifacts from the worktree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/rls-harness-execute-grants/HEL-1915`.
- **Round-1 CR1 (helio_privileged EXECUTE lines): resolved.**
  - Proposal "What Changes" now removes only `GRANT EXECUTE ... TO <test role>` and says the `helio_privileged` lines stay.
  - D4a keeps the six files' `helio_privileged` lines.
  - D5(a) fails only on a role other than `helio_privileged`.
  - Task 1.5 says to leave the `... TO helio_privileged` lines.
  - The four now agree.
  - `grep -rn "GRANT EXECUTE" backend/src/test/scala | grep -v "ALL FUNCTIONS"` shows that every per-function grant is a separate statement to exactly one role: 8 to a test role and 6 to `helio_privileged`. No single statement mixes the two, so the split is clean.
- **Round-1 CR2 (multi-role harnesses): resolved.**
  - D2 now requires `grantAndProve` for every app-path role.
  - D5(b) is per role.
  - Mutation (3) removes only the `rls_owner` call.
  - Grep shows the two multi-role grants are single statements: `TO rls_app, rls_owner` at PatchSetAppliedProposalsRlsSpec:44 and DashboardFolderRlsSpec:41. Mutation (3) can only turn red if the guard parses the comma-separated list, so the required mutation proof forces a correct parse.
- **Round-1 CR3 (guard self-match): resolved.** D5 excludes the guard file by name, and its patterns are built by concatenation.
- **Round-1 CR4 (V130): mostly resolved.**
  - The proposal's Why now names V129/V137/V150 correctly.
  - The design Context adds the correct statement: "Only V129, V137 and V150 revoke a function from PUBLIC today; V130 relies on V129's ACL". `V130__...sql:32` confirms this.
  - But the preceding sentence still lists V130 among the migrations that REVOKE. See the non-blocking notes.
- **Table-grant targets** (`grep -rhno "ON ALL TABLES IN SCHEMA public TO ..."`): 57 files.
  - Roles: `helio_app_test` (51), `helio_privileged` (38), `rls_app, rls_owner` (2), and one each of `helio_app_test_v94`, `_runtx_rls`, `_provenance`, `_output_routes`, `hel913_test_role` and `$roleName`.
  - D5(b) explicitly handles the interpolated `$roleName` case.
  - 28 files grant no EXECUTE, which matches the proposal.
- **No test REVOKEs from a test role** (`grep REVOKE` finds only comments plus V91's table revoke context in AuditEventsAppendOnlySpec). A blanket ALL FUNCTIONS grant therefore cannot erase a deliberate denial, which supports D4.
- **In-test re-grants:** AuditEventsAppendOnlySpec:285/292 re-grant table DML inside tests. They are additive, so the file-level helper call still covers `helio_app_test`. Behaviour is unaffected.
- **V150 probe:** the signature is `helio_dashboard_write_access(p_dashboard_id text, p_user_id uuid) RETURNS text`. It returns `'gone'` for an unknown dashboard (line 42) and REVOKEs from PUBLIC (line 64). It grants only to `current_user` (line 69) and is owned by `helio_privileged` (line 77). The D1 probe call and expected result are correct.
- **D3:** V98's `hel913_test_role` grant follows a full `migrate()` (round-1 finding re-checked against line 438), so whether V150 exists at that grant point really does vary by harness. "Check actual state" is the right instruction.
- **D6 red proof:** the stub now omits both the GRANT and the privilege check (round-1 note adopted), so the red failure is SQLSTATE 42501 from the call itself. It is a stage of the implementation, not a committed mutation.
- **Spec delta:** `openspec validate rls-harness-execute-grants --strict` printed "Change 'rls-harness-execute-grants' is valid". The scenario reads `201`. Round 1 verified `PanelRoutes.completeSubmit`, which returns `Created` unless `r.replayed`.
- **AC coverage:**
  - AC1: tasks 1.2-1.5, 3.1-3.3 and D6 green runs.
  - AC2: task 2.1 and the delta.
  - No task falls outside the ACs: the guard serves AC1's "one shared place".

### Verdict: CONFIRM

### Non-blocking notes

- **design.md Context, first paragraph:** the sentence "V129, V130, V137 and V150 `REVOKE ALL ... FROM PUBLIC`" is still false for V130 and contradicts the next sentence. Delete "V130," from it during execution. It does not affect implementation.
- **Stale "six" counts:** D1 says "today's six ad-hoc variants" and D4 says "superset of the six per-function grants". There are 8 per-function grants to test roles plus 6 to `helio_privileged`. `harness-list.md` should carry the exact counts.
- **D5(b) parsing:** the guard must parse a comma-separated role list after `TO`, because two harnesses grant `rls_app, rls_owner` in one statement. Mutation (3) will expose a guard that captures only the first role. The executor should know that this is the reason, rather than discover it by surprise.
