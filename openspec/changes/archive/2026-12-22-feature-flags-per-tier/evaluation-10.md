## Evaluation Report — owner-approved fix round plus the HEL-2215 merge, HEAD e17d9572d (evaluation-10.md)

Reviewed HEAD: `e17d9572d8cd5b4f228d9c3b44f40668741d79f7`. It contains:
- `cb84ee736`, the red test;
- `99ae4c3bb`, the fix;
- `e17d9572d`, a merge of origin/main at HEL-2215 `ed3de9e81`.

The owner's approved scope is `NEXT_ON_EXTEND_5` in `workflow-state.md`.

Every backend run, jest run and repo gate below ran in a clean scratch `git worktree add --detach` of this exact SHA, which I removed afterwards. The e2e runs are the exception: they ran in the lane worktree against the C1 lane-start backend. Logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-2216/eval10/`.

### Correction to evaluation-9

evaluation-9 attributed the hel514 `:59` desktop flake to main's code: a StrictMode double fetch of `/api/connectors`. **That was wrong.** skeptic-final-5's trace evidence shows the cause was this PR:
- this PR removed `google_sheets` from `FALLBACK_CONNECTOR_BRANDS`;
- so a modal reopened on `google_sheets` rendered the REST form until `/api/connector-brands` answered;
- since HEL-2213, that REST form has its own Retry, which the test focused and which then unmounted.

My evaluation-9 reasoning only examined the connector-picker code path, and it said I had not confirmed against main. Do not file the follow-up it suggested ("StrictMode double fetch").

### Phase 1: Spec Review — PASS

**Scope against `NEXT_ON_EXTEND_5`.** `git diff --stat 6e2ebe967 99ae4c3bb` contains only:
- `useConnectorBrands.ts`, which exposes whether the list has loaded (item 1);
- `AddSourceModal.tsx`, which does not fall back to `rest_api` for a reopened brand while the list is pending (item 1). Sheets stays out of the fallback list (`connectorBrands.ts` is untouched);
- the red-first jest test `AddSourceModal.reopenPending.test.tsx` (item 2);
- e2e evidence for `:59` (item 3).

The one addition beyond those items is `SourceNameField.tsx`, which pulls out the four identical "Source name" blocks. This is required, not scope creep:
- `AddSourceModal.tsx` was 400 lines at `6e2ebe967` (399 on main), and the fix would have taken it past ~400;
- CONTRIBUTING.md:24 says a change that pushes a file past ~400 lines must split it in the same PR;
- it is now 386 lines.

No other app code changed, and there is no migration or schema change. The non-retired CONSTRAINTS C1 and C2 hold.

**Is the fix correct and minimal?** Yes. I checked these points:

- **Can "Loading…" stick?**
  - `awaitingBrand = !brandsSettled && !brands.some(b => b.id === brandId)`, and `settled` becomes true in both `.then` and `.catch` (`useConnectorBrands.ts`).
  - **Failed fetch:** settles, then falls back to REST. Test 2 covers this, and it was green both before and after the fix.
  - **Loaded without the brand (flag off):** settles, then falls back to REST. Test 3 covers this.
  - **Slow fetch:** "Loading…" shows until the answer arrives. That is the intent.
  - **Remount or StrictMode double mount:** the effect's cleanup sets `cancelled` only for its own run. The second effect run makes a fresh fetch, which sets `settled`, and a remount starts again from `settled: false` with a new fetch. So it cannot stick.
  - **Residual:** `httpClient` (`axios.create`) has no timeout, so a request that never answers or errors keeps "Loading…" up. This applies only to a reopened brand that is not in the fallback list. The brand picker stays rendered above it, and the user can pick another tile or close the modal. Non-blocking; see the suggestions.
- **Can an ordinary (non-reopen) open hit the pending path?** No.
  - `brandId` starts as `reopened?.brandId ?? "rest_api"`, and `rest_api` is in the fallback list.
  - `selectBrand` can only receive an id from the tiles in `brands`.
  - So `brands.some(b => b.id === brandId)` is always true unless the modal was reopened on a brand that is not in the fallback list.
- **Render order.** `brandForm && selectedBrand ? … : awaitingBrand ? Loading : …`.
  - While a brand is pending, `selectedBrand` falls back to `rest_api`, which has no `BRAND_FORMS` entry (only `google_sheets` has one, `brandForms.ts:23`). So the Loading branch is reached.
  - The footer is also held back (`configureFooter` has `!awaitingBrand`).
- **`SourceNameField` keeps the markup.** I compared it line by line with the four removed blocks:
  - the same `div.add-source-modal__field` with a `label.add-source-modal__label` (`htmlFor={id}`, text "Source name");
  - the same `TextField` with `ref`, `id`, `value`, `onChange`, `placeholder`, `aria-label="Source name"` and `aria-invalid`;
  - the same TextField module (`shared/ui/TextField`);
  - the ids (`source-name-static`, `-text`, `-pdf`, `-image`) and placeholders passed in are the same as before.

  It moves code without changing behaviour.
- **Does the red test really fail on the parent code?**
  - The test file was rewritten in the fix commit: the host now mounts on a button press instead of inside an effect. So the red commit's run is not enough on its own.
  - I put back `AddSourceModal.tsx` and `useConnectorBrands.ts` from `6e2ebe967` (cb84ee736's parent) in the scratch copy and ran the **final** test file: `Tests: 1 failed, 2 passed`. The failing test is "shows no REST form while the list is pending…" (`Expected: false, Received: true`).
  - On HEAD: `3 passed`.

  The test is red on the old code, green on the fix, and its two fallback tests were not weakened.

### Phase 2: Code Review — PASS

**The HEL-2215 merge (`git show --remerge-diff e17d9572d`).** There are exactly four conflict resolutions, each keeping both sides, and no other hand edit:
- `ApiRoutes.scala`: the imports have both `SchemaUnits` and `FeatureFlagResolver`, and the constructor has both `featureFlags` and `schemaUnits`.
- `ApiRoutesTree.scala`: `SourceRoutes` and `SourcePreviewRoutes` take HEL-2215's `schemaUnits`, and `ConnectorRoutes` keeps this PR's `featureGate`.
- `SourceReadLimits.isLimitError` keeps `e == FeatureFlags.GoogleSheetsOffMessage` and adds `SchemaReadLimits.isLimitError(e)`. The Sheets-off text is still a limit error, so it is still answered as a 422. HEL-2215's own messages are added, nothing is removed, and their mapping is HEL-2215's own.
- `SourceService.scala` imports `AuthRefusal`, `FeatureGate` and `SchemaUnit`. HEL-2215's other changes in that file only thread a `unit: SchemaUnit` through `createSql`/`createRest`/`dryRun*`, which leaves the Sheets gate in `validateRestCreate` and the gated token source on every read path.

There is no semantic conflict. The full suite below runs `FeatureFlagSheetsReadSpec` (shard 6), which asserts the 422, and `FeatureFlagSheetsRunSpec` (shard 3), together with all of HEL-2215's specs.

**Backend, full suite.** I ran it in CI's exact partition: `HELIO_TEST_SHARD_INDEX=0..7`, `HELIO_TEST_SHARD_COUNT=8`, `testFull`, as `HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g`, each shard under 600 s.

| shard | suites | succeeded | failed | canceled |
| --- | --- | --- | --- | --- |
| 0 | 150 | 1552 | 0 | 2 |
| 1 | 167 | 1623 | 0 | 4 |
| 2 | 168 | 1632 | 0 | 2 |
| 3 | 168 | 1552 | 0 | 4 |
| 4 | 168 | 2020 | 0 | 3 |
| 5 | 168 | 2009 | 0 | 1 |
| 6 | 167 | 2476 | 0 | 5 |
| 7 | 167 | 1640 | 0 | 1 |
| **total** | **1323** | **14,504** | **0** | **22** |

- Aborted suites: 0.
- 16 of the 22 cancels are the env-gated tests that were also cancelled in evaluation-9.
- The other 6 are HEL-2215's measurement specs, gated on `HELIO_SCHEMA_HEAP_EVIDENCE_PATH`, `HELIO_SHA_EVIDENCE_PATH` or `HELIO_SLEEPER_PATH`: `SchemaReplyConcurrentHeapSpec`, `SchemaReplyFixedHeapSpec`, `SchemaRunPathHeapSpec`, `SchemaBodyShaSpec`, `SchemaHeldSetMeasureSpec` and `RunRootReadAndBaselineSpec`.

**Jest, full `npm test`** (root, then frontend), split with `HELIO_JEST_SHARD=1/2` and `2/2` and 2 workers:

| | suites | tests | failed |
| --- | --- | --- | --- |
| Root | 140 | 1,423 | 0 |
| Frontend | 1,373 | 13,743 | 0 |

The frontend count is evaluation-9's 13,740 plus the 3 new tests.

**Gates**, all exit 0:
- `format:check`, `typecheck`
- `check:e2e-types`, `check:helio-mcp-types`, `check:schemas`, `check:scala-quality`
- `check:repo-integrity`, `check:openspec`, `check:spec-structure`
- `check:no-credential-leak`, `check:tokens`, `check:jest-shards`, `check:eslint-ts-rules`
- `eslint --max-warnings=0` on the four JS/TS files changed since `6e2ebe967`

**Hooks.** All three commits were made with `git commit -n`. Each one says so in its message, explains why (CON-313 is not yet synced) and lists the gates it ran by hand. My own fresh gate runs above cover the content.

**Code quality.**
- `ConnectorBrandsState` is typed.
- The comments explain why the loading state exists.
- The reopen test drives the hook through a controllable `listConnectorBrands` mock instead of timers.

### Phase 3: UI Review — PASS

**Set-up.** I used the C1 lane-start backend:
- `stop-servers.sh`;
- `scripts/e2e-backend.sh lane-start` with the lane `DATABASE_URL` and `DB_USER`, `ANTHROPIC_API_KEY` empty, and `HELIO_FEATURE_FLAGS=googleSheets=owner`;
- `start-servers.sh` (it reused that backend; `assert-phase.sh servers` printed PASS);
- Playwright with 2 workers.

**Runs:**
- `hel514-google-sheets-connector-list.spec.ts:59`, desktop, `--repeat-each=16`: **16 passed, 0 failed** (`e2e-59-repeat16.txt`). Before the fix, evaluation-9 and the skeptic saw it fail 3 of 34 and 3 of 16.
- Once each — `hel514-google-sheets-return`, `hel514-google-sheets-connector-list`, `hel514-google-sheets-form`, `hel2213-rest-connector-list-failure`, `hel2225-add-source-row-cap-notice`, `hel2216-feature-flag-sheets-tile`, `hel2181-add-source-brand-tiles`: **32 passed** (`e2e-once.txt`).

**The loading state.** It is a `role="status"` line in the existing `add-source-modal__preview-hint` style, so it introduces no new token or component.

**Cleanup.** I stopped the servers with `stop-servers.sh` (`STOPPED ports=7648,10555`), and neither port answers. I removed the scratch worktree.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- A `/api/connector-brands` request that never settles keeps "Loading…" up indefinitely for a modal reopened on a brand that is not in the fallback list, because `httpClient` has no request timeout. The brand picker stays usable, so the user is not trapped. A bounded wait (for example, settling after a few seconds) would remove the edge case. It is outside the approved scope, so it is not required here.
- The merged import order in `ConnectorEntityService.scala` (`services.*` before `infrastructure.*`) is still cosmetic. skeptic-final-5 already noted it.
