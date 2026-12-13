# HEL-2118 root cause

## Verdict: H0, budget exhaustion on a slow leg. The palette is not defective.

Evidence: `evidence/ci-trace-analysis.txt` (attempt-1 traces of all four runs, artifacts selected by `created_at`, ids
recorded there) and `evidence/unfixed-plain-and-under-load.txt` (local probe).

| Design rule | Observed | Verdict |
| --- | --- | --- |
| H0: few/no presses, earlier steps inflated with the slowdown | owner `goto("/")` starts with 2.3-4 s of 30 s left; 0-2 presses dispatched in all four traces; the whole test ran 1.3-1.45x slower than its passing rerun (20.5-24.7 s) | ACCEPTED |
| Palette defect: several presses with real time left, app booted, each counting 0 | never; the grantee's identical `openPalette` opens on press 2 in all four runs (press 1 lands before the listener, costing ~0.3 s) | REJECTED |
| 429 | none in the traces' API calls | REJECTED |
| Leg-10 neighbour state | only slowdown (evidence tests 1.24-1.58x slower), no state seen | REJECTED as a cause; it is the load source |

The test is one 21-25 s sequence on a healthy CI runner (two registrations, ~16 s grantee phase with three document
loads, then the owner phase), so a 1.3-1.45x slowdown leaves no headroom and the 30 s clock stops wherever it is, which
is the last step (:152-153) in three of four traces (the fourth runs out earlier in the same way).

## Probe
`e2e` spec unchanged, run with N niced busy loops (exact PIDs recorded and stopped). 6 loops: 19.5-20 s (CI-pass
level); 9 loops: 28.9-30.4 s, 6 of 10 time out, stopping at :132 openPalette, :127, :157, :70 as the clock runs out;
owner trace identical to CI (goto "/" starts ~26 s, 1-3 presses). Plain 10x: 13.6-13.9 s all pass (guard, not proof).
Local machine is ~1.5x faster than CI, hence 9 loops to reach CI's failing absolute timeline.

## Fix (chosen, measured in `evidence/fixed-green-and-mutation.txt`)
1. Split the test at the grantee/owner seam (design Decision 3): the owner-private-row check becomes its own test.
2. The grantee test's owner registers over `page.request` (the session cookie lands on the page context) instead of a
   UI login plus `/dashboards` shell load that test never uses (~7 s of its budget).
Every assertion is kept. The split alone was measured NOT enough (grantee test 25-30 s, 5/10 timeouts under the
probe load: the owner tail was only ~3 s); with both, under the same load the grantee test is max 22.3 s / p90 21.6 s
and the owner-row test max 17.6 s (budget 30 s), the unfixed test 10/10 red. The owner-row test keeps the UI login:
a bare API register leaves `/` on the landing page (no signed-in hint), so it would never open the palette.
Rejected: a longer timeout, retries, `test.slow()` (non-goals); a boot wait alone (shaves ~0.3 s, not the overrun).

## Sibling specs
`hel516-palette-quick-create`, `hel1634-logout-user-switch`, `hel519-recent-navigation`,
`hel503-palette-global-resource-search` share the helper shape, not the cause: under the probe load all 25 pass, the
slowest printed 16.2 s. Unchanged. Incidental (not fixed): `openPalette`'s first press lands before the keydown
listener on a fresh `goto` in every trace (count 0, second press opens), costing ~0.3 s.
