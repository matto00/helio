import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  chip,
  expectShown,
  historyLength,
  listRow,
  path,
  seedDashboards,
  sheetRow,
} from "./support/hel2185-picker-url";

// HEL-2185 -- a dashboard picked from a picker puts `/dashboards/<id>` in the address bar (one history entry), Back returns
// to the previous dashboard, a reload keeps the pick, and bare `/dashboards` names the selection. Every test registers its
// own user (the general /api limit is per user).

test.describe.configure({ mode: "parallel" });
test.setTimeout(120_000);

const LIST_VIEWPORTS = [
  { width: 1280, height: 800 },
  { width: 915, height: 412 },
] as const;

for (const viewport of LIST_VIEWPORTS) {
  test(`the Dashboards list pick changes the URL, Back returns, reload keeps it (${viewport.width}x${viewport.height})`, async ({
    page,
    request,
  }) => {
    await page.setViewportSize(viewport);
    await registerAndLogin(page, request, { ...AUTH, label: `list-${viewport.width}` });
    const ids = await seedDashboards(request);
    await page.goto(`/dashboards/${ids["Pick A"]}`);
    await expectShown(page, "Pick A");
    const before = await historyLength(page);

    await listRow(page, "Pick B").click();
    await expectShown(page, "Pick B");
    await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick B"]}`);
    expect(await historyLength(page)).toBe(before + 1);

    await page.reload();
    await expectShown(page, "Pick B");
    expect(path(page)).toBe(`/dashboards/${ids["Pick B"]}`);

    await page.goBack();
    await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
    await expectShown(page, "Pick A");
  });
}

test("the phone title sheet pick changes the URL and one Back returns (412x915)", async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 412, height: 915 });
  await registerAndLogin(page, request, { ...AUTH, label: "sheet" });
  const ids = await seedDashboards(request);
  await page.goto(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");
  const before = await historyLength(page);

  await page.getByRole("button", { name: /^Switch dashboards \(current: / }).click();
  await sheetRow(page, "Pick B").click();
  await expectShown(page, "Pick B");
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick B"]}`);
  expect(await historyLength(page)).toBe(before + 1);

  await page.reload();
  await expectShown(page, "Pick B");
  expect(path(page)).toBe(`/dashboards/${ids["Pick B"]}`);

  await page.goBack();
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");
});

test("a chip-row pick adds exactly one history entry; one Back returns (412x915)", async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 412, height: 915 });
  await registerAndLogin(page, request, { ...AUTH, label: "chip" });
  const ids = await seedDashboards(request);
  await page.goto(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");
  const before = await historyLength(page);

  await chip(page, "Pick B").click();
  await expectShown(page, "Pick B");
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick B"]}`);
  expect(await historyLength(page)).toBe(before + 1);

  await page.goBack();
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
  await expectShown(page, "Pick A");
});

test("bare /dashboards with a dashboard selected becomes /dashboards/<id>; pick B, Back shows A", async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await registerAndLogin(page, request, { ...AUTH, label: "bare" });
  const ids = await seedDashboards(request);
  await page.goto("/dashboards");
  // The landing default is the most recently created dashboard.
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick C"]}`);
  await expectShown(page, "Pick C");

  await listRow(page, "Pick B").click();
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick B"]}`);
  await page.goBack();
  await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick C"]}`);
  await expectShown(page, "Pick C");
});
