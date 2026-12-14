## Context

`FormPanelView.tsx` is the only dashboard-path caller of a form's schema: one `useEffect` with deps
`[config.dataSourceId, panelId, isFormOwner, retryToken]` calls `fetchDatasetSchema(sourceId)` for the form's owner
and `fetchFormSchema(panelId)` otherwise (`isFormOwner` = `formOwnerId === state.auth.currentUser?.id`).
`FormEditor.tsx` also calls `fetchDatasetSchema`, but only inside the panel editor. `main.tsx` wraps the app in
`React.StrictMode`, which double-runs effects in the dev build only.

The default e2e project is `dev` (`playwright.config.ts`, the HEL-1691 partition): only `@prod-build`-tagged tests run
against `vite preview`. `e2e/hel1819-form-live-region-gap.spec.ts` is untagged, so HEL-2109's "4 fetches for 2 forms"
(`openspec/changes/archive/2026-12-12-fix-form-status-flake/design.md:60`) was measured on the dev build, under
StrictMode. StrictMode's mount, unmount and remount is therefore the leading candidate. A production-path cause stays a
candidate only if the production count shows a double: a remount of the panel body (grid readiness, breakpoint switch,
a panel-list refetch replacing a keyed parent), a second `FormPanelView` instance, or an effect input flipping. An
`isFormOwner` false-to-true flip (the panel list's `ownerId` or the current user arriving late) changes the endpoint, so
it cannot double `/schema` but would cost an extra `/form-schema` request for an owner.

## Resolution of the probe (2026-12-13)

The D1 probe (`probe.md`, commit 0dae50db4) selected arm 0: production makes exactly 1 request per form (owner and
editor); the dev build makes 2, entirely from StrictMode's mount, unmount and remount with unchanged inputs. The owner
answered the arm-0 escalation `dedupe-dev-double` (recorded `escalation.answered`, channel chat, 2026-12-13). So this
change implements arm 2 (the in-flight `formSchemaRequests.ts` dedupe): StrictMode's remount starts while the first
request is still in flight, so the remount joins it. The count is measured on the dev build (untagged spec, red at 2
per form before, green at 1 per form after), and the production build must stay at 1 per form (checked, not
regressed). The spec delta is worded for every build. Standing constraint C1 (production-build count) is retired by
its own exception and replaced by C2.

## Goals / Non-Goals

**Goals:** one schema request per form panel per dashboard load in every build (the dev build under StrictMode
included; production already makes one and must stay at one), for owner and non-owner editor; a dev-build
red-then-green request-count test plus one production re-measure; unchanged rendering, loading, error and retry
behaviour.

**Non-Goals:** caching across dashboard loads or tabs; live update when another tab edits a schema; any other
dashboard-load request; any backend change.

## Decisions

### D1. Probe the cause on a production build before fixing (systematic-debugging law)

Build and serve the production bundle (`npm run e2e:prod-build` path per the lane constraints), sign in as a form
owner, open a dashboard with 2 forms (one a counter form), and count `GET /api/data-sources/:id/schema` and
`GET /api/panels/:id/form-schema` per load; repeat as a non-owner editor. To locate the second caller, use temporary,
uncommitted instrumentation (e.g. a mount counter or `console.trace` in the effect) on a scratch build, and record:
mount and unmount count per panel, which effect input changed between runs (if any), `formOwnerId` and `currentUserId`
at each effect run, and the component stack of each mount. Record the same on the dev build. The fixture's two forms
bind two DISTINCT dataset sources. The finding goes into `probe.md` in the change directory with the paired dev/prod
counts per route, before any implementation code.

StrictMode is proven to be the whole cause when all three hold: the dev build shows 2 requests per form, the production
build shows exactly 1 per form (owner: 1 `/schema`, 0 `/form-schema`; non-owner: 1 `/form-schema`, 0
`/api/data-sources/*`), and the dev-build instrumentation shows mount, unmount, remount with no effect input change.

Alternative rejected: add a cache first and skip the probe. That hides the defect (a needless remount also re-runs the
panel's other effects) and cannot satisfy the ticket's "find both call sites".

### D2. Fix at the source; a keyed request dedupe only if the source cannot be fixed behaviour-preservingly

Ordered rule, applied to the D1 finding:

0. **No production double (StrictMode proven as above).** The production-measure "red before the fix" criterion cannot
   be met, and whether to change code for a dev-only double (which is what spends the dev-project e2e budget) is a
   scope decision the driver note ("a StrictMode-only double is not the bug") and the ticket's motivation disagree on.
   Do not improvise: the executor stops after task 1 and returns the probe; the orchestrator raises an escalation with
   the paired counts and options `close-as-dev-only` (no code change; record the finding) / `dedupe-dev-double`
   (implement arm 2 below, with the red/green count measured on the dev build instead) / `halt`. Recommendation:
   `dedupe-dev-double`, because the e2e budget HEL-2109 ran out of is spent on the dev build. An owner
   `/form-schema` extra caused by a late `isFormOwner` flip on the production build is NOT "no production double": it
   is a production waste and goes to arm 1.
1. If the second request comes from a redundant remount, a duplicate instance or an effect input that changes value
   without changing meaning, remove that redundancy at its source (e.g. a stable `key`, not rendering the hidden
   instance, gating the effect until the input is settled). This is preferred because it removes the waste for every
   effect in the panel, not only the schema fetch.
2. If the redundant mount is required (it cannot be removed without changing behaviour), add a small module beside
   the panel (`frontend/src/features/panels/ui/form/formSchemaRequests.ts`) that shares ONE in-flight promise per key
   (`dataset:<sourceId>` for the owner path, `form:<panelId>` for the non-owner path). Only in-flight sharing, no
   settled-result cache: this bounds the reuse to the overlapping mounts of one load, cannot serve stale data on a
   later load, and never reuses a failure.

   **Entry lifetime is bounded by its subscribers, not only by settlement** (`httpClient` sets no timeout, so a
   request can hang). API: `acquire(key, start) -> { promise, release }`. Each mount's effect calls `acquire` (which
   increments the key's reference count, starting the request via `start()` only when no entry exists) and its
   cleanup calls `release` exactly once. An entry is deleted when its promise settles (success or failure), or when its
   reference count reaches 0 and is still 0 after a `queueMicrotask` deferral, whichever comes first. A deleted entry
   is never revived: a later `acquire` for the key starts a new request. Why a microtask suffices: React 19
   StrictMode's simulated unmount and remount run synchronously in the same commit, so the remount's `acquire` lands
   before the deferred check runs and re-joins the entry; a real unmount (navigation away) leaves the count at 0 past
   the microtask, so the next dashboard load starts a fresh request even if the old one never settled. The module
   builds no URLs (it wraps `fetchDatasetSchema`/`fetchFormSchema`), so the HEL-2117 `/api` lint guard is untouched.

   **Test isolation without editing existing tests:** RTL's auto-cleanup unmounts every rendered tree in `afterEach`,
   which releases every reference; jest-circus awaits hooks, so the microtask runs before the next test renders and
   the map is empty. Acceptance check: the existing `FormPanelView.test.tsx` (whose `:51` test leaves a never-settling
   `ds-1` promise before the `:59-72` Retry test on the same key) and every other existing form test file run as whole
   files with no edits and stay green. If that check fails anyway, add a test-only reset export called from
   `frontend/src/test/jest.setup.ts` `afterEach`, never an edit to an existing test. If the probe shows the second
   mount starts after the first request settled (so in-flight sharing would not help), stop and escalate with the
   evidence rather than inventing a longer-lived cache (that is a product decision about staleness).

Whichever arm applies, `design.md` is updated with the chosen arm and the probe evidence before implementation.

### D3. Refetch triggers (unchanged semantics)

A schema request happens on: first mount in a dashboard load; a change of `config.dataSourceId`, `panelId` or
`isFormOwner`; the Retry action (`retryToken`); a new dashboard load (navigating to the dashboard again). Nothing else
(re-renders, a panel-list refetch with an unchanged config, status polling) triggers one. A failed request (e.g. a
deleted source's 404) still shows the inline error with Retry, and Retry always issues a new request.

### D4. Proof: request count, red first

- (Resolved plan, C2.) An UNTAGGED e2e spec, so it runs on the default dev project under StrictMode, where today's
  double is: red on current code at 2 per form, green at 1 per form after the fix. Per-test users (HEL-2109 lesson).
  The fixture's two form panels (one a counter form) bind two distinct dataset sources, so per-panel and per-source
  counts coincide. Owner variant: exactly 1 `/api/data-sources/<id>/schema` per form panel and 0
  `/api/panels/*/form-schema`. Non-owner editor variant: exactly 1 `/api/panels/<id>/form-schema` per form panel and 0
  `/api/data-sources/*`. Requests are counted with `page.on("request")` from before navigation until both forms show
  their fields, plus a short settle so a late duplicate is seen. Red committed as `.txt` evidence before the fix.
- One production re-measure after the fix (`npm run e2e:prod-build` path, the probe's method; not committed as a
  tagged spec): owner and editor stay at exactly 1 per form. Recorded in the change dir.
- Two forms bound to the SAME source are out of this fixture: under arm 2 they would share one `/schema` request
  (key `dataset:<sourceId>`), which the spec scenario's "at most once per form panel" allows.
- Jest: render two `FormPanelView`s under `React.StrictMode` with the services mocked and counted (red today at 2 per
  form, green at 1); plus a lifetime case: mount, unmount everything while the request is pending, flush microtasks,
  mount again, and expect a NEW request; plus Retry after a rejected request issues a new request.
- Mutation check: bypassing the dedupe turns the e2e and jest counts red; removing the zero-reference release turns
  the lifetime case red.
- Existing form tests (owner, non-owner, counter, deleted-source error + retry) run as whole files with no edits and
  stay green.

## Risks / Trade-offs

- [The probe finds a cause in shared grid code] -> keep the fix minimal and behaviour-preserving; any wider remount
  issue beyond forms is listed as a follow-up candidate, not fixed here.
- [e2e request budget] -> the new spec uses per-test users and few navigations.
- [In-flight dedupe shares one promise between two mounts] -> each mount keeps its own `cancelled` flag, so an
  unmounted instance never sets state.
