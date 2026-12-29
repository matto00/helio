import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import { NIGHTLY } from "./support/nightly";
import {
  MAX_DELTA,
  cardPatch,
  loginFor,
  openBoard,
  seedBoard,
} from "./support/hel2029-backgrounds";
import {
  canvasCases,
  patchIn,
  pinFirstColumn,
  pinnedTolerance,
  scrollTable,
  tableCard,
} from "./support/hel2029-pinned";

// HEL-2029 task 5.2 / design.md D5, measured from rendered pixels in both themes, at 1280 and 390 px, on a soft gradient, a
// strong (scrimmed) gradient and a scrimmed flat preset:
//   - a pinned BODY cell near the bottom, with nothing under it, is within 3 levels of the surface beside it;
//   - rows scrolled under the sticky header, and under the pinned column, are not legible (the pixels change by at most a
//     quarter of the legible-text spread), with screenshots as evidence. HEL-2093: that second half is in
//     hel2029-backgrounds-scrolled.spec.ts, split off so the two halves are separate serial units on a shard leg.

test.setTimeout(180_000);

for (const theme of ["light", "dark"] as const) {
  for (const width of [1280, 390]) {
    for (const c of canvasCases(theme)) {
      // At 390 px one case per theme stays on pull requests (HEL-2299): scrimmed in light, unscrimmed in dark. The
      // nightly run holds the others.
      const onPr =
        width !== 390 || c.name === (theme === "light" ? "scrimmed-flat" : "soft-gradient");
      if (onPr === NIGHTLY) continue;
      test(
        `pinned body cell matches the surface beside it: ${c.name} ${theme} ${width}px`,
        {
          tag: "@nightly",
        },
        async ({ page, request }) => {
          await loginFor(page, request, `pin-${c.name}-${theme}-${width}`);
          const board = await seedBoard(
            request,
            c.appearance,
            `pin-${c.name}-${theme}-${width}`,
            40,
          );
          await openBoard(page, theme, width, board.dashboardId);
          const card = tableCard(page);
          await card.scrollIntoViewIfNeeded();
          await pinFirstColumn(page);
          await scrollTable(page, "y", 100000);
          const pinned = card.locator("tbody td.ui-data-grid__pinned-cell").last();
          const row = pinned.locator("xpath=..");
          const beside = row.locator("td").nth(1);
          await pinned.scrollIntoViewIfNeeded();
          const pb = (await pinned.boundingBox())!;
          const nb = (await beside.boundingBox())!;
          const pinnedPatch = await patchIn(page, pb, pb.width - 14);
          const besidePatch = await patchIn(page, nb, 4);
          const delta = MAX_DELTA(pinnedPatch, besidePatch);
          const { tolerance, band } = pinnedTolerance(theme, c);
          const result = {
            case: c.name,
            theme,
            width,
            pinnedPatch,
            besidePatch,
            delta,
            band,
            tolerance,
          };
          console.log(`HEL2029-PINNED ${JSON.stringify(result)}`);
          writeFileSync(
            evidencePath("HEL-2029", `pinned-${c.name}-${theme}-${width}.json`),
            JSON.stringify(result, null, 2),
          );
          await page.screenshot({
            path: evidencePath("HEL-2029", `pinned-${c.name}-${theme}-${width}.png`),
          });
          expect(delta, `pinned ${pinnedPatch} vs beside ${besidePatch}`).toBeLessThanOrEqual(
            tolerance,
          );
        },
      );
    }
  }
}

const FLAT = canvasCases;

for (const theme of ["light", "dark"] as const) {
  const flat = FLAT(theme).find((c) => c.name === "scrimmed-flat")!;

  test(`scrimmed flat ${theme}: a user-coloured panel keeps its own pinned fill`, async ({
    page,
    request,
  }) => {
    await loginFor(page, request, `pin-user-${theme}`);
    const board = await seedBoard(request, flat.appearance, `pin-user-${theme}`, 40);
    const list = await request.get(`/api/dashboards/${board.dashboardId}/panels`);
    const items = ((await list.json()) as { items: { id: string; title: string }[] }).items;
    const tablePanel = items.find((p) => p.title === "hel2029 table")!;
    const patched = await request.patch(`/api/panels/${tablePanel.id}`, {
      data: { appearance: { background: "#3b82f6", color: "inherit", transparency: 0 } },
      headers: { "X-Helio-Requested-With": "1" },
    });
    expect(patched.status(), await patched.text()).toBe(200);
    await openBoard(page, theme, 1280, board.dashboardId);
    const card = tableCard(page);
    await expect(card).toHaveAttribute("style", /--panel-surface-override/);
    await pinFirstColumn(page);
    await scrollTable(page, "y", 100000);
    const pinned = card.locator("tbody td.ui-data-grid__pinned-cell").last();
    await pinned.scrollIntoViewIfNeeded();
    const pb = (await pinned.boundingBox())!;
    const beside = (await pinned.locator("xpath=..").locator("td").nth(1).boundingBox())!;
    const pinnedPatch = await patchIn(page, pb, pb.width - 14);
    const besidePatch = await patchIn(page, beside, 4);
    const cardColour = await cardPatch(page, card);
    const result = { theme, pinnedPatch, besidePatch, cardColour };
    console.log(`HEL2029-PINNED-USER ${JSON.stringify(result)}`);
    writeFileSync(
      evidencePath("HEL-2029", `pinned-user-colour-${theme}.json`),
      JSON.stringify(result, null, 2),
    );
    await page.screenshot({ path: evidencePath("HEL-2029", `pinned-user-colour-${theme}.png`) });
    expect(MAX_DELTA(pinnedPatch, besidePatch), "pinned vs beside").toBeLessThanOrEqual(3);
    expect(MAX_DELTA(pinnedPatch, cardColour), "pinned vs the panel colour").toBeLessThanOrEqual(3);
  });

  test(`scrimmed flat ${theme}: an edit-mode card keeps its own pinned fill`, async ({
    page,
    request,
  }) => {
    await loginFor(page, request, `pin-edit-${theme}`);
    const board = await seedBoard(request, flat.appearance, `pin-edit-${theme}`, 40);
    await openBoard(page, theme, 1280, board.dashboardId);
    await page.getByRole("button", { name: "Edit layout" }).click();
    await expect(page.locator(".panel-grid--editing")).toBeVisible();
    const card = tableCard(page);
    await pinFirstColumn(page);
    await scrollTable(page, "y", 100000);
    const pinned = card.locator("tbody td.ui-data-grid__pinned-cell").last();
    await pinned.scrollIntoViewIfNeeded();
    const pb = (await pinned.boundingBox())!;
    const beside = (await pinned.locator("xpath=..").locator("td").nth(1).boundingBox())!;
    const pinnedPatch = await patchIn(page, pb, pb.width - 14);
    const besidePatch = await patchIn(page, beside, 4);
    const cardColour = await cardPatch(page, card);
    const result = { theme, pinnedPatch, besidePatch, cardColour };
    console.log(`HEL2029-PINNED-EDIT ${JSON.stringify(result)}`);
    writeFileSync(
      evidencePath("HEL-2029", `pinned-edit-mode-${theme}.json`),
      JSON.stringify(result, null, 2),
    );
    await page.screenshot({ path: evidencePath("HEL-2029", `pinned-edit-mode-${theme}.png`) });
    expect(MAX_DELTA(pinnedPatch, besidePatch), "pinned vs beside").toBeLessThanOrEqual(3);
    expect(MAX_DELTA(pinnedPatch, cardColour), "pinned vs the edit-mode card").toBeLessThanOrEqual(
      3,
    );
  });
}
