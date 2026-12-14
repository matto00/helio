import { type CDPSession, expect, type Page } from "@playwright/test";

import { DOC_ID_ATTR } from "./state-surface-contrast-guard/backdrop";
import {
  assertPartitioned,
  collectCandidates,
  type Counts,
  type ElementResult,
  MAX_ELEMENTS_PER_VIEW,
  probeView,
  stampDocument,
} from "./state-surface-contrast-guard";

// HEL-2119: the mid-width cell of the narrow contrast guard. Between the compact spine (769..1065 px) and the
// three-column layout, pipeline detail renders REGULAR spine rows together with the Output section as a collapsed
// disclosure (`data-live-layout="disclosure"`); measured 1066..1262 px (openspec change
// mid-width-pipeline-contrast-cell/measurements.md). Two things only exist there: the `.live-output__toggle`
// (HEL-2110's hover rule), and, once the section is OPEN, the `.spine-pane-handle--disclosure` resize handle and the
// opened Output body, which no cell at any width measured because the section is collapsed on load.

const TOGGLE = ".live-output__toggle";
const DISCLOSURE_HANDLE = ".spine-pane-handle--disclosure";
const SLOT = ".spine-body__live-output";

/** Fails loudly, naming the content-box width and layout, when the page is NOT regular rows + disclosure. */
export async function assertDisclosureSpine(page: Page, width: number) {
  const measured = await page.evaluate(() => {
    const select = document.querySelector(".spine-row__select");
    const spine = document.querySelector(".spine-body__spine");
    const body = document.querySelector(".spine-body");
    let content = -1;
    if (spine) {
      const cs = getComputedStyle(spine);
      content = spine.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
    }
    return {
      display: select ? getComputedStyle(select).display : null,
      content,
      layout: body?.getAttribute("data-live-layout") ?? null,
    };
  });
  expect(
    { display: measured.display, layout: measured.layout },
    `mid-width spine at ${width}px: expected regular rows (.spine-row__select display "flex") in the "disclosure" ` +
      `layout, got display "${measured.display}", data-live-layout "${measured.layout}"; ` +
      `.spine-body__spine content-box inline size ${measured.content}px (regular rows need > 226px)`,
  ).toEqual({ display: "flex", layout: "disclosure" });
}

/** The doc id of the single element matching `selector`, which `stampDocument` must have stamped. */
async function stampedDocId(page: Page, selector: string, what: string): Promise<string> {
  const target = page.locator(selector);
  await expect(target, `exactly one ${what}`).toHaveCount(1);
  const id = await target.getAttribute(DOC_ID_ATTR);
  expect(id, `${what} was stamped`).not.toBeNull();
  return id ?? "";
}

/** The Output disclosure toggle must be a measured candidate of the as-loaded pass. */
export async function assertToggleCovered(page: Page, covered: Set<string>[], label: string) {
  const id = await stampedDocId(page, TOGGLE, "Output disclosure toggle");
  expect(
    covered.some((s) => s.has(id)),
    `Output disclosure toggle (doc id ${id}) is not in a covered view at ${label}`,
  ).toBe(true);
  console.log(`[HEL-2119 guard] Output disclosure toggle probed at ${label} (doc id ${id})`);
}

/**
 * The OPEN-disclosure pass. Two-stamp pattern (no precedent in the guard: every other cell measures one document
 * state): the as-loaded pass has already been probed and partitioned against the FIRST stamp. Opening the section
 * adds elements, so the stamps are cleared and the document is stamped a SECOND time, and the open state is measured
 * and partitioned against that second total, never against the first (a stale id would let an old element
 * "cover" a new one).
 *
 * Scope: the Output slot only (`.spine-body__live-output`: the disclosure handle, the toggle and the opened body).
 * Opening the section adds elements only inside that slot; everything else (command bar, rail, steps column, editor,
 * the other pane handles) is unchanged and was fully probed and partitioned in the as-loaded pass, so repeating it
 * would only cost runtime (measured: re-probing `main` cost each cell about 37 s against about 25 s). The partition is
 * therefore over the slot: every element stamped inside it must be covered. MAX_ELEMENTS is not raised; the view
 * must stay fully sampled.
 */
/** Identity (tag, first class, aria-label) of every stamped element OUTSIDE the Output slot, in DOM order. */
async function outOfSlotIdentities(page: Page): Promise<string[]> {
  return page.evaluate(
    ({ attr, slot }) =>
      Array.from(document.querySelectorAll(`[${attr}]`))
        .filter((el) => !el.closest(slot))
        .map((el) => {
          const cls = (typeof el.className === "string" ? el.className : "").split(/\s+/)[0];
          return `${el.tagName.toLowerCase()}[${cls || "n/a"}]${el.getAttribute("aria-label") ?? ""}`;
        }),
    { attr: DOC_ID_ATTR, slot: SLOT },
  );
}

export async function probeOpenDisclosure(
  page: Page,
  client: CDPSession,
  theme: string,
  viewName: string,
  width: number,
  results: ElementResult[],
  counts: Counts,
) {
  // The as-loaded stamps are still on the document: record what is stamped outside the slot BEFORE opening, to check
  // below that opening changed nothing there (the premise of the slot-scoped pass).
  const outsideBefore = await outOfSlotIdentities(page);
  await page.locator(TOGGLE).click();
  await expect(page.locator(TOGGLE)).toHaveAttribute("aria-expanded", "true");
  await expect(page.locator(".spine-body__live-output--open")).toBeVisible();
  // Readiness of the opened body: the guard's seeded pipeline has no Output, so the opened section renders its
  // synchronous "No Output yet" hint (`LiveOutputColumn`'s no-output branch); that hint is the signal the body is
  // drawn before the second stamp. The handle renders with the open class (awaited below).
  await expect(page.locator(".live-output__hint")).toContainText("No Output yet");
  await expect(page.locator(DISCLOSURE_HANDLE)).toBeVisible();
  await page.waitForTimeout(200); // post-render CSS settle only; readiness is gated above

  await page.evaluate((attr) => {
    document.querySelectorAll(`[${attr}]`).forEach((el) => el.removeAttribute(attr));
  }, DOC_ID_ATTR);
  await stampDocument(page);
  const outsideAfter = await outOfSlotIdentities(page);
  expect(
    outsideAfter,
    `opening the Output disclosure at ${width}px (${theme}) changed the interactive elements OUTSIDE the Output slot ` +
      `(before: ${outsideBefore.length}, after: ${outsideAfter.length}); the slot-scoped open pass no longer covers ` +
      `them: widen its scope`,
  ).toEqual(outsideBefore);
  const slotStamped = await page.locator(`${SLOT} [${DOC_ID_ATTR}]`).count();

  const slot = page.locator(SLOT);
  const openView = `${viewName}:output-open`;
  const covered = await probeView(page, client, openView, theme, slot, results, counts);
  const { candidates, totalVisible } = await collectCandidates(page, slot, MAX_ELEMENTS_PER_VIEW);
  expect(
    candidates.length,
    `open-disclosure view "${openView}" is under-sampled (${candidates.length}/${totalVisible}); split it`,
  ).toBe(totalVisible);

  const handleId = await stampedDocId(page, DISCLOSURE_HANDLE, "disclosure output-pane handle");
  const toggleId = await stampedDocId(page, TOGGLE, "Output disclosure toggle (open)");
  for (const [id, what] of [
    [handleId, "disclosure output-pane resize handle"],
    [toggleId, "open Output disclosure toggle"],
  ] as const) {
    expect(
      covered.has(id),
      `${what} (doc id ${id}) is not in the covered open view at ${width}px`,
    ).toBe(true);
  }
  console.log(
    `[HEL-2119 guard] open disclosure: handle (doc id ${handleId}) and toggle (doc id ${toggleId}) probed at ${width}px (${theme}) in view "${openView}"`,
  );
  await assertPartitioned(page, openView, slotStamped, [covered]);
}
