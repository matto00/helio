## Skeptic Report — final gate (round 5, skeptic-final-5.md)

Reviewed HEAD `974ba6293be99844fb4a60633442b49965b02054` (merge `357c13b15` plus the evaluation-9 report).
- The base was resolved live with `resolve-review-base.sh`: `37ae812dc` (origin/main at HEL-2225), exit 0.
- The working tree was clean.
- Evidence persisted under `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/.concertino/scratch/HEL-2216/skeptic5/` (cited below as `ev/`).

### What I verified (with evidence)

**1. The merge itself keeps both sides' behaviour.**
- `git show --remerge-diff 357c13b15` shows exactly four hand edits:
  - the `ConnectorEntityService` import conflict, resolved by keeping both `ConnectorCredentialUse` (HEL-2228) and `FeatureFlags` (this PR);
  - the three set-up fixes.
- `git diff 37ae812dc HEAD -- ConnectorEntityService.scala` shows the code under test:
  - main's `create` and `update` bodies are now `createChecked` and `updateChecked`, unchanged, including HEL-2228's credential retirement;
  - each sits behind `requireSheetsOn`.
  - So a PATCH that passes the flag behaves exactly as on main.

**2. The three set-up fixes are honest set-up.**
- In every case the diff touches only set-up lines (remerge-diff above), and no assertion changes:
  - `ConnectorAuthChangeCredentialSpec` adds `featureGate = sheetsOnGate`. Its six cases turn a connector into a `google_sheets` OAuth connector, which needs Sheets on.
  - `GoogleSheetsSourceForm.rowCapNotice.test.tsx` adds `features: SHEETS_ON`.
  - `hel2225` switches only its Sheets test to `registerSheetsOwner`.
- `git diff a7a4c4c5d 37ae812dc --name-only -- backend/src/test | xargs git grep -l -i "sheets|ApiRoutes|FeatureFlag|connector-brands"` returns only `ConnectorAuthChangeCredentialSpec`. No other incoming backend spec depends on the flag. That spec pins its gate explicitly, so the documented one-line `onFor` toggle (skeptic-final-4's probe) cannot change it.
- **Backend, fresh on the merged HEAD:** `testOnly *FeatureFlag* *ConnectorAuthChangeCredentialSpec *ConnectorEntityRoutesSpec *ConnectorEntityRoutesHeadersSpec *ConnectorCredentialUseSpec *GoogleSheets*` gave `Suites: completed 24, aborted 0` and `Tests: succeeded 234, failed 0`, rc=0 (`ev/sbt-merged.txt`).
- **e2e, fresh, using the C1 lane-start procedure (`googleSheets=owner`):** the three hel514 specs, hel2225 and hel2216 gave `25 passed (2.1m)`, rc=0 (`ev/e2e-merged.clean.txt`).

**3. PR #1554's earlier CI failures (on `fd20e74cb`, before the merge) are main's round-trip race. HEL-2233 fixed it in the e2e files only.**
- In run 51040435710, the failing jobs were e2e (7) and e2e (10).
- Each failure is at the step right after the round trip:
  - connector-list `:45` "Google Sheets is connected." not visible;
  - connector-list `:87` alert not visible;
  - return `:49` dialog not visible;
  - return `:52` Range not found.
- Main without this PR failed the same specs before HEL-2233:
  - run 50969486267 (a7a4c4c5d): connector-list `:59`;
  - run 51064693873 (991907455): connector-list `:20` and `:59`, desktop and phone;
  - run 51117575407 (8f571f2f1): return `:23`;
  - run 51137824760 (12e626cd4): return `:23`.
- Main is green since `3d3f9808d` (HEL-2233), in 3 runs.
- The driver's claim holds for those failures.

**4. The `:59` flake is caused by this PR. The evaluator's attribution is wrong.**
- **Reproduced fresh on the merged HEAD.** `hel514-google-sheets-connector-list.spec.ts:59 --grep desktop --repeat-each=16 --workers=2` gave `3 failed, 13 passed`. Every failure was at `:95` with `Expected: 3, Received: 2`: Retry was pressed but no fetch was sent (`ev/e2e-59-repeat.clean.txt`).
- **What the traces show.** I read the DOM snapshots in the Playwright trace (`ev/trace-fail-repeat2.zip`; failing run repeat3 shows the same):
  - After the return (`after@call@94`), the dialog holds the **REST API form**: `id=source-name`, "Endpoint path", and the REST form's own "Your connectors could not be loaded." with a Retry button. The toast at the same time says "Google Sheets connected. Your form is back as you left it."
  - The test finds that REST alert and focuses the REST form's Retry.
  - Then `/api/connector-brands` answers, the modal swaps to the Google Sheets form (`id=source-name-brand`, `id=source-sheets-range`; `after@call@108`), and the focused Retry unmounts.
  - The Enter lands on nothing, so there is no third GET.
  - Network timing in the same trace: both `/api/connectors` 500s settle in about 8 ms. `/api/connector-brands` takes 157 to 257 ms, and the Sheets form's `/api/google-sheets/oauth` fetch fires only at about +300 ms. So the race is not between the two duplicate connector fetches, as evaluation-9 says. It is the brand swap.
- **The swap also happens in passing runs.** In `--trace=on` runs that passed (`ev/trace-pass-repeat1.zip`), `after@call@94` again shows the REST form ("Endpoint path", `id=source-name`) next to the "Your form is back as you left it." toast.
- **Screenshots from the trace screencast:**
  - `ev/return-rest-form-flash.jpeg`: the REST API form, the name "Failed list" in the REST name field, no Google Sheets tile and no tile selected, while the toast says the form is back.
  - `ev/return-sheets-form-after.jpeg`: about 280 ms later, the Sheets tile is selected and the Sheets form is restored.
- **Root cause in this PR's code.** `frontend/src/features/connectors/connectorBrands.ts` (diff vs main, hunk at line 44) removes `google_sheets` from `FALLBACK_CONNECTOR_BRANDS`. Until the server brand list arrives, `AddSourceModal.tsx:85-86` therefore runs `brands.find(b => b.id === brandId) ?? brands.find(b => b.id === "rest_api")`. The reopened `brandId = "google_sheets"` is not in that list, so the REST API form is rendered.
- **Why main does not do this.** On main, Sheets is in the fallback, so the reopen renders the Sheets form at once.
- **Why the merge exposed it.** HEL-2213 (main) gave the REST form the same failure alert and Retry. This is a semantic merge conflict, and it is not covered by the three set-up fixes.
- **Effect if merged as is:**
  - every Google OAuth return shows the wrong form for a moment, and for longer on a slow network, under a toast that says the form is back;
  - main's CI `[dev]` e2e gains a flake of about 10 to 19 percent (my 3 of 16, the evaluator's 3 of 34) in a spec that main currently passes.
- **I did not run `:59` on a checkout of origin/main.** I judged the trace evidence decisive: the snapshots show the REST form, and the brand-list fallback difference is in the diff.

**5. Items from skeptic-final-1 to 4 that the merge does not touch still hold.**
- The flag config, resolver, gate, routes, MCP and docs are unchanged by the merge (remerge-diff above).
- The incoming spec that depends on the flag pins its gate, so the one-line toggle result from round 4 carries over.

### Verdict: REFUTE

The merged head is mechanically sound, and the three set-up fixes are honest. But one change in this PR, removing Google Sheets from the frontend fallback brand list, makes the reopened Add-source modal render the REST API form after every Google return until `/api/connector-brands` answers. It contradicts the "Your form is back as you left it" toast. Since HEL-2213 merged, it also turns hel514 `:59` into a 10 to 19 percent flake that would land on main. The evaluator attributed that flake to main's code, but the trace evidence above shows otherwise.

### Change Requests
1. **Stop the reopened modal falling back to REST API before the brand list loads** (`frontend/src/features/sources/ui/AddSourceModal.tsx:85-88`, plus `useConnectorBrands`, which needs to expose whether the server list has loaded).
   - When `reopened?.brandId` is set and is not in `brands` while the server list is still loading, render neither the REST form nor any other brand form. A pending placeholder is acceptable.
   - Only once the server list has answered, fall back as today: the brand is absent, so the flag is off for this user.
   - Keep the HEL-2216 intent that a flag-off user never sees a Sheets tile flash. Do not put Sheets back in `FALLBACK_CONNECTOR_BRANDS`.
2. **Add a regression test that is red before the fix.**
   - Write a jest test of `AddSourceModal` with a `google_sheets` reopen saved and `/api/connector-brands` pending. Assert that no REST form fields ("Endpoint path", `#source-name`) are rendered, and that the Sheets form appears once the brand list resolves.
   - Show it failing on the current HEAD.
3. **Re-measure the e2e.** Run `hel514-google-sheets-connector-list.spec.ts:59 --grep desktop --repeat-each=16` (2 workers, C1 backend) with 0 failures, and record the output.
4. **Correct evaluation-9's attribution in the follow-up text.**
   - The suggested follow-up for main ("StrictMode double fetch") should not be filed: the cause was this PR.
   - Leave the evaluator's report itself as is. Note the correction in the next evaluation.

### Non-blocking notes
- MINOR: the merge commit `357c13b15` was made with `git commit -n`. It discloses the reason (CON-313 not synced) and lists the gates it ran by hand. The next commit should go through the hook if the sync has happened.
- MINOR: in `ConnectorEntityService.scala`, the merged import block puts `com.helio.services.*` imports before `com.helio.infrastructure.*`. This is cosmetic.
- Carried from round 4: the prose lines in `helio-env-vars/SKILL.md:35` and `docs/feature-flags.md` describe the flag's current value. They will go stale after the owner flips the flag.
