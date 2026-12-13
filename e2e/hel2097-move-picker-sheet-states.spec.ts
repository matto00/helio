import { expect, test, type Locator } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  atRest,
  AUTH,
  moveSheet,
  openTablePicker,
  seedTable,
  settled,
} from "./support/hel2097MovePicker";
import {
  compositeOver,
  CONTRAST_THRESHOLD,
  contrastRatio,
  parseColor,
} from "./support/stateContrast.mjs";

// HEL-2097 final-gate fixes: the Move to sheet's hover states in a hover-capable 390 px browser (the phone shell is
// width-gated, so a fine pointer renders it, and feature hover rules sit behind `@media (hover: hover)`). A hovered
// option must clear the state-surface guard's threshold against the sheet's own surface, and the sheet's Cancel takes
// the DESIGN.md section 5 Secondary hover (`--app-border-strong`, a visible soft fill, full text). At rest Cancel is
// told apart from a disabled option. Measurements are logged as `S|...`.
test.describe.configure({ mode: "parallel", timeout: 90_000 });
test.use({ viewport: { width: 390, height: 844 } });

const MOVING = "Ops pipeline";

async function computed(el: Locator) {
  return el.evaluate((node) => {
    const cs = getComputedStyle(node);
    const sheet = node.closest("dialog")!;
    return {
      bg: cs.backgroundColor,
      color: cs.color,
      border: cs.borderTopColor,
      weight: cs.fontWeight,
      opacity: cs.opacity,
      top: node.getBoundingClientRect().top,
      sheetBg: getComputedStyle(sheet).backgroundColor,
    };
  });
}

function ratio(bg: string, sheetBg: string) {
  const base = parseColor(sheetBg);
  return contrastRatio(compositeOver(parseColor(bg), base), base);
}

for (const theme of ["light", "dark"] as const) {
  test(`the sheet's hover states and Cancel are visible, ${theme}`, async ({ page, request }) => {
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await registerAndLogin(page, request, { ...AUTH, label: `states-${theme}`, isolate: true });
    await seedTable(page, "pipelines", MOVING);
    await page.goto("/pipelines");
    await expect(page.locator("main").getByRole("rowgroup", { name: "Folder Raw" })).toBeVisible();
    expect(await page.evaluate(() => matchMedia("(hover: hover)").matches)).toBe(true);
    await openTablePicker(page, "pipelines", MOVING);
    const sheet = moveSheet(page, MOVING);
    await atRest(sheet);
    const group = sheet.getByRole("group", { name: `Move ${MOVING} to folder` });
    const option = group.getByRole("button", { name: "Finance", exact: true });
    const cancel = group.getByRole("button", { name: "Cancel", exact: true });
    const disabled = group.getByRole("button", { name: "Unfiled", exact: true });

    const optionRest = await computed(option);
    await option.hover();
    const optionHover = await computed(option);
    const optionRatio = ratio(optionHover.bg, optionHover.sheetBg);
    console.log(
      `S|${theme}|option hover ${optionHover.bg} on ${optionHover.sheetBg} = ${optionRatio.toFixed(3)}`,
    );
    expect(optionRatio, "hovered option against the sheet surface").toBeGreaterThanOrEqual(
      CONTRAST_THRESHOLD,
    );

    await page.mouse.move(5, 5);
    // Cancel's base rule transitions its colours (`--app-transition`): read the settled value, not a mid-transition frame.
    await settled(cancel, false);
    const cancelRest = await computed(cancel);
    await cancel.hover();
    await settled(cancel, true);
    const cancelHover = await computed(cancel);
    const cancelRatio = ratio(cancelHover.bg, cancelHover.sheetBg);
    console.log(
      `S|${theme}|cancel rest ${JSON.stringify(cancelRest)} hover ${JSON.stringify(cancelHover)} ratio=${cancelRatio.toFixed(3)}`,
    );
    expect(cancelRatio, "hovered Cancel fill against the sheet surface").toBeGreaterThanOrEqual(
      CONTRAST_THRESHOLD,
    );
    expect(cancelHover.border, "Cancel hover border is the strong border").not.toBe(
      cancelRest.border,
    );
    expect(cancelHover.color, "Cancel hover text is full").toBe(optionRest.color);

    // At rest Cancel is told apart from the disabled option: live (full opacity, full text) and set apart from the list.
    await page.mouse.move(5, 5);
    await settled(cancel, false);
    const disabledRest = await computed(disabled);
    const cancelAtRest = await computed(cancel);
    console.log(
      `S|${theme}|disabled ${JSON.stringify(disabledRest)} cancel ${JSON.stringify(cancelAtRest)}`,
    );
    expect(disabledRest.opacity).toBe("0.5");
    expect(cancelAtRest.opacity).toBe("1");
    expect(cancelAtRest.color, "Cancel text is the option text, not muted").toBe(optionRest.color);
    expect(
      cancelAtRest.top - disabledRest.top,
      "gap above Cancel beyond the 44 px row + 8 px gap",
    ).toBeGreaterThan(44 + 8 + 4);
    await page.screenshot({
      path: evidencePath("HEL-2097", `after-sheet-cancel-${theme}-390.png`),
    });
  });
}
