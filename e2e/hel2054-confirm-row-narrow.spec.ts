import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";

// HEL-2054: at 390 px the shared inline confirm row (`ConfirmInline`) must keep each button label on one line and,
// when the prompt and the pair do not fit side by side, move the pair together under the prompt (left-aligned) instead
// of squeezing the labels onto three lines. Two labelled callers share one user: the source detail panel's "Save and
// re-read" / "Back to editing" row (the reported one) and the sources page's row delete. Layout is measured in the
// real app (jsdom has no layout); one theme is enough here, the measurement tables cover both.
const CSRF_HEADER = "X-Helio-Requested-With";
const AUTH = { prefix: "hel2054", displayName: "HEL-2054", isolate: true } as const;
const TOLERANCE = 1;

test.use({ viewport: { width: 390, height: 844 } });

interface RowMeasure {
  buttons: { text: string; lines: number; top: number }[];
  labelTop: number | null;
  labelBottom: number | null;
  actionsTop: number | null;
  actionsLeft: number | null;
  actionsRight: number | null;
  rowLeft: number;
  rowRight: number;
  docOverflow: number;
}

/** Line boxes per button via Range rects, plus the tops needed to tell a wrapped pair from a squeezed one. */
async function measureRow(page: Page, selector: string): Promise<RowMeasure> {
  return page.evaluate((sel) => {
    const row = document.querySelector(sel);
    if (!row) throw new Error(`no confirm row for ${sel}`);
    const lines = (el: Element) => {
      const range = document.createRange();
      range.selectNodeContents(el);
      return new Set([...range.getClientRects()].map((r) => Math.round(r.top))).size;
    };
    const label = row.querySelector(".ui-confirm-inline__label");
    const actions = row.querySelector(".ui-confirm-inline__actions");
    const doc = document.documentElement;
    return {
      buttons: [...row.querySelectorAll("button")].map((b) => ({
        text: b.textContent ?? "",
        lines: lines(b),
        top: b.getBoundingClientRect().top,
      })),
      labelTop: label ? label.getBoundingClientRect().top : null,
      labelBottom: label ? label.getBoundingClientRect().bottom : null,
      actionsTop: actions ? actions.getBoundingClientRect().top : null,
      actionsLeft: actions ? actions.getBoundingClientRect().left : null,
      actionsRight: actions ? actions.getBoundingClientRect().right : null,
      rowLeft: row.getBoundingClientRect().left,
      rowRight: row.getBoundingClientRect().right,
      docOverflow: doc.scrollWidth - doc.clientWidth,
    };
  }, selector);
}

/** The four D3 checks; soft, so a red run names every multi-line label at once. */
async function expectDeliberateLayout(
  page: Page,
  selector: string,
  where: string,
  align: "left" | "right" = "left",
): Promise<void> {
  const m = await measureRow(page, selector);
  for (const b of m.buttons) {
    expect.soft(b.lines, `${where}: "${b.text}" label has ${b.lines} line boxes`).toBe(1);
  }
  // Page-level overflow, not a row-vs-parent edge comparison (that passes vacuously in shrink-to-fit parents).
  expect
    .soft(m.docOverflow, `${where}: page scrolls sideways by ${m.docOverflow}px`)
    .toBeLessThanOrEqual(0);
  const tops = new Set(m.buttons.map((b) => Math.round(b.top)));
  expect
    .soft(tops.size, `${where}: the two buttons do not share a top (${[...tops].join(", ")})`)
    .toBe(1);
  // The row must have wrapped here (the pair wrapper starts below the label's top), so the stack check is not vacuous.
  // A missing wrapper or label yields NaN, which fails every comparison below instead of aborting the test.
  expect.soft(m.actionsTop, `${where}: no .ui-confirm-inline__actions pair wrapper`).not.toBeNull();
  expect.soft(m.labelTop, `${where}: the row has no prompt label`).not.toBeNull();
  const actionsTop = m.actionsTop ?? Number.NaN;
  const labelTop = m.labelTop ?? Number.NaN;
  const labelBottom = m.labelBottom ?? Number.NaN;
  const actionsLeft = m.actionsLeft ?? Number.NaN;
  expect
    .soft(actionsTop - labelTop, `${where}: the pair did not wrap below the prompt`)
    .toBeGreaterThan(TOLERANCE);
  expect
    .soft(actionsTop + TOLERANCE, `${where}: the pair starts above the prompt's bottom`)
    .toBeGreaterThanOrEqual(labelBottom);
  // The stacked pair is left-aligned under the prompt, except in the list rows' confirm, which keeps it at the line's
  // end under the row's own Delete (HEL-1605 I19: a double-tap's second press must land on Confirm or Cancel).
  if (align === "left") {
    expect
      .soft(Math.abs(actionsLeft - m.rowLeft), `${where}: the stacked pair is not left-aligned`)
      .toBeLessThanOrEqual(TOLERANCE);
  } else {
    expect
      .soft(
        Math.abs((m.actionsRight ?? Number.NaN) - m.rowRight),
        `${where}: the pair is not at the line end`,
      )
      .toBeLessThanOrEqual(TOLERANCE);
  }
}

async function createRestSource(
  request: APIRequestContext,
): Promise<{ id: string; name: string; connectorId: string }> {
  const conn = await request.post("/api/connectors", {
    data: {
      name: `hel2054-conn-${Date.now()}`,
      kind: "rest_api",
      baseUrl: "https://hel2054-guard.invalid",
      credential: "",
      config: { authType: "none" },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(conn.status(), await conn.text()).toBe(201);
  const connectorId = ((await conn.json()) as { id: string }).id;
  const name = `hel2054-rest-${Date.now()}`;
  const res = await request.post("/api/sources", {
    data: { name, type: "rest_api", config: { connectorId, endpoint: "/v1/items" } },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status(), await res.text()).toBe(201);
  const id = ((await res.json()) as { source: { id: string } }).source.id;
  return { id, name, connectorId };
}

test("confirm row at 390px: labels stay on one line and the pair stacks under the prompt", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "narrow" });
  const source = await createRestSource(request);
  try {
    // Reported caller: the source detail panel's pending-save confirm.
    await page.goto(`/sources/${source.id}`);
    await page.getByRole("button", { name: "Edit settings" }).click();
    await page.getByRole("textbox", { name: "Endpoint path" }).fill("/v2/items");
    await page.getByRole("button", { name: "Save settings" }).click();
    const settings = ".edit-source-settings .ui-confirm-inline";
    await expect(page.locator(settings)).toBeVisible();
    await expectDeliberateLayout(page, settings, "source settings confirm");

    // A second labelled caller: the sources page row delete.
    await page.goto("/sources");
    await page
      .getByRole("button", { name: new RegExp(`Delete ${source.name}`) })
      .first()
      .click();
    const rowDelete = ".sources-page .ui-confirm-inline";
    await expect(page.locator(rowDelete)).toBeVisible();
    await expectDeliberateLayout(page, rowDelete, "sources page row delete", "right");
  } finally {
    await request.delete(`/api/data-sources/${source.id}`, { headers: { [CSRF_HEADER]: "1" } });
    await request.delete(`/api/connectors/${source.connectorId}`, {
      headers: { [CSRF_HEADER]: "1" },
    });
  }
});
