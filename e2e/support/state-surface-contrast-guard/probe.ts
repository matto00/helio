import { type CDPSession, type Locator, type Page } from "@playwright/test";
import {
  classifyState,
  compositeStack,
  CONTRAST_THRESHOLD,
  parseColor,
  type StateVerdict,
} from "../stateContrast.mjs";
import { forceFocusVisible } from "../forceFocusVisible";
import { settleTransitions } from "../settleTransitions";
import { type ElementResult, describeElement, readBackdrop, readSnapshot } from "./backdrop";
import { collectCandidates } from "./partition";
import { MAX_ELEMENTS_PER_VIEW } from "./constants";

/** Runs the full contrast probe (backdrop + before/during, both hover and
 *  focus) against every candidate in `view` under the current theme, and
 *  accumulates results into `results`/`counts`. */
export async function probeView(
  page: Page,
  client: CDPSession,
  viewName: string,
  theme: string,
  scope: Locator | undefined,
  results: ElementResult[],
  counts: { resolved: number; unresolved: number; pass: number; fail: number; advisory: number },
  excludeSelector?: string,
  /** HEL-1805: when passed, receives the doc ids of the candidates actually PROBED (the sampled set), as opposed to
   *  the returned `docIds`, which covers every visible element whether or not it was sampled. */
  sampledDocIds?: Set<string>,
): Promise<Set<string>> {
  const { candidates, totalVisible, docIds } = await collectCandidates(
    page,
    scope,
    MAX_ELEMENTS_PER_VIEW,
    excludeSelector,
  );
  for (const c of candidates) if (c.docId) sampledDocIds?.add(c.docId);
  // Task 5.2a — per-view visible/sampled counts, printed unconditionally so
  // a population collapse is visible in the log rather than hidden behind
  // a single run-wide total (evaluation-1.md CR1).
  console.log(
    `[HEL-866 guard] view "${viewName}" (${theme}): ${totalVisible} visible interactive element(s), sampled ${candidates.length}`,
  );
  for (const cand of candidates) {
    const base = await readSnapshot(cand.locator);

    for (const forced of ["hover", "focus"] as const) {
      let clearFocus: (() => Promise<void>) | null = null;
      try {
        if (forced === "hover") {
          // HEL-1805: a forced hover scrolls the element into view WITHOUT a hit-target check, and Playwright parks it
          // against the scroll container's edge, where a sticky column (the connectors table's Actions column) can sit
          // on top of it: the pointer then lands on the sticky cell, the candidate never gets `:hover`, and the probe
          // reads a false "nothing changed" (measured: the Credential / Dependents headers at 390px, hover=false with
          // the pointer over `.connectors-page__th--actions`). Centre the candidate horizontally first so the
          // pointer reaches the element itself; a no-op where nothing scrolls sideways.
          // Cycle 4 — several row-hosted triggers (e.g. `.dashboard-list__
          // item-row .actions-menu__trigger`, and its `SourceListTable`/
          // `PipelinesPage` siblings, all newly reachable via the sidebar-
          // rail view) are clipped to a 1x1 box until their PARENT row's
          // own `:hover` reveals them (`DashboardList.css`) — hovering the
          // trigger directly, even with `force: true`, never triggers the
          // row's `:hover`, so the trigger's own hover styling never
          // engages and the probe reads a false "nothing changed". Hover
          // the immediate parent first (harmless where it isn't needed) so
          // any such reveal-on-ancestor-hover state actually activates.
          await cand.locator
            .evaluate((el) => el.scrollIntoView({ block: "nearest", inline: "center" }))
            .catch(() => {});
          await cand.locator
            .locator("xpath=..")
            .hover({ force: true, timeout: 1000 })
            .catch(() => {});
          await cand.locator.hover({ force: true, timeout: 2000 });
        } else {
          clearFocus = await forceFocusVisible(client, cand.locator);
        }
      } catch {
        continue; // element not actionable for this state — skip, not a false pass
      }
      // Settle the transition before reading (design.md D4/"Repeat for
      // every theme"; theme.css's --app-transition is 0.16s — mid-
      // transition, Chromium serializes the interpolated colour as
      // `oklab(...)` rather than `rgb()`/`color(srgb ...)` (confirmed by
      // direct probe against this app), which stateContrast.mjs's
      // parseColor correctly refuses to guess at rather than mis-reading.
      // 400ms gives >2x margin over the declared 0.16s duration.
      // HEL-1288: settled by awaiting the running CSS transitions, not a fixed sleep.
      await settleTransitions(page);
      const state = await readSnapshot(cand.locator);
      // HEL-2099: the backdrop is read HERE, while the state is still forced, never at rest. The real pointer that hovers
      // the candidate also hovers every ancestor, so a row whose own `:hover` repaints it changes what the candidate is
      // seen against; a wash equal to that hovered row surface is invisible, and only this read can measure it.
      const backdrop = await readBackdrop(cand.locator);
      // Reset WITHOUT Escape: an open overlay (command palette, modal,
      // ActionsMenu) treats Escape as "close me", which would detach every
      // remaining candidate in that view and hang subsequent `.evaluate()`
      // calls waiting on a now-gone element (confirmed the hard way — see
      // this comment's own history). Moving the mouse off-element and
      // blurring is enough to clear :hover/:focus-visible without
      // disturbing the overlay itself.
      await page.mouse.move(0, 0);
      await page
        .evaluate(() => (document.activeElement as HTMLElement | null)?.blur())
        .catch(() => {});
      if (clearFocus) await clearFocus();

      const ownChanged = state.ownBg !== base.ownBg;
      const afterChanged = state.afterBg !== base.afterBg;
      const beforeChanged = state.beforeBg !== base.beforeBg;
      const backgroundChanged = ownChanged || afterChanged || beforeChanged;
      const otherChannelChanged =
        state.boxShadow !== base.boxShadow ||
        state.borderColor !== base.borderColor ||
        state.outlineColor !== base.outlineColor;

      const desc = describeElement(cand);

      if (!backdrop.resolved && backgroundChanged) {
        counts.unresolved++;
        results.push({
          view: viewName,
          theme,
          desc,
          forced,
          verdict: "unresolved" as StateVerdict,
          ratio: null,
        });
        continue;
      }

      if (!backgroundChanged) {
        counts.resolved++;
        const { verdict } = classifyState({
          backgroundChanged: false,
          otherChannelChanged,
          backdrop: parseColor("rgb(0,0,0)"),
          stateColor: parseColor("rgb(0,0,0)"),
        });
        if (verdict === "fail") counts.fail++;
        else counts.advisory++;
        results.push({ view: viewName, theme, desc, forced, verdict, ratio: null });
        continue;
      }

      counts.resolved++;
      const backdropLayers = backdrop.layers.map((l) => parseColor(l.bg));
      const backdropOpaque = compositeStack(
        backdropLayers.length ? backdropLayers : [parseColor("rgb(255,255,255)")],
      );
      const rawStateColor = ownChanged
        ? state.ownBg
        : afterChanged
          ? state.afterBg
          : state.beforeBg;
      const stateLayer = parseColor(rawStateColor);
      const compositedState = compositeStack([stateLayer, ...backdropLayers]);

      const { verdict, ratio } = classifyState({
        backgroundChanged: true,
        otherChannelChanged,
        backdrop: backdropOpaque,
        stateColor: compositedState,
        threshold: CONTRAST_THRESHOLD,
      });
      if (verdict === "pass") counts.pass++;
      else if (verdict === "fail") counts.fail++;
      else counts.advisory++;
      results.push({ view: viewName, theme, desc, forced, verdict, ratio });
    }
  }
  return docIds;
}
