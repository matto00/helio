## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 33ca086cb7a7d7080510400448a3464b86378ab5. The change dir is untracked, so I read the artifacts from disk.

### What I verified (with evidence)

**Round-1 CR1 (D3 must delay boot after `load`): addressed and confirmed empirically.**
- D3 now says that what remains outstanding after `goto`'s `load` is React's render/commit/effect flush or a
  re-navigation. It explicitly rejects module-delay and init-script mechanisms because both delay `load`.
- It names the mechanism: intercept the shell document, replace the entry tag with an inline module that imports
  `/src/main.tsx` 7 s after `load`, and store theme `dark`. It requires the red to be the 5000 ms `data-theme` expect.
  Tasks C1 and 1.3 restate that requirement.
- Vite dev transform (ground truth). I started the lane servers with `start-servers.sh` (lane DB exported in the same
  command) and fetched `curl -H 'Accept: text/html' http://localhost:7543/dashboards`.
  - The served shell has the react-refresh preamble (`import { injectIntoGlobalHook } from "/@react-refresh"`) at
    line 4 and `/@vite/client` at line 9.
  - The entry tag `<script type="module" src="/src/main.tsx"></script>` survives verbatim at line 76, so a literal
    string replace works.
  - `shellRoutingPlugin.ts` rewrites `/dashboards` to `/app.html` server-side, so the browser sees the document at the
    route URL.
- Mechanism probe: `/home/matt/Development/helio/.concertino/scratch/HEL-2111/skeptic-d3-probe.cjs`.
  - Setup: one Chromium page, `page.route("**/dashboards")` limited to the document, `route.fetch()`, entry replaced
    with `addEventListener("load", () => setTimeout(() => import("/src/main.tsx"), 7000))`, theme stored `dark`.
  - Two runs, same result:

    | Run | `goto` resolved | `data-theme` 5 s after `goto` | `auth/me` request | `data-theme` set |
    | --- | --- | --- | --- | --- |
    | 1 | 223 ms | `null` | 8378 ms | `dark` at 8378 ms |
    | 2 | 1896 ms | `null` | 10061 ms | `dark` at 10060 ms |

  - No `pageerror` in either run. The preamble still runs first, so plugin-react's preamble check does not throw on
    the delayed import.
  - Conclusions:
    - `goto` resolves before boot.
    - The old plain-`goto` + default-window `toHaveAttribute("data-theme")` would time out at the 5000 ms expect,
      inside the 30 s test timeout (`playwright.config.ts:184`).
    - A request wait registered before `goto` with a 30 s bound sees `auth/me`, and `data-theme` is already set when
      it does.
- Servers stopped with `stop-servers.sh` (`STOPPED ports=7543,10450`).

**Round-1 CR2 (mutation (b) / `waitUntil`): addressed.**
- D3 says the helper keeps `waitUntil: "load"`.
- D3 and task 2.3 now state that (b) survives the forced-slow case. They make a normal-speed killing test conditional
  on the probe showing `auth/me` before `load`, and otherwise drop (b) with the reason recorded. Task 1.1 records the
  ordering.

**Round-1 CR3 (recorder must see re-navigation): addressed.**
- D1 adds test-side `framenavigated`/`load` marks.
- It adds the contingency that the wait binds to the final document's request, with design.md updated before coding.

**Round-1 CR4 (repeated-green floor): addressed.**
- D5 and task 2.4 require at least 20 runs under the red-producing condition.
- Those greens are labelled non-discriminating if the base never goes red, and the forced-slow test is then the
  discriminating proof.

**Round-1 non-blocking notes:**
- The prod-build question is settled: the new spec stays untagged and runs in the dev project.
- `focus-presence-guard` is now excluded from Impact.
- D4 now says plainly that the dashboard-button and mono `data-type-style` windows still spend a default 5 s.

**AC coverage:**
- AC1: tasks 1.1, 1.2 and 1.4.
- AC2: tasks 2.1 and 2.2, using the HEL-1850 pattern.
- AC3: task 2.4.

**Other checks:**
- No TODO, TBD or placeholders.
- No contradiction between the proposal, design and tasks.
- HEL-2110 and HEL-2112 are kept out of scope.

### Verdict: CONFIRM

### Non-blocking notes
- D3 says "intercepts the `app.html` document". The browser requests the route URL (`/dashboards`), not
  `/app.html`, because the rewrite is server-side. The `page.route` pattern has to match the navigated route and be
  limited to `resourceType() === "document"`. A `**/app.html` matcher would never fire. Task 1.3's required red would
  expose that, but naming it saves a cycle.
- In both probe runs, a second main-frame `framenavigated` fired at boot (8358 ms and 10042 ms). It was react-router's
  same-document navigation, not a reload: `data-theme` stayed set and `auth/me` fired once. D1's recorder must count
  `load` events, or compare document identity, to tell a real Vite reload from this. `framenavigated` alone would
  misreport a reload on every boot.
- The forced-slow spec does not need a login. `auth/me` is issued (and answers 401) without a session, and
  `ThemeProvider` still writes `data-theme`. Leaving the login out keeps the spec fast and the evidence about boot
  only.
