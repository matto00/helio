import { expect, type Page } from "@playwright/test";

// HEL-1789: the shared half of e2e/state-surface-contrast-guard-*.spec.ts, moved here verbatim (only `export` added, the route loop wrapped
// in `registerRouteCells`, and one comment naming the split hel1582-mobile-pipeline spec updated) when the spec was split
// so CI's file-level sharding can place the parts on different legs. The comment that opened the spec follows.

// HEL-866 — the mechanical, RENDERED state-surface contrast guard (AC5,
// design.md D4). Walks the RUNNING app (not a static parse of theme.css or
// component CSS) enumerating interactive elements straight from the DOM,
// resolves each one's real painted backdrop by walking the rendered
// ancestor chain and accumulating alpha (D4.2), forces real hover/focus,
// alpha-composites the resulting colour over the resolved backdrop (D4.3),
// and fails on any pair measuring below CONTRAST_THRESHOLD (1.10, derived
// in design.md D3 / e2e/support/stateContrast.mjs).
//
// A static/grep design was proposed first and REJECTED at the design gate:
// it resolves the element's OWN base background, which is transparent for
// 72% of state declarations (including .command-palette__item, the exact
// call site HEL-496 fixed) and would require a ~116-entry hand-curated
// allowlist — precisely what AC5 forbids ("a hand-picked component list fed
// to an automated comparator is a manual check wearing a machine's
// clothes"). See design.md D4 for the full rewrite rationale.
//
// RUNTIME BUDGET (task 2.9): 10 views (1 shared chrome view + 6 route
// `<main>` bodies + modal + command palette + one ActionsMenu instance) x 2
// themes x up to MAX_ELEMENTS_PER_VIEW/view (SAMPLED across the full
// visible-match set, not the first N in DOM order) x 2 forced states
// (hover, focus) = a bounded, printed element count per run (task
// 2.7/5.2a), test.setTimeout(360_000) headroom. The cells in THIS file's parts run at 1440x900 (fine pointer): no
// state-background declaration was viewport-gated when they were written. HEL-1649: that stopped being true with the
// redesign (phone shell, mobile pipeline, 1100px tweaks), so the layouts that exist only at 1100 / 768 / 390 px are
// measured by `state-surface-contrast-guard-narrow-1100-768.spec.ts` and
// `state-surface-contrast-guard-narrow-390.spec.ts` (see support/state-surface-contrast-guard-narrow.ts for
// the width matrix, the fine-pointer reasoning and the scope note).
//
// evaluation-1.md CR1 — corrected in place. The chrome (command bar +
// sidebar) used to be included in EVERY route's un-scoped `page.locator
// ("body")` query, and `collectCandidates` sliced the first
// MAX_ELEMENTS_PER_VIEW matches in DOM order BEFORE filtering for
// visibility. Chrome renders before `<main>` in the DOM, so ~10 shared
// elements identical on every route crowded out page content — measured
// live on `/settings`: the guard covered 2 of 36 in-`<main>` interactive
// elements (5.5%). Fixed two ways, not one: (1) chrome is now probed
// EXACTLY ONCE per theme, as its own view (`chrome`), scoped to
// the whole body minus `<main>` and the context list (command bar + icon rail); every route view is scoped to
// `page.locator("main")` so it measures page content only, never chrome.
// (2) `collectCandidates` now visibility-filters the FULL matched set
// first, then SAMPLES evenly across it (not `slice(0, cap)`), and returns
// the true total alongside the sampled count so a route with more elements
// than the cap is visibly under-sampled in the log rather than silently
// truncated from the front. AC2's "complete sweep" is scoped accordingly:
// complete within `<main>` + the named overlays, up to
// MAX_ELEMENTS_PER_VIEW per view (task 5.2a's per-view counts make the
// actual coverage legible rather than implied by a single headline total).
export const CSRF_HEADER = "X-Helio-Requested-With";
export const MAX_ELEMENTS_PER_VIEW = 24;

export const AUTH = { prefix: "hel866", displayName: "HEL-866" } as const;

// HEL-1288 — the guard used to be ONE serial test (~4.6 min, a hard floor on any worker/shard).
// It is now one independently schedulable test per cell: theme x {chrome, each route, overlays}.
// The measured population is unchanged: every cell runs the SAME probeView / partition code the
// unsplit walk ran, on the same seed, in the same theme. `mode: "parallel"` is scoped to this
// file only and there are NO beforeAll/afterAll hooks (hooks would make Playwright chunk the
// cells back into one group). Every cell registers its own fresh user and seeds its own data.
//
// Assertion mapping vs the unsplit run: per-element failure verdicts are per cell (a failing
// element fails the suite either way); `assertPartitioned` was already per-route and is
// unchanged; the run-wide `unresolvedFraction < 0.5` ceiling is now PER CELL (stricter) and each
// cell logs its own fraction.
export const THEMES = ["dark", "light"] as const;
export type Theme = (typeof THEMES)[number];
export const DASH_NAME = "HEL-866 Guard Dashboard";
export const SECOND_DASH_NAME = "HEL-866 Guard Dashboard B";
export const PIPELINE_NAME = "HEL-866 Guard Pipeline";
export const SOURCE_NAME = "HEL-866 Guard Source";

/** Accessible name of the spine card's source-sample refresh button. */
export const sampleRefreshName = () => `Refresh sample of ${SOURCE_NAME}`;

/** HEL-1806: waits until the spine card's refresh button is visible AND enabled (web-first, never a sleep). It is
 *  absent until access resolves and disabled while the sample loads, and the stamp skips disabled elements. Shared
 *  by the 1440 cell and the narrow cells so the two cannot drift. */
export async function awaitSampleRefreshReady(page: Page) {
  const refresh = page.getByRole("button", { name: sampleRefreshName() });
  await expect(refresh).toBeVisible();
  await expect(refresh).toBeEnabled();
}
// HEL-1805: the no-auth REST connector seeded for the `/connectors` cells only. The `.invalid` TLD (RFC 6761) never
// resolves, so creating or listing it makes no outbound call, and the guard never clicks "Test connection".
export const CONNECTOR_NAME = "HEL-866 Guard Connector";

// `/sources/:id` and the `*/review` routes remain deliberately excluded — named here rather than
// left implicit, per design.md D6.2. Runtime ids are resolved inside the cell; titles and logged
// view names use the static label.
export type RouteKey =
  | "/home"
  | "/dashboards"
  | "/sources"
  | "/pipelines"
  | "pipeline-detail"
  | "/connectors"
  | "/chat"
  | "/settings";
// Densest routes first (measured cell time on CI: /settings and pipeline-detail ~21 s, the rest 6-12 s).
export const ROUTE_KEYS_HEAVIEST_FIRST: RouteKey[] = [
  "/settings",
  "pipeline-detail",
  "/sources",
  "/pipelines",
  "/home",
  "/dashboards",
  "/chat",
  "/connectors",
];

export type Counts = {
  resolved: number;
  unresolved: number;
  pass: number;
  fail: number;
  advisory: number;
};

// The chrome (command bar + sidebar nav row) is probed once per theme, scoped to `body` excluding
// `<main>` and the sidebar's per-route rail. See the unsplit guard's history: the `.app-skip-link`
// sits OUTSIDE `.app-command-bar`/`.app-rail`, so a container scope cannot reach it. HEL-1574: the rail
// is chrome (probed with the command bar); the context list has its own per-route view.
export const CHROME_EXCLUDE = "main, .context-list";
