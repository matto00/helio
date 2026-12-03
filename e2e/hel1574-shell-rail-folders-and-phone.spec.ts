import { expect, test } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { AUTH, CSRF_HEADER } from "./support/hel1574-shell-rail";
import {
  FRESH_LABEL,
  agePage,
  freshRowLabel,
  gotoSettled,
  installFreshClock,
  placeBottomNearViewportEdge,
  pressRowTops,
  pressTargets,
  recordPresses,
  rewindClock,
} from "./support/rowDeleteGesture";

// Every test registers its own user and seeds its own data, so tests are independently schedulable.
test.describe.configure({ mode: "parallel" });

// HEL-1574 -- live verification of the icon rail and the resizable, collapsible context list. jsdom evaluates
// no media queries or layout, so the breakpoint boundary (768 is a phone, 769 is the rail shell), the persisted
// width and the phone tab tiling can only be observed in a real browser.

test.describe("HEL-1574 shell rail and context list", () => {
  for (const [label, viewport] of [
    ["desktop 1280px", { width: 1280, height: 900 }],
    ["phone 375px", { width: 375, height: 800 }],
  ] as const) {
    test(`Delete is a row action on the Pipelines and Sources overviews, keyboard reachable, at ${label}`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize(viewport);
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `delete${viewport.width}`,
        isolate: true,
      });
      const sourceName = `HEL-1574 Source ${viewport.width}`;
      const pipelineName = `HEL-1574 Pipeline ${viewport.width}`;
      const sourceRes = await page.request.post("/api/data-sources", {
        data: {
          name: sourceName,
          type: "static",
          columns: [{ name: "a", type: "integer" }],
          rows: [[1]],
        },
        headers: { [CSRF_HEADER]: "1" },
      });
      expect(sourceRes.status()).toBe(201);
      const source = (await sourceRes.json()) as { id: string };
      const sourceB = await page.request.post("/api/data-sources", {
        data: {
          name: `${sourceName} spare`,
          type: "static",
          columns: [{ name: "a", type: "integer" }],
          rows: [[1]],
        },
        headers: { [CSRF_HEADER]: "1" },
      });
      expect(sourceB.status()).toBe(201);
      const pipelineRes = await page.request.post("/api/pipelines", {
        data: { name: pipelineName, roots: [{ sourceId: source.id }] },
        headers: { [CSRF_HEADER]: "1" },
      });
      expect(pipelineRes.status()).toBe(201);

      // Pipelines overview.
      await page.goto("/pipelines");
      const pipelineDelete = page.getByRole("button", { name: `Delete ${pipelineName}` });
      await pipelineDelete.scrollIntoViewIfNeeded();
      await expect(pipelineDelete).toBeVisible();
      await pipelineDelete.focus();
      await page.keyboard.press("Enter");
      const group = page.getByRole("group", { name: `Confirm delete ${pipelineName}` });
      await expect(group).toBeFocused();
      await expect(group).toContainText(
        "Any panels bound to this pipeline's Outputs will stop working.",
      );
      await page.getByRole("button", { name: `Confirm delete ${pipelineName}` }).click();
      await expect(page.getByRole("button", { name: `Delete ${pipelineName}` })).toHaveCount(0);
      await expect(page).toHaveURL(/\/pipelines$/);

      // Sources overview: the source the pipeline used is free again, and the spare can go too.
      await page.goto("/sources");
      const sourceDelete = page.getByRole("button", { name: `Delete ${sourceName} spare` });
      await sourceDelete.scrollIntoViewIfNeeded();
      await expect(sourceDelete).toBeVisible();
      await sourceDelete.focus();
      await page.keyboard.press("Enter");
      await page.getByRole("button", { name: `Confirm delete ${sourceName} spare` }).click();
      await expect(page.getByRole("button", { name: `Delete ${sourceName} spare` })).toHaveCount(0);
      await expect(page).toHaveURL(/\/sources$/);
    });
  }

  for (const viewport of [
    { width: 1280, height: 700 },
    { width: 375, height: 700 },
  ]) {
    test(`row Delete confirm opens below its row: double-click, and the last row of a long list keeps the scroll, at ${viewport.width}px`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize(viewport);
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `scroll${viewport.width}`,
        isolate: true,
      });
      for (let i = 0; i < 28; i++) {
        const res = await page.request.post("/api/data-sources", {
          data: {
            name: `HEL-1574 Long ${String(i).padStart(2, "0")}`,
            type: "static",
            columns: [{ name: "a", type: "integer" }],
            rows: [[1]],
          },
          headers: { [CSRF_HEADER]: "1" },
        });
        expect(res.status()).toBe(201);
      }
      await installFreshClock(page, ["/api/data-sources"]);
      await page.goto("/sources");
      const deletes = page.getByRole("button", { name: /^Delete HEL-1574 Long/ });
      await expect(deletes).toHaveCount(28);

      // Double-click on a middle row's Delete: the confirm names that row and the row does not move.
      const middle = deletes.nth(10);
      const name = ((await middle.getAttribute("aria-label")) ?? "").replace(/^Delete /, "");
      await placeBottomNearViewportEdge(page, middle);
      await recordPresses(page, `Delete ${name}`);
      // HEL-1605: the rows are seconds old -- no waiting for the labels to settle, that is the layout under test.
      expect(await freshRowLabel(middle)).toMatch(FRESH_LABEL);
      await agePage(page);
      // `force`: Playwright's own pre-click scrolling (it re-aligns a target near the edge) is not under test.
      await middle.dblclick({ force: true });
      // Both presses of the double-click landed on THIS row's Delete: nothing slid under the pointer between them.
      expect(await pressTargets(page)).toEqual([`Delete ${name}`, `Delete ${name}`]);
      const [pressOneTop, pressTwoTop] = await pressRowTops(page);
      expect(Math.abs(pressTwoTop - pressOneTop)).toBeLessThan(2);
      await expect(page).toHaveURL(/\/sources$/);
      await expect(page.getByRole("group", { name: `Confirm delete ${name}` })).toBeVisible();
      await expect(page.getByRole("group", { name: /Confirm delete/ })).toHaveCount(1);
      await page.getByRole("button", { name: "Cancel" }).click();

      // Delete the last row: the scroll position stays at the bottom instead of jumping to the top.
      const last = deletes.last();
      await last.scrollIntoViewIfNeeded();
      const lastName = ((await last.getAttribute("aria-label")) ?? "").replace(/^Delete /, "");
      const scroller = page.locator(".app-content");
      await scroller.evaluate((el) => el.scrollTo(0, el.scrollHeight));
      const scrollBefore = await scroller.evaluate((el) => el.scrollTop);
      expect(scrollBefore).toBeGreaterThan(200);
      await last.click();
      await page.getByRole("button", { name: `Confirm delete ${lastName}` }).click();
      await expect(
        page.getByRole("button", { name: `Delete ${lastName}`, exact: true }),
      ).toHaveCount(0);
      await expect(deletes).toHaveCount(27);
      const scrollAfter = await scroller.evaluate((el) => el.scrollTop);
      expect(scrollAfter).toBeGreaterThan(scrollBefore - 300);
    });
  }

  test("at 375px a confirm opened with the table scrolled to its end stays in view, and Share/Delete have a gap", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 375, height: 800 });
    await registerAndLogin(page, request, { ...AUTH, label: "stickyconfirm", isolate: true });
    const name = "HEL-1574 Sticky Source With A Fairly Long Name";
    const srcRes = await page.request.post("/api/data-sources", {
      data: { name, type: "static", columns: [{ name: "a", type: "integer" }], rows: [[1]] },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(srcRes.status()).toBe(201);
    const source = (await srcRes.json()) as { id: string };
    const pipelineName = "HEL-1574 Sticky Pipeline With A Fairly Long Name";
    const pipeRes = await page.request.post("/api/pipelines", {
      data: { name: pipelineName, roots: [{ sourceId: source.id }] },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(pipeRes.status()).toBe(201);

    for (const [route, itemName, scroller] of [
      ["/sources", name, ".source-list-table__scroll"],
      ["/pipelines", pipelineName, ".pipeline-list-table__scroll"],
    ] as const) {
      await page.goto(route);
      const button = page.getByRole("button", { name: `Delete ${itemName}`, exact: true });
      await expect(button).toBeVisible();
      await page.locator(scroller).evaluate((el) => (el.scrollLeft = el.scrollWidth));
      await button.click();
      const group = page.getByRole("group", { name: `Confirm delete ${itemName}` });
      await expect(group).toBeVisible();
      const [box, scrollBox, viewport] = await Promise.all([
        group.boundingBox(),
        page.locator(scroller).boundingBox(),
        page.viewportSize(),
      ]);
      expect(box!.x).toBeGreaterThanOrEqual(scrollBox!.x - 1);
      expect(box!.x + box!.width).toBeLessThanOrEqual(scrollBox!.x + scrollBox!.width + 1);
      expect(box!.x + box!.width).toBeLessThanOrEqual(viewport!.width + 1);
      await expect(group.getByText(new RegExp(`Delete ${itemName}\\?`))).toBeInViewport();
      await expect(
        page.getByRole("button", { name: `Confirm delete ${itemName}` }),
      ).toBeInViewport();
      await page.getByRole("button", { name: "Cancel" }).click();
    }

    // Pipelines actions cell: Share and Delete are not touching.
    await page.goto("/pipelines");
    const share = await page.getByRole("button", { name: `Share ${pipelineName}` }).boundingBox();
    const del = await page
      .getByRole("button", { name: `Delete ${pipelineName}`, exact: true })
      .boundingBox();
    expect(del!.x - (share!.x + share!.width)).toBeGreaterThanOrEqual(7);
  });

  // HEL-1604: the second click of a double-click on a row's Delete must not navigate to the item. At 820px with the
  // list at 400px the table is narrow and scrolled, so the layout shifts under the first click's confirm.
  for (const viewport of [
    { width: 820, height: 800 },
    { width: 375, height: 700 },
  ]) {
    test(`${viewport.width}px, list at 400: double-clicking a row's Delete (confirm below the viewport) on Pipelines and Sources opens one confirm and stays on the page`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize(viewport);
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `dbl${viewport.width}`,
        isolate: true,
      });
      const patched = await page.request.patch("/api/users/me/preferences", {
        data: { contextListWidth: 400 },
        headers: { [CSRF_HEADER]: "1" },
      });
      expect(patched.status()).toBe(200);
      const ids: string[] = [];
      for (let i = 0; i < 22; i++) {
        const res = await page.request.post("/api/data-sources", {
          data: {
            name: `HEL-1604 Row ${String(i).padStart(2, "0")}`,
            type: "static",
            columns: [{ name: "a", type: "integer" }],
            rows: [[1]],
          },
          headers: { [CSRF_HEADER]: "1" },
        });
        expect(res.status()).toBe(201);
        ids.push(((await res.json()) as { id: string }).id);
      }
      for (let i = 0; i < 22; i++) {
        const res = await page.request.post("/api/pipelines", {
          data: {
            name: `HEL-1604 Pipe ${String(i).padStart(2, "0")}`,
            roots: [{ sourceId: ids[i] }],
          },
          headers: { [CSRF_HEADER]: "1" },
        });
        expect(res.status()).toBe(201);
      }
      const clockStart = await installFreshClock(page, ["/api/data-sources", "/api/pipelines"]);
      for (const [route, scroller, prefix] of [
        ["/pipelines", ".pipeline-list-table__scroll", "HEL-1604 Pipe"],
        ["/sources", ".source-list-table__scroll", "HEL-1604 Row"],
      ] as const) {
        await rewindClock(page, clockStart);
        await gotoSettled(page, route);
        const deletes = page.getByRole("button", { name: new RegExp(`^Delete ${prefix}`) });
        await expect(deletes).toHaveCount(22);
        await page.locator(scroller).evaluate((el) => (el.scrollLeft = el.scrollWidth));
        // A row whose confirm would open BELOW the viewport (its bottom 75px above the edge): the layout in which the
        // page used to scroll between the double-click's two clicks and the second one hit Cancel.
        const target = deletes.nth(15);
        const name = ((await target.getAttribute("aria-label")) ?? "").replace(/^Delete /, "");
        await placeBottomNearViewportEdge(page, target);
        await recordPresses(page, `Delete ${name}`);
        // HEL-1605: still in the first minute -- the layout in which a relabel used to move the row between presses.
        expect(await freshRowLabel(target)).toMatch(FRESH_LABEL);
        await agePage(page);
        // `force`: Playwright's own pre-click scrolling (it re-aligns a target near the edge) is not under test.
        await target.dblclick({ force: true });
        // Both presses of the double-click landed on THIS row's Delete: nothing slid under the pointer between them.
        expect(await pressTargets(page)).toEqual([`Delete ${name}`, `Delete ${name}`]);
        const [pressOneTop, pressTwoTop] = await pressRowTops(page);
        expect(Math.abs(pressTwoTop - pressOneTop)).toBeLessThan(2);
        await expect(page).toHaveURL(new RegExp(`${route}$`));
        await expect(page.getByRole("group", { name: /Confirm delete/ })).toHaveCount(1);
        await expect(page.getByRole("group", { name: `Confirm delete ${name}` })).toBeVisible();
        await page.getByRole("button", { name: "Cancel" }).click();
      }
    });
  }
});
