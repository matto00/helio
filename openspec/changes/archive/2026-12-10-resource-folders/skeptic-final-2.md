## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `f2928799378d4a3fe86f04bbcc9cfb17e549c657`. The review base was resolved live with `resolve-review-base.sh` as `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c`, which equals the current `origin/main` after a fresh fetch. Since round 1 (`1ecd9d411`), the only new commit is `f29287993`. It touches frontend CSS/TSX, jest CSS guards, one e2e spec and the change artifacts. It touches no backend file.

### What I verified (with evidence)

**Setup**
- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/resource-folders-sources-pipelines-connectors/HEL-2035`.
- The highest migration on origin/main is V157, so the branch's V158 is still free (C19).

**Round-1 Change Request 1: "New folder" sizing**
- `FolderCreateControl.css` no longer sets `min-height: 44px`. The touch-gated block now uses the `position: relative` plus `::after` 44 px strip recipe from `shared/ui/tapTarget.css`.
- A `--md` modifier sets `height: var(--control-md)` and `font-size: var(--text-sm)`. `ConnectorsPage.tsx` passes `size="md"`.
- Measured by the e2e run (my run, below):

  | Page | Width | Primary (height / font) | New folder (height / font) |
  | --- | --- | --- | --- |
  | `/pipelines` | 1280 and 390 | 28 / 12 px | 28 / 12 px |
  | `/sources` | 1280 and 390 | 28 / 12 px | 28 / 12 px |
  | `/connectors` | 1280 and 390 | 32 / 14 px | 32 / 14 px |

- Live check at 390 px with `elementFromPoint`, 6 px outside the painted 28 px box, above and below: both points still hit "New folder". So the expander works without inflating the box.
- The pipelines and connectors toolbars look the same as their neighbours in the screenshots `connectors-1280-dark.png` and `pipelines-390-light.png`.

**Round-1 Change Request 2: pipelines "Move to" touch target**
- `PipelineListTable.css` touch block now covers `.pipeline-list-table__share-btn`, which is the class Move to reuses, with the same expander as Delete.
- Measured by the e2e run:
  - At 390: `{"position":"relative","height":"44px","content":"\"\""}`.
  - At 1280: `{"position":"static","height":"auto","content":"none"}`.
- Live check: the "Move Funnel" button (painted 25 px tall) is hit 6 px above and 6 px below its box, and `::after` is 44 px.

**Red/green evidence for the fixes**
- `evidence/red-skeptic1-toolbar-and-tap.txt` records 4 jest failures and 3 e2e failures with the pre-fix measurements: 44/12 at 390, 28/12 against 32/14 on connectors, and `static` / `auto`.
- These are genuine behavioural reds, not compile errors.

**Gates I ran myself, fresh, at f29287993**
- `npm ci`: exit 0. Then lint, typecheck and format:check: exit 0 each.
- Frontend jest, 3 workers, no pipe: `Test Suites: 1161 passed, 1161 total; Tests: 11824 passed`. Round 1 had 1159 suites; the 2 new CSS guard suites account for the difference.
- e2e `hel2035-resource-folders-layout.spec.ts` and `hel2035-resource-folders.spec.ts`:
  - Run on port 7467 against the lane DB, 2 workers, servers started with start-servers.sh, and `assert-phase servers` returned PASS.
  - Result: **20 passed (1.2m)**.
  - This covers:
    - for each kind, at 1280 and 390: picker move, reload persistence, and delete-folder-unfiles;
    - drag onto a folder and onto a folder row, with reload;
    - a side-list move;
    - a grantee who sees the shared pipeline unfiled;
    - the gap, toolbar and tap measurements;
    - theme screenshots.
  - Teardown deleted all 21 of its throwaway users.
- Backend, `nice -n 19 sbt -J-Xmx3g "testOnly *ResourceFolder* *RlsPolicyGuardSpec"` against the lane DB:
  - Result: `Tests: succeeded 193, failed 0`.
  - It includes ResourceFolderSeamSpec, ResourceFolderRoutesSpec ("…hide it when revoked") and ResourceFolderRlsSpec (both "run as NOSUPERUSER NOBYPASSRLS").

**AC trace in the running app (port 7467, lane DB, fresh user)**
- **AC1:**
  - On `/sources` at 390 dark, using only the keyboard: focus "Move Web events", press Enter. The group "Move Web events to folder" opens. Press Tab twice to reach "Raw uploads", then Enter.
  - A separate `GET /api/source-folders` shows the assignment `f19373df…` → `99082af4…`.
  - After a full reload the row sits under "Raw uploads 3" (`sources-390-dark.png`).
  - Drag is covered by the e2e tests above, which pass.
- **AC2:**
  - `DELETE /api/connector-folders/:id` returns 204. The list is then `{"assignments":[],"folders":[]}`, and all 3 connectors still exist.
  - The UI delete path is covered by e2e for pipelines at both widths.
- **AC3:**
  - The grantee e2e passes.
  - The NOBYPASSRLS revoke case passes in the backend.
  - V158 has ENABLE and FORCE RLS plus a USING / WITH CHECK owner policy on both tables, a composite FK `(folder_id, owner_id, kind)` and a kind CHECK.
- **AC4:**
  - There are 6 schemas under `schemas/folders/` and 7 fixtures under `shared-test-fixtures/resource-folders/`.
  - The seam spec is green, and RlsPolicyGuardSpec is green.
- **AC5:**
  - The side lists match the dashboard folder pattern: chevron header, mono count, kebab, and the "Unfiled" group.
  - Light and dark parity holds at 1280 (`pipelines-1280-light.png`, `pipelines-1280-dark.png`).
  - Keyboard and drag are covered as described above.

**Screenshots I looked at**
All are persisted under `/home/matt/Development/helio/.concertino/runs/HEL-2035/evidence/.concertino/scratch/HEL-2035/skeptic2/`:
- `pipelines-1280-light.png`
- `pipelines-1280-dark.png`
- `connectors-1280-dark.png`
- `pipelines-390-light.png`
- `sources-390-dark.png`

The first frame after a navigation showed the root spinner or skeleton, which is the capture-tool artefact round 1 also reported. I discarded those frames and recaptured.

**Console:** there were two errors.
- A 403 on `/api/auth/register`: my own first attempt, sent with the wrong CSRF header name.
- A 404 on another user's pipeline `/schedule` from the page the shared browser had open before I started; that id is not one of mine.

Neither comes from the branch.

### Verdict: CONFIRM

Both round-1 change requests are fixed at the root, guarded by jest (static) and e2e (measured), and red-before-green is recorded. Every AC traces to fresh evidence I produced. Nothing in the backend changed since the round where it was fully reviewed, and I re-ran its folder and RLS specs green anyway.

### Non-blocking notes
- **`/sources` at 390 px:**
  - The table is `table-layout: fixed`, so the Actions column is about 55 px wide. The nowrap "Move to" + "Delete" pair overflows it into the horizontal scroll region: "Move t" is cut at the scroll shadow until you scroll, and the scroller's scrollWidth is 421 against a clientWidth of 342.
  - You can reach both buttons by scrolling, and the layout follows the same scrolling-table precedent as pipelines.
  - The column header labels "Location", "Used by" and "Updated" also overlap at this width. That comes from the fixed column percentages, which existed before this change and which the branch does not alter. It is not a regression from this ticket.
  - A follow-up could give the Actions column a minimum width on phones.
- The round-1 notes still apply:
  - Focus returns to `<body>` after a pick, which matches dashboards on main.
  - The highlight may flicker on dragleave.
  - Hiding a revoked grantee's filing depends on RLS alone in the list join (correct in prod, visible in superuser dev).
- **Residue:** there is one throwaway user (`skeptic2-1796967205573@example.test`) with its seeded rows in the lane DB, which is dropped at Delivery. I stopped the servers with stop-servers.sh, and ports 7467 and 10374 are free. I left the shared browser on about:blank.
- **Process:** I ran gate commands (npm ci, lint, typecheck, format) with their output redirected to /dev/null and read their exit codes. No test run was piped or redirected.
