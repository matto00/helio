## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/dedupe-form-schema-fetch/HEL-2113`.
- Read ticket.md, proposal.md, design.md, tasks.md and specs/form-panel-rendering/spec.md. Compared the delta with
  `openspec/specs/form-panel-rendering/spec.md:130-144`. The MODIFIED requirement keeps both existing scenarios and
  adds the bound plus two new scenarios. The delta is well-formed.
- Design Context claims about `FormPanelView.tsx` are accurate. There is one effect at lines 107-130 with deps
  `[config.dataSourceId, panelId, isFormOwner, retryToken]`. `isFormOwner` is computed at line 52. `main.tsx:117`
  wraps the app in `React.StrictMode`.
- **Design Context premise is false.** It says the e2e suite "runs against a production build (`e2e/prod-build.guard.ts`),
  so StrictMode cannot explain the reported double". Ground truth disagrees:
  - `playwright.config.ts:32-39` says that with `HELIO_E2E_PROD_BUILD` unset, "the only project is `dev` (every test
    except the tagged ones)". Only tests tagged `@prod-build` run against `vite preview`.
  - `e2e/hel1819-form-live-region-gap.spec.ts` is the spec HEL-2109 rewrote (commit 038ca557d), and the 4-call
    observation came from it. It has 0 `@prod-build` tags (`grep -c` = 0), so it runs on the Vite dev build under
    StrictMode.
  - The observation's source is `openspec/changes/archive/2026-12-12-fix-form-status-flake/design.md:60` and
    `pr-notes.md:20` ("4 fetches for 2 forms"). That is dev-build data.
  - So StrictMode's dev-only double effect run fully explains the reported 2x. It is the leading hypothesis, not one
    that is ruled out. The likeliest D1 result is "exactly 1 request per form on a production build".
- The D1-then-D2 ordering is sound in principle: probe first, then fix at the source, then fall back to a keyed
  in-flight dedupe, and escalate rather than add a settled cache. The D2 arms are clear for the outcomes they cover.
  But D2 has no arm for the most likely outcome, which is no production double.

### Verdict: REFUTE

### Change Requests
1. **Correct the false premise in design.md Context.** Remove "The e2e suite ... runs against a production build, so
   StrictMode cannot explain the reported double". Replace it with this:
   - the default e2e project is `dev`, per `playwright.config.ts` HEL-1691 partition;
   - `hel1819-form-live-region-gap.spec.ts` is untagged, so HEL-2109's count was taken on the dev build;
   - StrictMode is therefore the leading candidate. A remount or a second instance stays a candidate only if the
     production count shows it.
2. **Add the missing D2 arm for "no production double".** Specify the decision when D1 measures exactly one request
   per form on the production build, for both owner and non-owner, while the dev build shows two. In that case
   the "red before the fix" AC cannot be met on the production measure. Two options look reasonable: stop and
   escalate with the paired dev/prod counts, or make the dev-build double the target. The second option is a scope
   decision. The ticket's driver note says the dev double "is not the bug", but the e2e budget that flaked is consumed
   on the dev build. Either way, the design must say which applies; it must not be improvised. Because that driver
   note conflicts with where the budget is actually spent, I recommend escalating in this case. Also state the D1
   evidence that proves the StrictMode attribution. For example: the dev count is 2, the prod count is 1, and the
   mount instrumentation shows a mount, unmount and remount with no input change.
3. **D4 must name the production-build mechanism.** Tag the new count spec `@prod-build` and run it with
   `npm run e2e:prod-build` (`HELIO_E2E_PROD_BUILD=1`, behind `prod-build.guard.ts`). An untagged spec runs on the dev
   build, where StrictMode would make it red for the wrong reason, both before and after any fix. Name
   `npm run check:e2e-prod-build-projects` in tasks 4.x. Tasks 2.1, 2.2 and 4.1 should say the red and green runs are
   production-build runs.
4. **Tighten what the count asserts.** First, the owner variant must also assert zero `/api/panels/*/form-schema`
   requests. Today D4 counts only `/schema` "per form source". An owner `isFormOwner` false-to-true flip would cost
   one extra `/form-schema` request and would pass vacuously. Second, define the count per form panel, not per
   source, and require the fixture's two forms to bind two distinct sources. The spec scenario says "exactly one
   schema request per form panel". The D2 arm-2 key `dataset:<sourceId>` would merge two panels that share one
   source, so "per panel" and "per source" disagree in that case. If two forms bind the same source, state whether
   one request or two is expected. Make the spec scenario and D4 agree on that.

### Non-blocking notes
- D1 should record `formOwnerId` and `currentUserId` at first effect run. The panel-list `ownerId` arrives
  asynchronously, so an owner may briefly be treated as a non-owner. The Context correctly notes that this alone
  cannot double `/schema`, but it can add a wasted `/form-schema` request. Change Request 4 covers that.
- tasks.md has an empty "## Standing Constraints" heading. Either fill it with the lane-constraints reference or
  remove it.
