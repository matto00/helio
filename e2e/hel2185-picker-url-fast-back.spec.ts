import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  expectShown,
  listRow,
  path,
  seedDashboards,
  tabNamed,
} from "./support/hel2185-picker-url";

// HEL-2185 -- Back pressed IMMEDIATELY after a pick or a tab close (no wait for the router to render the pushed location)
// must still leave the URL and the shown dashboard in step. Each case repeats, because the router's render of the pushed
// location races the Back; the jest test in useRouteFollowsSelection.fastBack.test.tsx is the deterministic witness.

test.describe.configure({ mode: "parallel" });
test.setTimeout(120_000);
test.use({ viewport: { width: 1280, height: 800 } });

for (const round of [1, 2, 3]) {
  test(`a list pick then an immediate Back shows A at A's URL (round ${round})`, async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: `fastpick-${round}` });
    const ids = await seedDashboards(request, ["Pick A", "Pick B"]);
    await page.goto(`/dashboards/${ids["Pick A"]}`);
    await expectShown(page, "Pick A");
    await listRow(page, "Pick B").click();
    await page.goBack();
    await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
    await expectShown(page, "Pick A");
  });

  test(`a tab close then an immediate Back reopens A at A's URL (round ${round})`, async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: `fastclose-${round}` });
    const ids = await seedDashboards(request, ["Pick A", "Pick B"]);
    await page.goto(`/dashboards/${ids["Pick A"]}`);
    await expectShown(page, "Pick A");
    await listRow(page, "Pick B").click({ modifiers: ["Control"] });
    await expect(tabNamed(page, "Pick B")).toBeVisible();
    await tabNamed(page, "Pick A").hover();
    await page.locator('button[title="Close Pick A"]').click({ force: true });
    await page.goBack();
    await expect.poll(() => path(page)).toBe(`/dashboards/${ids["Pick A"]}`);
    await expectShown(page, "Pick A");
  });
}
