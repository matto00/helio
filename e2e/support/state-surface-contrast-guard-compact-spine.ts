import { type APIRequestContext, expect, type Page } from "@playwright/test";

import { DOC_ID_ATTR } from "./state-surface-contrast-guard/backdrop";
import { CSRF_HEADER } from "./state-surface-contrast-guard/constants";

// HEL-2110: the compact-spine cell of the narrow contrast guard. At 769..1065 px (measured, openspec change
// compact-spine-contrast-cell/measurements.md) the pipeline detail's steps column is at most 226 px wide and
// `@container spine-column (max-width: 226px)` (PipelineSpine.rowMenu.css) switches the spine rows to the compact
// layout, where an UNSELECTED row's menu trigger sits over a raised backing and needs its own soft hover (HEL-2099).
// The default seeded pipeline has one step, which is selected, so the cell seeds a second step and asserts both that the
// compact layout is the one being measured and that the unselected row's trigger is a measured candidate.

const UNSELECTED_TRIGGER =
  ".spine-row:not(.spine-row--selected) .spine-row__menu .popover__trigger";

/** A second `limit` step, so the spine has an UNSELECTED row (the seeded one is auto-selected). */
export async function seedSecondStep(request: APIRequestContext, pipelineId: string) {
  const res = await request.post(`/api/pipelines/${pipelineId}/steps`, {
    data: { type: "limit", config: { count: 1 } },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status()).toBe(201);
}

/** Fails loudly, naming the measured column width and layout, when the spine is NOT in its compact layout. */
export async function assertCompactSpine(page: Page, width: number) {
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
    measured.display,
    `compact spine at ${width}px: expected .spine-row__select display "grid" but got "${measured.display}"; ` +
      `.spine-body__spine content-box inline size ${measured.content}px (compact needs <= 226px), data-live-layout "${measured.layout}"`,
  ).toBe("grid");
}

/** The unselected row's menu trigger is the HEL-2099 target; `stamp` must have run before this. */
export async function unselectedTriggerDocId(page: Page): Promise<string> {
  const trigger = page.locator(UNSELECTED_TRIGGER);
  await expect(trigger, "exactly one unselected spine row's menu trigger").toHaveCount(1);
  const id = await trigger.getAttribute(DOC_ID_ATTR);
  expect(id, "unselected spine row's menu trigger was stamped").not.toBeNull();
  return id ?? "";
}
