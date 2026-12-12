## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD f14bf57994d43282fc602a2587d01d9a2310d1ac against the live-resolved base a599a03f36cdb33d48123d53dce8887e3db6c7c9.
`resolve-review-base.sh` returned that base, and it equals `origin/main` after a fresh fetch, so main is already merged in.
This is a backend-only change, so there is no UI or design step.

### What I verified (with evidence)

- **Diff, read in full.** The only production file changed is `PublicPanelListResolver.scala`.
  - The per-panel `outputRepo.findByIdInternal` and `pipelineRepo.findByIdInternal` reads in `resolveDataAsOf` and
    `resolveOrphanedControlIds` are replaced by `readBatches`. It makes one `OutputRepository.findByIdsInternal` call, then
    one `PipelineLookupOps.findByIdsInternal` call.
  - Both methods already existed (HEL-1786). Both run under `withSystemContext`, which is the privileged pool and the same
    pool as the per-panel reads they replace. Both return early when the id set is empty.
  - The read set is preserved:
    - Only live panels are read; removed panels are excluded by the standing statement.
    - When no pipeline repo is wired, only panels with controls are read, which matches the old code.
    - Pipelines are read only for Outputs that resolved.
    - Every `None` branch is kept.
  - Commit f14bf5799 changes only comments in `src/main`. I checked this with `git diff 81c20005d f14bf5799 -- backend/src/main`.
- **AC1: fixed count that can still fail.** I ran `PanelListGoldenSpec` and `PanelListStatementCountSpec` myself at HEAD
  with `nice -n 19 sbt -J-Xmx3g` on the lane DB. Result: `Tests: succeeded 11, failed 0`.
  - The spec pins priv=8 for both 12 and 24 panels and asserts the two are equal.
  - With dropdowns on a column present in the schema, it pins 12 at both sizes.
- **Base resolver run against HEAD tests.** In a detached scratch worktree, since removed, I put the a599a03f3 resolver
  under the HEAD tests:
  - The count spec went red: `34 was not equal to 8`, `58 was not equal to 8`, `38 was not equal to 12`.
  - All 8 golden tests passed.
- **My own mutation.** In the same scratch worktree, I replaced the Outputs batch with
  `Future.traverse(outputIds)(id => outputRepo.findByIdInternal(OutputId(id)))`. All three count tests went red:
  `19 was not equal to 8`, `31 was not equal to 8`, `23 was not equal to 12`. A per-panel read cannot come back
  unnoticed.
- **AC2: access unchanged under RLS.** `PanelListGoldenSpec` first asserts from `pg_roles` that the app pool role
  `helio_app_test` has rolbypassrls=false and rolsuper=false; that test passed.
  - Callers covered:
    - owner
    - creator, who is also the editor grantee
    - viewer grantee, which also serves as the non-creator grantee view
    - share token
    - anonymous on a private dashboard (404) and on a public one (200)
    - stranger on a private and a public dashboard (404)
    - revoked creator (404)
  - In the HEL-1863 revoked world, B's three Outputs are `removed` for the owner, the viewer and the share caller. The
    removed panels carry no `dataAsOf` and no `outputKind`.
  - An id-set test shows that no statement contains a removed Output's id or its pipeline id, and that the live ids are
    read.
- **AC3: byte-identical bodies.**
  - Every golden file and both golden test files are unchanged between the baseline commit a5877b824 and HEAD
    (`git diff --stat a5877b824 HEAD -- backend/src/test` shows only the count spec). That baseline commit leaves
    `src/main` unchanged from base (`git diff --quiet a599a03f3 a5877b824 -- backend/src/main`).
  - The goldens pass on both the base resolver and the batched resolver. The comparison is the exact status line plus the
    raw body string.
  - The goldens exercise every relevant branch: `dataAsOf` from two pipelines, a live Output with no run, an orphaned and
    a non-orphaned dropdown, `outputKind`, and `dashboardBackground.canvas`. I read `w1-grants-owner.golden` myself.
  - A missing golden fails the spec's last test.
- **EXPLAIN on a large table.** I re-ran it myself on the lane DB. I padded 20,000 pipelines and 20,000 outputs inside one
  transaction, ran ANALYZE, and rolled back; a re-count shows 0 rows left.
  - The Outputs batch in its exact Slick SQL shape is an `Index Scan using outputs_pkey`.
  - The pipelines batch is a `Bitmap Index Scan on pipelines_pkey`.
  - Neither has a sequential scan.
- **Pools.** Both batched reads are privileged (`withSystemContext`, read in `OutputRepository.scala:146-148` and
  `PipelineLookupOps.scala:47-51`). The count spec measured app=0. The ACL-bypass justification is in the `readBatches`
  scaladoc: the caller was already admitted by `authorizeResourceWithSharing`.
- **File length.** The resolver is 205 lines, the count spec 159, the golden world 156 and the golden spec 132. All are
  under about 400. No migration and no schema or API change.

### Verdict: CONFIRM

### Non-blocking notes
- `evidence-3-4-pool-and-residual.md` describes the dropdown residual two ways. It says "MEASURED ... priv=12", then "was
  not measured at scale in this change". The spec now pins it, so the second sentence is stale.
- B is both the creator and the editor grantee. No editor grantee who is not a creator is seeded separately. The resolver
  only distinguishes `Owner` and creator, so the viewer case covers that path.
- The dropdown cardinality read, one statement per dropdown on a column present in the schema, is still unbatched. It is
  a documented non-goal, outside the AC, and now pinned.
