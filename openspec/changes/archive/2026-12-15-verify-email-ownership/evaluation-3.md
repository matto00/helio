## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `0f58e057ea188198a34ec84d23d34c2eb3714475` against base `b2e69a26ed0d3fd008f9602a514364af420b568a`
(unchanged since cycle 2). The delta is one commit: a wording threshold in `EmailVerificationError.scala`, two test changes and
one new spec, and evidence files.

### Phase 1: Spec Review — PASS
**Cycle 2 Change Request 1 (verbatim red evidence): fixed.** I re-ran the recorded command in a detached worktree of
`0dcb6bdfa` at the same path. My stdout and the committed `red-backend-compile.txt` are byte-identical: `diff` is empty,
218 lines, 19884 bytes, exit code 1. The worktree is removed.

### Phase 2: Code Review — PASS
**Cycle 2 Change Request 2 (untested audit rule): fixed.** `EmailVerificationAuditSpec` uses a real `AuditService` and reads
`audit_events`.

Mutants, all restored afterwards:

| Mutant | Cycle 2 | Cycle 3 |
| --- | --- | --- |
| a rejected send writes the `sent` event | survived | red: "never be written for a rejected send" |
| still-NULL filter removed from the Google repair | survived | red: "leave a verification time that is already set untouched" |
| `sent` event dropped on accept and on unknown | not tried | red: 2 tests |
| `auth.email_verified` event dropped | not tried | red: 1 test |

The wording change is correct: a wait above the 60 s gap can only be the daily cap, and the test covers 60, 75 and 300 s.

Run by me at this HEAD:
- lint, format:check, typecheck, check:schemas, check:openspec, scala-quality, test-temp-dir-hygiene, no-credential-leak,
  migration-versions, spec-structure, repo-integrity, e2e-evidence-paths: exit 0. `openspec validate --strict`: valid.
- Backend `api.routes.a*`, `services.a*`, `infrastructure.email`, `infrastructure.persistence.auth` and `.audit`:
  1328 pass, 0 fail, 1 canceled.

Carried over from cycle 2 (HEAD `8bc65dea0`), not re-run:
- **Frontend jest (1377 root, 12726 frontend) and the build.** No file outside `backend/` and `openspec/` changed.
- **The rest of the backend suite (13176 pass in total).** The only production change is the text of one message, and no
  main or test file outside the packages re-run above uses `TooSoon`.

### Phase 3: UI Review — PASS (carried over from cycle 2)
No frontend, schema or route file changed, and the servers were not started this cycle. Cycle 2 had e2e 47/47 and a live
probe at 390 and 1280 in both themes. The one user-visible difference is the text for a wait of 61 to 90 s, which the banner
shows as the server sends it. Widths 1100 and 768 were not checked separately in either cycle.

### Overall: PASS

### Non-blocking Suggestions
- `files-modified.md` still describes the red evidence as "harness-truncated middle marked"; it is now complete.
- `evidence/README.md` says the `build.sbt` warnings are absent because of the compile cache. In my run they were on stderr,
  which a stdout capture leaves out.
- `TooSoon.MaxGapSeconds` repeats the 60 in `EmailVerificationService.Limits`. Deriving one from the other would stop them
  drifting apart.
- `AuthService.scala:108` still falls back to `NotTracked` when the collaborator is not passed. Production passes it.

### Merge condition to carry forward
V159 belongs to HEL-2043 and is not on the base reviewed here. If V160 deploys first, Flyway (no `outOfOrder`) fails at
startup when V159 arrives. Check migration order as well as uniqueness right before merge.
