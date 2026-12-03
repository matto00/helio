# HEL-1960: helio-mcp npm: README, error wording and licence fixes before the first publish

## Description

origin_kind: followup
origin_ticket: HEL-1561

HEL-1561 made helio-mcp publishable to npm. Before the owner pushes the first `helio-mcp-v*` tag, the package page and
the first-run experience need these fixes. `helio-mcp/README.md` becomes the npmjs.com page.

## Changes

1. **Licence (owner ruling 2026-12-02: GPL-3.0-only).** Set `"license": "GPL-3.0-only"` in `helio-mcp/package.json`
   (today `SEE LICENSE IN LICENSE`) and in the root `package.json` (today `ISC`, which contradicts the root `LICENSE`).
2. **Creating a PAT.** The README section shows only localhost commands. Lead with the app's Settings → API tokens page
   for production users; keep the local commands for development.
3. **Links.** The relative link to `../docs/helio-mcp-npm.md` breaks on npmjs.com. Use absolute GitHub URLs for every
   link that leaves the package.
4. **Connection error.** The "Is it running?" wording assumes a local backend. Word it for a production user too (wrong
   URL, network, PAT).
5. **Description.** The `package.json` description says "read + workspace context", which undersells the 80 tools.
6. **Tag-namespace check.** `scripts/check-workflow-tag-namespaces.mjs` treats `[^…]` as negation, which GitHub's
   filter syntax does not define. Reject or handle the pattern explicitly.
7. **Tarball check.** A local run of the tarball-contents check can pass on a stale `dist/`. Build fresh first, or fail
   on a stale build.

## Acceptance criteria

- Each change above is made, with a test where one is cheap (the licence fields, the description, absolute links, the
  tag pattern, the stale-dist check).
- `npm pack --dry-run` still allows only `dist/**/*.js`, README, LICENSE and `package.json`.
- No publish, no tag, no token: the owner publishes.

Owner ruling 2026-12-02: one ticket, dispatched before the first tag.

## Premise validation (orchestrator, against main 960d504d3)

- Items 1, 3, 4, 5, 6 confirmed as stated.
- Item 2: the app has no "API tokens" label. The real UI is the `/settings` route, section heading
  "Personal access tokens" (`frontend/src/features/settings/ui/SettingsPage.tsx`, `ApiTokensSection.tsx`). The README
  must name what the app actually shows.
- Item 4: a network-level failure happens before any HTTP status, so a wrong PAT cannot cause it (a bad PAT is a 401,
  handled on a separate path). The new wording covers URL and network; it must not suggest the PAT for this error.
- Item 7: the check already runs `npm run build` first. The staleness is that `tsc` never deletes outputs whose source
  was removed or excluded, so an orphaned `dist/*.js` survives and passes the allow-list. The main checkout's
  `helio-mcp/dist/` holds such a file today (`contextBudgetFixture.js`, excluded by `tsconfig.build.json`).
- `helio-mcp/README.md` is 583 lines (already over the ~400 limit); this change must not grow it.

Full evidence: `.concertino/runs/HEL-1960/evidence/premise-validation.md`.
