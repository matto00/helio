import { expect, test } from "@playwright/test";

import { type ElementResult } from "./support/state-surface-contrast-guard/backdrop";
import { probeView } from "./support/state-surface-contrast-guard/probe";

// HEL-2099 -- the guard evaluates a hover against the backdrop painted DURING the hover. The real pointer that hovers a
// candidate also hovers every ancestor (a row's own `:hover` wash included), so a hover wash that merely equals its
// row's hover surface is invisible to the user even though it differs from the resting row. This fixture drives the REAL
// `probeView` (never a copy) over static markup (no app, no login, no transitions): a table row rests on white and
// hovers to W; cell (a) hovers to exactly W (invisible once the row is hovered), cell (b) hovers to a colour that clears
// the threshold against both the resting row and W, so only (a) may flip with the backdrop read.
// The doctype and the 1440x900 viewport only make the document match the app's (standards mode, desktop width); the
// verdicts do not depend on them.
const FIXTURE_HTML = `<!doctype html>
<html><head><style>
  body { margin: 0; background: rgb(255, 255, 255); }
  table { margin: 60px; border-collapse: collapse; }
  tbody tr { background: rgb(255, 255, 255); }
  tbody tr:hover { background: rgb(232, 232, 240); }
  td { padding: 12px 24px; }
  .fx-cell { display: inline-block; padding: 8px 16px; background: transparent; outline: none; }
  .fx-wash:hover { background: rgb(232, 232, 240); }
  .fx-visible:hover { background: rgb(30, 60, 140); }
</style></head><body>
<table><tbody><tr>
  <td><div class="fx-wash fx-cell" tabindex="0">wash</div></td>
  <td><div class="fx-visible fx-cell" tabindex="0">visible</div></td>
</tr></tbody></table></body></html>`;

test.describe("HEL-2099 state-surface contrast guard: hovered ancestors", () => {
  test.setTimeout(30_000);

  test("a hover wash equal to the hovered row surface fails; a visible hover passes", async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.setContent(FIXTURE_HTML);
    const client = await page.context().newCDPSession(page);
    await client.send("DOM.enable");
    await client.send("CSS.enable");

    const results: ElementResult[] = [];
    const counts = { resolved: 0, unresolved: 0, pass: 0, fail: 0, advisory: 0 };
    await probeView(page, client, "hovered-ancestor fixture", "light", undefined, results, counts);

    const hoverOf = (cls: string) =>
      results.filter((r) => r.forced === "hover" && r.desc.includes(`[${cls}]`));
    // Both cells were actually probed (no silent skip).
    expect(hoverOf("fx-wash")).toHaveLength(1);
    expect(hoverOf("fx-visible")).toHaveLength(1);
    expect(hoverOf("fx-wash")[0].verdict).toBe("fail");
    expect(hoverOf("fx-visible")[0].verdict).toBe("pass");
  });
});
