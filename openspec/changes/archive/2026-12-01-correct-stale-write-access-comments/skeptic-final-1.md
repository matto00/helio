## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ce2af5be7cd99c462a92ea973202cdb21bee9c62` against the live base `4ac9160908a5226dff2b239d7a0a374cf717cf5f`, which `resolve-review-base.sh` resolved for main/origin (exit 0).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/stale-write-access-comments/HEL-1922`.
- **Scope of the diff:** `git diff --stat BASE...HEAD` lists two backend files: `DashboardWriteAccess.scala` (+14/-3) and `DashboardWriteGuard.scala` (+1/-1). Everything else is openspec change artifacts. Grepping `--name-only` for `migration|/test/` returned no hits, so no migration or test changed.
- **Comment-only (C15):** I ran `git diff -U0 ... -- backend/src/main` and filtered out every changed line starting with `/**` or `*`. Nothing was left, so every changed line is a comment line.
- **Pool per covered site.** I checked every `DashboardWriteSite` caller in the tree:
  - The panel sites run on the privileged pool through `ctx.withSystemContext`:
    - PanelPatch: `PanelPatchOps.scala:54`
    - PanelDuplicate: `PanelMutationRepository.scala:88`
    - PanelBatchUpdate: `PanelMutationRepository.scala:162`
    - PanelBatchCreate: `PanelMutationRepository.scala:195`
    - PanelDelete: `PanelRepository.scala:231`
  - ContentsReplace also uses the privileged pool (`DashboardContentsOps.scala:78`).
  - `DbContext.scala:18-19,63-64` confirms the privileged pool is `ROLE helio_privileged` with `BYPASSRLS`.
  - DashboardPatch and AutoLayout both go through `writeFields`, which runs `ctx.withUserContext(ownerId.value)` (`DashboardFieldWriteOps.scala`, about line 67). `ownerId` is `read.ownerId`, the dashboard's owner (`DashboardWrites.scala:64`, `AutoLayoutService.scala:103`).
  - FormSubmit runs `appendBuiltRow`/`appendBuiltRowKeyed` with `ctx.withUserContext(user.id.value)` (`DataSourceRepository.scala:719,737`). The user passed in is `DataSourceService.ownerContext(sourceOwner, writer)`, and `sourceOwner` is `panel.ownerId` (`PanelFormFileSubmission.scala:62`, `DataSourceService.scala:878-887`). So the append runs as the form's owner.
  - The new scaladoc's per-pool split is accurate.
- **The V150 function:** `V150__dashboard_write_access_fn.sql` declares it `SECURITY DEFINER` with `SET row_security = off`, then runs `ALTER FUNCTION ... OWNER TO helio_privileged`. The claim that it "reads as `helio_privileged` whatever pool the caller is on" is true.
- **The V150 header text:** lines 15-16 say "The same rule as the Scala predicate `DashboardWriteAccess.currentAction` (HEL-1889), which the parity spec `DashboardWriteAccessParitySpec` keeps in step." The scaladoc's Known-stale note paraphrases this accurately. The header's own "NEVER EDIT THIS FILE ... Flyway checksums comments too" backs the note's reason.
- **Spec rename:** `git show 043285d28 --summary` shows `rename .../{DashboardWriteAccessParitySpec.scala => DashboardWriteAccessSpec.scala}`, and `DashboardWriteAccessSpec.scala` is present in the tree. Outside the new note, `DashboardWriteAccessParitySpec` appears only in V150.
- **What `currentAction` does:** it is now a single `sql"SELECT helio_dashboard_write_access(...)"` that maps the answer to `DashboardAccess` (`DashboardWriteAccess.scala`, from line 48). The HEL-1914 diff removed the Slick `dashboardsTable`/`permTable` predicate. The claim that "`currentAction` now only calls the function" is true.
- **`DashboardWriteGuard` doc:** the old text said "every covered privileged dashboard write". That was false, because three of the nine sites run on the app pool. Dropping "privileged" makes it accurate.
- **No leftover stale claim in the two files:** I grepped both files for `privileged|RLS`. Every remaining hit describes the split correctly.
- **Compile:** a comment-only change cannot change compilation. `evidence-compile.txt` still shows `[success] ... done compiling`. I did not re-run sbt because nothing it could disprove changed.

### AC trace

1. **"The scaladoc matches what the code does":** met. `DashboardWriteAccessRevoked` no longer says every covered write is "privileged (RLS-bypassing)". It now names each pool and role, and I traced every one of them above. The `DashboardWriteGuard` trait doc is corrected the same way.
2. **"V150 header corrected through a later migration or a note records why it stays":** met. V150 is untouched. The Known-stale note in `DashboardWriteAccess.scala` says what is stale, why it cannot be edited (Flyway checksums), and when to correct it (the next real redefinition of the function). `design.md` D3 records the same. No comment-only migration was added, as the driver brief requires.

### Verdict: CONFIRM

### Non-blocking notes
- `evaluation-1.md` is untracked in the worktree. The orchestrator commits it as part of delivery, so this is not a defect in the reviewed change.
- The PR body should state that red-first does not apply, because the change is comment-only, as the driver brief requires.
