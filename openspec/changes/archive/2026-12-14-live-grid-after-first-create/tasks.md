## Standing Constraints

- [C1] Red evidence is the throwaway probe's failing `closest(".crossfade__skeleton")` assertion under the hold, never a claim that a spec itself went red; the probe spec is deleted before every commit.

## 1. Setup

- [x] 1.1 Lane DB `helio_hel2128`, `cd frontend && nice -n 19 npm ci`, servers via start-servers.sh with DATABASE_URL exported in the same command; verify /health and the viewport each site runs at

### Tests

## 2. Probe and decide (red first)

- [x] 2.1 Probe hel1575 `:45` (POST-gated hold, D1/D2); record verdict in decisions.md
- [x] 2.2 Probe hel968 `:165` along its own `/dashboards` path (D2); record verdict in decisions.md
- [x] 2.3 Probe hel910 `:260` along its own `/dashboards` empty-state CTA path (D2); record verdict in decisions.md
- [x] 2.4 Probe hel1392 `setViewport` desktop count at `:202`/`:216` on its own terms plus the code check (D3); record verdict
- [x] 2.5 Save the red probe output as `probe-red.txt` in the change dir, delete the probe spec, check `git status`, commit (before any spec edit)

## 3. Changes

- [x] 3.1 (cycle 2: no site swapped; hel968/hel910 refuted by the spec's own toBeHidden step, hel1575 D8 fallback, hel1392 not confirmed) Swap each confirmed site to `await waitForPanelGrid(page, n)` (import from `./support/panelGridReady`); leave unconfirmed sites unchanged with the reason in decisions.md
- [x] 3.1a (D8 fallback (c) taken: measured distances collapsed the 0 and 300 ms cases; hel1575 unchanged) hel1575 swap per D8: keep create-to-reload distances measured from the POST response (`Math.max(0, delayMs - elapsed)` after `waitForPanelGrid`), or fall back to unchanged per D8
- [x] 3.1b Record each hel1575 case's measured create-to-reload distance in decisions.md (timing log not committed), plus the hel910 `:193` out-of-scope line (D9)
- [x] 3.2 Green probe under the hold (waitForPanelGrid TIMED_OUT while held, resolves after release) saved as `probe-green.txt`; probe spec deleted again
- [x] 3.3 Lint, typecheck and format check pass for the changed specs

## 4. Verification

- [x] 4.1 (no spec changed, so no repeat-each applies; see verification.txt) Each changed spec passes `--repeat-each=10 --workers=2` (one batch at a time); output saved as .txt; no 429 in any trace
- [x] 4.2 Each examined but unchanged spec passes once with `--workers=2`; output saved as .txt
