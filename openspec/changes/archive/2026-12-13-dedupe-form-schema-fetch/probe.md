# HEL-2113 probe: form schema requests per dashboard load

Fixture: the HEL-1819 `FormStack` (a note form and a counter form bound to two DISTINCT dataset sources, plus five
non-form panels), driven at 1280x900 on a fresh per-test user, as the owner and as a non-owner editor grantee.
Requests counted with `page.on("request")` from before `page.goto` until both forms showed their fields plus a 3 s
settle. Lane DB `helio_hel2113`, ports 7545/10452. The probe spec was temporary and is not committed.

## Paired counts (GET requests per load)

| Build | Principal | `/api/data-sources/:id/schema` | `/api/panels/:id/form-schema` |
| ----- | --------- | ------------------------------ | ----------------------------- |
| dev (StrictMode) | owner | 4 (2 per form) | 0 |
| dev (StrictMode) | editor | 0 | 4 (2 per form) |
| production (`npm run e2e:prod-build`, vite preview) | owner | 2 (1 per form) | 0 |
| production (`npm run e2e:prod-build`, vite preview) | editor | 0 | 2 (1 per form) |

## Caller of the second request (dev build, temporary uncommitted logging in `FormPanelView`)

Per form, in order: `mount`, `effect`, `unmount`, `mount`, `effect` (both forms mounted, then both unmounted, then both
remounted: React.StrictMode's mount/unmount/remount cycle). Every effect run logged identical inputs:
`panelId`, `config.dataSourceId`, `retryToken=0`, owner run `formOwnerId == currentUserId` (`isFormOwner=true`) and editor
run `formOwnerId` undefined (`isFormOwner=false`). No input changed between the two effect runs, no second
`FormPanelView` instance, no `isFormOwner` flip (so no extra `/form-schema` for an owner either).

## Verdict

D1's StrictMode condition holds on all three counts: dev shows 2 per form, production shows exactly 1 per form (owner: 1
`/schema`, 0 `/form-schema`; editor: 1 `/form-schema`, 0 `/api/data-sources/*`), and the dev instrumentation shows
mount, unmount, remount with no effect-input change.

D2 arm selected: **arm 0** (no production double). The production "red before the fix" criterion cannot be met. Per D2,
the executor stops after task 1.4; the orchestrator raises the escalation with options `close-as-dev-only` /
`dedupe-dev-double` / `halt`. No implementation code was written.
