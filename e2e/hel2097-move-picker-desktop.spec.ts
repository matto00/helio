import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  LIST_MOVING,
  openTablePicker,
  seedList,
  seedTable,
  TABLES,
  type ListKind,
} from "./support/hel2097MovePicker";
import { openPickerByKeyboard } from "./support/moveFocus";

// HEL-2097 -- desktop is unchanged: at 1280 px (fine pointer) the picker is still rendered in place on all six surfaces,
// no dialog opens, and the picker's box relative to its row equals the pre-change value (BASELINE, recorded on the
// unchanged code). Light and dark. The dashboards list's group is named for the item. Measurements are `D|...`.
test.describe.configure({ mode: "parallel", timeout: 90_000 });
test.use({ viewport: { width: 1280, height: 900 } });

/** Picker box relative to its row (dx, dy of the top-left, then width and height), rounded, per surface. */
const BASELINE: Record<string, number[]> = {
  "sources-table": [8, 9, 912, 56],
  "pipelines-table": [12, 1, 904, 56],
  "connectors-table": [12, 1, 1152, 56],
  "dashboards-list": [0, 36, 223, 84],
  "sources-list": [0, 38, 223, 84],
  "pipelines-list": [0, 38, 223, 84],
};

async function relativeBox(group: Locator) {
  return group.evaluate((el) => {
    const row = el.closest("tr, li")!.getBoundingClientRect();
    const g = el.getBoundingClientRect();
    return [g.left - row.left, g.top - row.top, g.width, g.height].map((n) => Math.round(n));
  });
}

async function check(page: Page, surface: string, group: Locator) {
  await expect(group).toBeVisible();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  const box = await relativeBox(group);
  console.log(`D|${surface}|${JSON.stringify(box)}`);
  const expected = BASELINE[surface];
  expect(expected, `baseline for ${surface}`).toBeDefined();
  box.forEach((n, i) =>
    expect(Math.abs(n - expected[i]), `${surface} [${i}]`).toBeLessThanOrEqual(1),
  );
}

async function eachTheme(page: Page, run: (theme: string) => Promise<void>) {
  for (const theme of ["light", "dark"]) {
    await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
    await page.reload();
    await run(theme);
  }
}

for (const { kind, moving } of TABLES) {
  test(`${kind} table picker stays in place at 1280 px`, async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: `d-${kind}`, isolate: true });
    await seedTable(page, kind, moving);
    await page.goto(`/${kind}`);
    await eachTheme(page, async (theme) => {
      await expect(
        page.locator("main").getByRole("rowgroup", { name: "Folder Raw" }),
      ).toBeVisible();
      await openTablePicker(page, kind, moving);
      await check(
        page,
        `${kind}-table`,
        page.locator("main").getByRole("group", { name: `Move ${moving} to folder` }),
      );
      console.log(`D|${kind}-table|${theme} ok`);
    });
  });
}

for (const kind of ["dashboards", "sources", "pipelines"] as const satisfies ListKind[]) {
  test(`${kind} list picker stays in place at 1280 px`, async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: `d-${kind}`, isolate: true });
    await seedList(page, kind);
    await page.goto(`/${kind}`);
    await eachTheme(page, async () => {
      const list = page.getByRole("region", { name: kind, exact: true });
      await expect(list.getByRole("region", { name: "Folder Raw" })).toBeVisible();
      await openPickerByKeyboard(
        page,
        list.getByRole("button", { name: `${LIST_MOVING[kind]} actions` }),
        true,
      );
      // Geometry is matched on either name so the baseline is the pre-change box; the name itself is asserted below.
      await check(
        page,
        `${kind}-list`,
        list.getByRole("group", { name: new RegExp(`^Move (${LIST_MOVING[kind]} to folder|to)$`) }),
      );
      await expect(
        list.getByRole("group", { name: `Move ${LIST_MOVING[kind]} to folder` }),
      ).toBeVisible();
    });
  });
}
