## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: `140438f78bbc5b9ab9c969f0379899382a6d9632` against the live-resolved base `c0708b141`. It covers HEL-2301 (backend) and HEL-2299
(browser tests, which had no final review before). No full suite and no server was started by me.

### 1. OWNER check: protected browser tests

**Result: no access, billing or data assertion was lost. No test has to come back.**

How: I read each file on main and on the branch, listed the 330 removed titles (`shardweights/removed.tsv`), and searched all changed
browser files on main for permission, share, grantee, viewer, tier, credential, cost and leak. A theme loop can only hide a lost
assertion if the body branches on the theme. The one branch in any changed file is in the `hel2034` helper, and it only decides whether a picture is
taken. Every kept body below is unchanged (a diff that ignores white space shows only the loop headers).

| File | Removed | Kept | Every access or data assertion still made, same role, same page? |
| --- | --- | --- | --- |
| hel1744 insight, public viewer | light phone, dark desktop | light desktop, dark phone | Yes. Owner and public viewer at both sizes: no model, token or cost value on the page or in the response, no Output ids, placed and unplaced citation |
| hel1746 ask | light phone, dark desktop | light desktop, dark phone | Yes. Pipeline viewer sees no pin; free user sees the upsell, no field, 0 ask requests; error states; both sizes |
| hel1583 menus (4) | the dark copies | the light copies, 375 px | Yes. Free user: no "Browse all conversations". Beta user reaches `/chat`. Owner reaches Usage, exact menu list. The fourth (refreshed line) is layout |
| hel1583 tabs and icon (8), mobile dashboard (7) | dark copies | light copies | Layout only; contrast tests stay in both themes |
| hel2077 shared lists | light 1280, dark 1280, dark 390 | light 390; the grantee test at 1280 | Yes. At 1280 the removed tests checked, for a viewer, the "(Shared)" link and the Move button with its picker. The grantee test does both for a viewer, and also checks no Share or Delete, no private row, no owner folders, and the revoke |
| hel2094 palette | light 1280, dark 1280, dark 390 | light 390; grantee test and owner-row test at 1280 | Yes. The removed 1280 tests were an editor: open the shared pipeline, marker in Recent, marker in search. The grantee test does all three for an editor and a viewer |
| hel2096 schedule | dark copy | light copy (1280 and 390 in one test); grantee test | Yes. Same body: "next" line, no side list on the phone, schedule is a `span` and not a button |
| hel1028 undo and redo | 4 dark | 4 light (two widths, keyboard and button), and the untouched no-op and resize tests | Yes. Exactly one layout PATCH after Save, none before |
| hel2010 warnings | 2 of 4 panel tests; one theme inside two tests | light 1280, dark 390 | Yes. "Nothing saved" (0 PATCH) stays at both sizes for REST and SQL |

**Protected or close to it, and not marked in the ledger.** Nothing is lost in any of them, but the ledger should have said so:

- `hel514-google-sheets-return` (Google account connection): the round trip runs once per size instead of twice. Connected state, failed read with
  Reconnect and "one create only" stay at both sizes. The tests for a second user on the same tab and for disconnect are untouched.
- `hel2043` patch and dashboard cards (14 removed): apply, reject, failed apply and refresh stay at 390 dark and 1280 light.
- `hel1734` (4 screenshot tests): they checked one draft card and the card count after a removal. `hel1734-draft-roots-add-and-remove` checks both, plus
  what is saved, at both sizes. Discard, kept draft and stale-base tests are untouched.
- `hel2083` share view, 2 phone cases: contrast on the public page only; no access assertion.
- `hel1023`: no layout PATCH on load; kept in light.

All kept tests of these files passed in the recorded "after" batches (`final-b*.json`, read by me: no failure; the 3 skips in hel1759 are not among them).

### 2. HEL-2301: can such a test now pass without testing?

**I found none, and planted faults go red on the copy.** In a throwaway worktree (now removed):

- **Every readable policy opened, and FORCE removed from `dashboards`, by an added migration V999.** 25 tests failed, 0 aborted, in 11 of 12 classes:
  `RlsOwnerTablesSpec`, `RlsSharingAwareTablesSpec`, `RlsPolicyGuardSpec`, `NodePayloadHistoryRlsSpec`, `OutputInsightRlsSpec`,
  `DashboardFolderRlsSpec`, `ShareTokenRlsSpec`, `AuditEventSortRlsSpec`, `PipelineSharedListRlsRoutesSpec`,
  `PatchSetAppliedProposalsRlsSpec`, and `PreparedClusterEqualitySpec` (its planted differences no longer differ). This also shows that a changed
  migration reaches the copies: V999 was applied three times in all (once per test process and once for the empty side of the equality spec).
  `DraftSaveRlsSpec` stayed green. Its refusals come from the server's own checks, not from the policies, so this says nothing against the copy.
- **Two migration faults, for classes on an empty database.** V88 backfilling existing users to `beta`: `UserTierMigrationSpec` red. This is one of the
  two classes that passed on a copy in the trial without testing. V171's grant policy opened: `V171TwitchGrantNonSuperuserSpec` red (another user sees the grant).
- **Control:** without the faults, 35 of 35 passed, including the guard and equality specs.

Logs: `/home/matt/Development/helio/.concertino/runs/HEL-2301/evidence/skeptic-final-{rls-plant,migration-plant,control-green}.txt`.

Judgement:

- **Census:** sound. It comes from the server's own statement log, not from "it passes", and the rule (one complete migration, by `postgres`, first) is the
  right one. I listed every role, RLS and migration spec by kind of start. The three migration-named ones on a copy (`BinaryRefs`, `V99...`,
  `RestSourceConnector...`) test the finished schema or application code, so a copy is right.
- **Guard:** its gaps are stated in the code and in `CONTRIBUTING.md` (a second database, a filtered set of files). One more follows from the census limits: a new class that
  creates a role before a full migration gets a copy unnoticed. `CONTRIBUTING.md` warns of exactly this. Acceptable.
- **Equality spec:** covers roles, memberships, grants, policies with their expressions, FORCE, function owners and settings, sequences and history,
  and fails when a section is unexpectedly empty.

### 3. Acceptance criteria

| Criterion | Met | Evidence |
| --- | --- | --- |
| 2301: saving measured | yes | `evidence/measurement.md`, two sets |
| 2301: a leak between classes fails | yes | `PreparedClusterIsolationSpec`, `red-isolation.txt` |
| 2301: CONTRIBUTING.md | yes | explains the copy and the trap; "~110" is now "about 380 files, about 960 servers" |
| 2299 AC1 time | yes, with a limit | `timing.md`; loads of the "before" side were not saved, and it says so |
| 2299 AC2 list | yes | `ledger.md`; see note 1 |
| 2299 AC3 faults | yes | `faults.md`, one row per reduced check |
| 2299 AC4 protected | yes | section 1 |
| 2299 AC5 stylesheet test | yes | `themeSizeParity.css.test.ts`, 26 bad cases, red on a planted real rule |
| 2299 AC6, AC7 | yes | waits now follow the loaded state; `fault-g8-g10.txt`, `fault-g10-2269.txt`; the hel2269 limit rises only together with a wait for the cards |
| 2299 AC8 768 sweep | yes | gated by `HELIO_E2E_SLOW`; `e2e-slow.yml` runs the file and fails if a selected test is skipped |

Recorded runs relied on: 12 backend shards (exit 0; 16633 passed, 26 cancelled) and the browser batches. The only failure, `hel1632`, is explained and fixed.

### 4. Honesty of the figures

I recomputed the browser totals from the raw reports: 789 tests and 7578 s before, 477 tests and 4046 s after. They match. The backend figures match their tables.
The PR text must keep these distinctions:

- **Backend, measured, one shard of 118 classes on this desktop:** setup 72.3 to 35.5 s (about half, the same in both sets). Net saving 34.9 s (13.5%) in the
  equal-load set, but only 1.3 s (0.5%) in the first, uneven set. Both must be named. The runs compare `624178985` with `6c2a8d73f`, so before main was merged in.
- **Backend, not measured:** any CI saving. "About 400 s per CI run" is the ticket's estimate.
- **Browser, measured here:** 7577 to 4046 s of test time, 2 workers, unmatched load.
- **Browser, estimate:** 35.5 runner minutes per CI run, from CI medians times 0.51. The ticket said about 42.

### 5. Permissions, agent guard, or how the owner's answers are recorded

**No.** Outside tests and `openspec/`, the diff changes only comments in `ci.yml` and `e2e-slow.yml`, and the embedded-postgres paragraphs of `CONTRIBUTING.md`.
Nothing under `.claude/`, `scripts/`, `.husky/`, `infra/`, no `CLAUDE.md`, no product code, no schema, no migration.

### Verdict: CONFIRM

### Non-blocking notes

1. `leaner-browser-tests/ledger.md`: fill the Access column for `hel514` (account connection), `hel2043` and `hel1734` (saved data) and the `hel2083` share view, and give the
   owner the table above rather than the ledger's shorter list.
2. `evaluation-3.md` and this report are not committed yet.
3. The kept `hel1746`, `hel2077`, `hel2094`, `hel2096`, `hel1028` and `hel1583` tests last ran before main was merged in. The combined browser batches
   did not include them. The pull request's CI run is their first run on the combined code, so read those files' results by name there.
