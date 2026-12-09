## Context

The redesign was built interactively on `task/flat-panels-redesign/design` (7 commits) and merged into this branch at
ab97d9fc6 over origin/main a4e28f65f (see proposal.md - Why). The code already exists; this change audits it, closes the
gaps the session left, reconciles OpenSpec with the new behaviour, and proves it with tests and the running app.

Relevant shape of the existing work:

- `canvas` user preference: `UserPreferenceRepository.scala` (`canvas: Option[String]`, enum-validated `CanvasStyles`,
  `Option[Option[String]]` patch for absent-vs-null), `UserPreferencesRoutes.scala`, `UserResponseAssembler.scala`,
  `schemas/auth/user-preferences.schema.json`, `update-user-preferences-request.schema.json`, `features/auth/types/user.ts`.
  Stored in the existing preferences row: no Flyway migration.
- Story prototype: `features/panels/ui/grid/story/` (`storyPrefs.ts` reads `localStorage["helio.storyPanels"]`; today it
  defaults ON in the dev server and OFF elsewhere).
- V156 (`V156__soften_dashboard_appearance_presets.sql`): `UPDATE ... FROM (VALUES ...)` on the exact old preset pair,
  wrapped in `NO FORCE` / `FORCE ROW LEVEL SECURITY` like V155; `SoftenAppearancePresetsMigrationSpec` runs it as a
  NOSUPERUSER NOBYPASSRLS role; `dashboardAppearancePresets.migrationSync.test.ts` pins theme.ts to the migration.
- `UserPreferencesRoutesSpec.scala` grew 369 -> 410 lines on this branch (over the ~400 limit, CONTRIBUTING rule 1).

## Goals / Non-Goals

**Goals:** every redesign area verified in the running app (light/dark, desktop/phone); OpenSpec updated where the redesign
supersedes a requirement; contract seam for `canvas`; defects found in the session fixed in this PR.

**Non-Goals:** persisted panel groups (HEL-2028); per-dashboard backgrounds (HEL-2029); the HEL-2031..2035 follow-ons.

## Decisions

1. **Adopt, don't rebuild.** The branch is merged in as-is; the executor works on top of it. Delivery squashes as usual.
2. **Story flag default OFF everywhere** (standing constraint C1; skeptic round 1 clarified: groups are never persisted, but with the flag on an edit-mode story move or Tidy saves ordinary member panel positions, which the owner built deliberately in the session; with the flag off both paths must match main, proven by test). `storyPrefs.ts` returns on only for an explicit
   `localStorage["helio.storyPanels"] === "on"`. Self-approved (the owner ruled `ship-behind-flag`; the default is this plan's choice). Why: a dev-server default also leaks into Playwright e2e (which runs against the dev server), where any two adjacent
   same-title panels would silently merge. Alternative (keep dev-on) rejected for that reason.
3. **Spec reconciliation.** Per the owner's ruling, each OpenSpec requirement the redesign contradicts gets a MODIFIED
   delta in this change carrying the new behaviour (list in tasks.md, from the research pass). A conflict that exposes a
   real gap (e.g. an accessibility or keyboard-reach guarantee the redesign dropped) is fixed in code first, and the spec
   keeps that guarantee.
4. **Canvas seam.** One fixture set under `shared-test-fixtures/user-preferences/` (the `/api/auth/me` user body carrying `preferences.canvas`, which is how the client loads it, a PATCH
   setting it, a PATCH clearing it with `null`, an unknown value refused). A backend spec asserts the real route reads and
   writes exactly those bodies; a frontend test feeds the same files through the preferences service/slice. Mirrors the
   `ask`/`sql-tls` seam pattern.
5. **Known gaps, decided now** (CONTRIBUTING Follow-ups rule 1: fix it now when it is this change's defect):
   - Grain/tonal "holes" (components painting opaque `--app-bg`/`--panel-surface` over the canvas): fix now: the canvas
     picker ships in this PR, so a visible artefact on a selectable option is this change's defect.
   - Audit table sorting only the current page: the API is server-paged (`AuditEventRepository` orders by
     `created_at desc, id desc`), so a true full sort needs a new API parameter. Chosen: keep the client sort over the
     page shown and say so in the table; server-side sort is a follow-up (no API change in this PR).
   - Home key numbers "No change": verify with a unit test over a seeded multi-point history; fix only if wrong.
   - Story edit-mode squashed charts, share-view story labels, flag-dependent share/home merging: prototype-only, behind
     C1's flag; recorded on HEL-2028 rather than fixed here.
   - Home preview single chart glyph for every Output panel: needs the Output kind in the panel list (a backend/contract
     change); standalone follow-up.
6. **File length.** `UserPreferencesRoutesSpec.scala` is split by concern (canvas cases into their own spec) in this PR.
7. **e2e.** Run every e2e spec this branch edited plus every stale one the research pass found, against this worktree's
   own dev/backend ports, with `HELIO_PLAYWRIGHT_WORKERS=1`.

8. **Canvas scope.** `App.canvas.css` styles `.app-content`, the main area of every page; the spec says so rather than
   narrowing the CSS (the owner reviewed it live on every page). Canvas wording lives in `canvas-style-preference`;
   `appearance-preferences` and `frontend-dashboard-polish` deltas point to it.
9. **Running-app check** is task 4.6, with screenshots in `ui-verification.md`.

## Risks / Trade-offs

- [V156 rewrites user data in prod] -> exact-pair match only, case-insensitive, other JSON keys kept, `last_updated`
  untouched; spec runs as a non-BYPASSRLS role and checks FORCE is restored. Not reversible by Flyway; the old pairs are in
  the migration file if a manual revert is ever needed.
- [V156 on the shared dev DB] -> never applied there by an agent (MISTAKES.md shared-DB Flyway hazard); only the
  embedded test DB and CI run it.
- [Broad CSS changes regress untouched panel kinds] -> evaluator compares every panel kind in light/dark against main.
- [Large diff for one review] -> the evaluator and skeptic review by area, using the "What changed" list as the index.

## Migration Plan

Ships with the release: Flyway runs V156 once. Rollback of the frontend is a revert; V156 has no down migration.

## Planner Notes

- Self-approved: Decisions 2, 4, 5, 6, 7 (none adds a dependency, an API break or new architecture).
- Owner rulings 2026-12-08: redesign wins over stale specs; preset softening applies to stored data except hand-picked
  colours; stories ship behind the flag; agent-merge allowed.
