import { type Locator, type Page } from "@playwright/test";
import { INTERACTIVE_SELECTOR } from "../stateContrastProbe";
import { type CandidateInfo, DOC_ID_ATTR } from "./backdrop";
import { MAX_ELEMENTS_PER_VIEW } from "./constants";

/**
 * evaluation-3.md CR2 / skeptic-final-1.md CR3 / skeptic-final-1B.md CR2 —
 * THE STRUCTURAL FIX. The guard's view list (chrome / route / overlay) was
 * hand-enumerated three separate times (cycle 1's 12-element cap, cycle 3's
 * `tbody tr`/canvas-texture misses, and this cycle's sidebar-rail /
 * `/pipelines/:id` gap) and each time something real shipped through
 * whatever the list happened to omit — a hand-listed set of VIEWS is the
 * same hand-picked-input-set failure AC5 forbids at the element level, one
 * layer up. This makes the coverage claim SELF-CHECKING instead of trusting
 * the list: stamp every visible, enabled, `INTERACTIVE_SELECTOR`-matched
 * element in the CURRENT rendered document with a unique id, then after
 * probing every view this route/overlay declares, assert the union of
 * "covered" ids equals the full stamped set. A leftover element — one this
 * run's view list did not name — FAILS LOUDLY, naming it, rather than
 * silently never being measured (which is exactly how `.dashboard-list__
 * button` and `/pipelines/:id`'s step-card buttons shipped broken).
 */
export async function stampDocument(page: Page): Promise<number> {
  return page.evaluate(
    ({ selector, attr }) => {
      const els = Array.from(document.querySelectorAll(selector)).filter((el) => {
        const style = window.getComputedStyle(el);
        if (style.display === "none" || style.visibility === "hidden") return false;
        const rect = el.getBoundingClientRect();
        if (rect.width === 0 && rect.height === 0) return false;
        const disabled =
          (el instanceof HTMLButtonElement && el.disabled) ||
          el.getAttribute("aria-disabled") === "true";
        return !disabled;
      });
      els.forEach((el, i) => el.setAttribute(attr, String(i)));
      return els.length;
    },
    { selector: INTERACTIVE_SELECTOR, attr: DOC_ID_ATTR },
  );
}

/**
 * Asserts every element stamped by `stampDocument` for the CURRENT document
 * state was covered by at least one of `coveredDocIdSets` (one per view
 * probed against this same document state). Throws, naming the leftover
 * elements' identities, if any were not — this is what actually enforces
 * "the whole document is partitioned", not merely documented as an intent.
 */
export async function assertPartitioned(
  page: Page,
  label: string,
  totalStamped: number,
  coveredDocIdSets: Set<string>[],
): Promise<void> {
  const covered = new Set<string>();
  for (const s of coveredDocIdSets) for (const id of s) covered.add(id);
  if (covered.size >= totalStamped) return;
  const leftoverIds = await page.evaluate(
    ({ attr, coveredArr }) => {
      const coveredSet = new Set(coveredArr);
      return Array.from(document.querySelectorAll(`[${attr}]`))
        .filter((el) => !coveredSet.has(el.getAttribute(attr) ?? ""))
        .map((el) => {
          const tag = el.tagName.toLowerCase();
          const cls = (typeof el.className === "string" ? el.className : "").split(/\s+/)[0];
          const text = (el.textContent ?? "").trim().slice(0, 30);
          const aria = el.getAttribute("aria-label");
          return `${tag}[${cls || "n/a"}]${aria ? ` aria="${aria}"` : ""} "${text}"`;
        });
    },
    { attr: DOC_ID_ATTR, coveredArr: Array.from(covered) },
  );
  throw new Error(
    `HEL-866 guard: partition assertion failed for "${label}" — ${totalStamped} interactive elements exist in the rendered document, but only ${covered.size} were covered by a declared view. Uncovered (not measured by ANY view — this is a real population gap, not a sampling artifact):\n` +
      leftoverIds.map((d) => `  ${d}`).join("\n"),
  );
}

/**
 * evaluation-1.md CR1 — visibility-filters the FULL matched set first
 * (never slices before filtering), then SAMPLES EVENLY across it if it
 * exceeds `cap`, rather than taking the first N in DOM order (which let
 * shared chrome, which always renders first, crowd out page content).
 * Returns the true visible total alongside the sampled candidates so a
 * route with more elements than the cap is visibly under-sampled in the
 * log (task 5.2a), not silently truncated from the front.
 */
export async function collectCandidates(
  page: Page,
  scope?: Locator,
  cap = MAX_ELEMENTS_PER_VIEW,
  excludeSelector?: string,
): Promise<{ candidates: CandidateInfo[]; totalVisible: number; docIds: Set<string> }> {
  const root = scope ?? page.locator("body");
  const handles = await root.locator(INTERACTIVE_SELECTOR).all();
  const visible: CandidateInfo[] = [];
  const docIds = new Set<string>();
  for (let i = 0; i < handles.length; i++) {
    const loc = handles[i];
    const isVisible = await loc.isVisible().catch(() => false);
    if (!isVisible) continue;
    const info = await loc.evaluate(
      (el, { idx, docIdAttr, excludeSel }) => {
        if (excludeSel && el.closest(excludeSel)) {
          return { excluded: true } as const;
        }
        return {
          excluded: false as const,
          tag: el.tagName.toLowerCase(),
          role: el.getAttribute("role"),
          text: (el.textContent ?? "").trim().slice(0, 40),
          className: typeof el.className === "string" ? el.className : "",
          ariaLabel: el.getAttribute("aria-label"),
          // The control that marks where the user already is (a selected tab, the current page link).
          current:
            el.getAttribute("aria-selected") === "true" ||
            (el.getAttribute("aria-current") ?? "false") !== "false",
          docId: el.getAttribute(docIdAttr),
          // Real DOM disabled state (HTMLButtonElement.disabled / aria-
          // disabled), not a CSS class guess — a disabled control's own CSS
          // is `:hover:not(:disabled)` by convention across this app
          // (confirmed at every real instance this run hit: AddSourceModal's
          // "Test connection"/"Preview schema", ApiTokensSection's "Create
          // token", BetaAccessSection's "Redeem code" — all disabled at
          // rest by design, not silent absences).
          disabled:
            (el instanceof HTMLButtonElement && el.disabled) ||
            el.getAttribute("aria-disabled") === "true",
          index: idx,
        };
      },
      { idx: i, docIdAttr: DOC_ID_ATTR, excludeSel: excludeSelector },
    );
    if (info.excluded || info.disabled) continue;
    if (info.docId) docIds.add(info.docId);
    visible.push({ locator: loc, ...info });
  }
  if (visible.length <= cap) {
    return { candidates: visible, totalVisible: visible.length, docIds };
  }
  // Even-stride sample across the whole visible set (not the first `cap`)
  // so page content past the chrome's element count is represented too.
  const stride = visible.length / cap;
  const sampled: CandidateInfo[] = [];
  for (let i = 0; i < cap; i++) {
    sampled.push(visible[Math.floor(i * stride)]);
  }
  // docIds already covers every VISIBLE element regardless of sampling — the
  // partition assertion cares about coverage-by-a-view, not coverage-by-a-
  // MEASUREMENT, so a sampled-out element still counts as "in this view".
  return { candidates: sampled, totalVisible: visible.length, docIds };
}
