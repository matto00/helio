import { writeFileSync } from "node:fs";

import { expect, test, type Page } from "@playwright/test";

import { CSRF_HEADER } from "./support/auth";
import { waitForChartCanvas } from "./support/chartReady";
import { evidencePath } from "./support/evidencePath";
import { clearLog, log } from "./support/motionRecorder";
import { post } from "./support/motionPrimitivesSeed";
import { cardEnters, start, TICKET } from "./support/hel1584-motion-surfaces";
import { waitForPanelGrid, waitForPanelStack } from "./support/panelGridReady";

// HEL-1584 -- the motion pass on the product surfaces, in a REAL browser (jsdom reads every token as 0): the panel grid
// (cold-load entrance, drag lift and settle), the panel detail modal (backdrop, grow-from-card) and the command palette
// (entrance, results stagger), under Full, Subtle, Off and OS reduced motion with no saved choice, in both themes.
//
// Every run records, from inside the page, each animation and transition the browser starts (motionRecorder.ts). Off
// and OS reduce must run nothing that moves for longer than 0.01ms; Subtle fades only; Full is the control that must
// animate (so each assertion can go red). The behavioural tests below it cover the rules about WHEN the grid enters
// (never on a warm switch, a Home round trip or an edit refetch), the width of the new crossfade layers, and the chart
// refresh morph.

test.describe.configure({ mode: "parallel" });
test.use({ viewport: { width: 1440, height: 900 } });

const json = { [CSRF_HEADER]: "1" };

async function openDashboard(page: Page, id: string, cards = 3) {
  await page.goto(`/dashboards/${id}`);
  // HEL-1723: wait out the skeleton's stub cards (they are `.panel-grid-card`s too); the stack below 768px.
  // This branches on the viewport width; the product branches on the container width (PanelGrid.tsx:73). They agree at
  // the 1440 / 375 px widths this spec uses.
  const phone = (page.viewportSize()?.width ?? 1280) < 768;
  await (phone ? waitForPanelStack : waitForPanelGrid)(page, cards);
}

test.describe("HEL-1584 when the grid enters", () => {
  test("a warm tab switch, a Home round trip and an edit refetch play no entrance; an added panel pops", async ({
    page,
    request,
  }) => {
    test.setTimeout(180_000);
    const world = await start(page, request, "full", "warm");
    // First visit: network load, the cards enter.
    await openDashboard(page, world.dashboardId);
    // HEL-1658: poll the log (a positive assertion) rather than reading it once after a fixed wait.
    await expect
      .poll(async () => cardEnters(await log(page)).length, { message: "first visit enters" })
      .toBeGreaterThanOrEqual(3);
    await clearLog(page);

    // Warm switch: open a second dashboard as a tab (Control-click), then come back to the first tab within the TTL. The
    // tab's panels are restored from the warm copy, not fetched.
    const list = page.locator(".dashboard-list");
    await list
      .getByRole("button", { name: "M-warm Alpha", exact: true })
      .click({ modifiers: ["Control"] });
    await expect(page.getByRole("tab", { name: "M-warm Alpha" })).toBeVisible();
    await page.getByRole("tab", { name: "M-warm Alpha" }).click();
    await expect(page.getByText("No panels yet")).toBeVisible();
    await page.waitForTimeout(900);
    await clearLog(page);
    await page.getByRole("tab", { name: "M-warm Primary" }).click();
    await waitForPanelGrid(page, 3);
    await page.waitForTimeout(1200);
    expect(cardEnters(await log(page)), "warm switch plays no entrance").toEqual([]);
    expect(
      await page.locator("[data-entrance]").count(),
      "no entrance attribute on a warm restore",
    ).toBe(0);

    // Home round trip: leaving the dashboard view and coming back must not replay it.
    await page.getByRole("link", { name: "Helio home" }).click();
    await expect(page).toHaveURL(/\/home/);
    await page.waitForTimeout(500);
    await clearLog(page);
    await page.getByRole("link", { name: "Dashboards" }).first().click();
    await waitForPanelGrid(page, 3);
    await page.waitForTimeout(1200);
    expect(cardEnters(await log(page)), "Home round trip plays no entrance").toEqual([]);

    // Edit refetch: duplicate a panel through its card menu; the grid stays mounted, the new card pops once.
    await clearLog(page);
    const metric = page.locator(".panel-grid-card", { hasText: "M-warm Metric" }).first();
    await metric.hover();
    await metric.getByRole("button", { name: /panel actions/i }).click();
    await page.getByRole("menuitem", { name: "Duplicate" }).click();
    await expect(page.locator(".panel-grid-card")).toHaveCount(4);
    // Wait for the refetch behind the duplicate to land (the new card's data), not just the optimistic append.
    await page.waitForTimeout(2500);
    const entrance = await page
      .locator(".panel-grid > .react-grid-item")
      .evaluateAll((els) => els.map((el) => el.getAttribute("data-entrance")));
    expect(
      entrance.filter((e) => e === "pop"),
      "exactly the new panel pops",
    ).toHaveLength(1);
    expect(
      entrance.filter((e) => e === "enter"),
      "no one else re-enters",
    ).toHaveLength(0);
    const cardPops = async () =>
      (await log(page)).filter(
        (r) => r.name === "motion-enter" && r.target.includes("panel-grid-card"),
      );
    // HEL-1658: the pop's animationstart can land after the 2.5s wait on a slow runner; wait for it, then pin the count.
    await expect.poll(async () => (await cardPops()).length).toBeGreaterThanOrEqual(1);
    const pops = await cardPops();
    expect(pops, "the existing cards do not animate; the new one pops").toHaveLength(1);
    expect(pops[0].delay).toBe(0);
    // The pop runs on the overshoot curve (a CSS animation's curve lives on its keyframes, so read it from the cascade).
    const popCurve = await page
      .locator('.panel-grid > .react-grid-item[data-entrance="pop"] > .panel-grid-card')
      .evaluate((el) => getComputedStyle(el).animationTimingFunction);
    expect(popCurve).toContain("1.1");

    // The refetch happened under the mounted grid: leaving and coming back plays nothing.
    await page.getByRole("link", { name: "Helio home" }).click();
    await expect(page).toHaveURL(/\/home/);
    await page.waitForTimeout(500);
    await clearLog(page);
    await page.getByRole("link", { name: "Dashboards" }).first().click();
    await waitForPanelGrid(page, 4);
    await page.waitForTimeout(1200);
    expect(cardEnters(await log(page)), "add-panel then Home round trip plays no entrance").toEqual(
      [],
    );
  });
});

test.describe("HEL-1584 the new crossfade layers keep their container's width", () => {
  for (const width of [1440, 375] as const) {
    test(`grid root, phone stack and a lazily loaded route at ${width}px`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await page.setViewportSize({ width, height: 900 });
      const world = await start(page, request, "full", `width${width}`);
      await openDashboard(page, world.dashboardId);
      await page.waitForTimeout(1500);
      const dims = await page.evaluate(() => {
        const width = (el: Element | null) => el?.getBoundingClientRect().width ?? -1;
        const zoom = document.querySelector(".panel-list__zoom-container");
        return {
          zoom: width(zoom),
          crossfade: width(zoom?.querySelector(":scope > .crossfade") ?? null),
          layer: width(zoom?.querySelector(":scope > .crossfade > .crossfade__layer") ?? null),
          grid: width(document.querySelector(".panel-grid")),
          stack: width(document.querySelector(".mobile-panel-stack")),
          shell: width(document.querySelector(".panel-grid-shell")),
        };
      });
      expect(dims.zoom).toBeGreaterThan(300);
      expect(Math.abs(dims.crossfade - dims.zoom)).toBeLessThan(1.5);
      expect(Math.abs(dims.layer - dims.zoom)).toBeLessThan(1.5);
      expect(Math.abs(dims.shell - dims.zoom)).toBeLessThan(1.5);
      if (width >= 768) expect(Math.abs(dims.grid - dims.zoom)).toBeLessThan(1.5);
      else expect(Math.abs(dims.stack - dims.zoom)).toBeLessThan(1.5);

      // A lazily loaded route (the proposal review page) is as wide as its outlet.
      await page.goto("/proposals/review");
      await expect(page.locator(".app-tabpanel > .crossfade")).toBeVisible();
      await page.waitForTimeout(800);
      const route = await page.evaluate(() => {
        const outlet = document.querySelector(".app-content") as HTMLElement;
        const width = (el: Element | null) => el?.getBoundingClientRect().width ?? -1;
        return {
          outlet: outlet.clientWidth,
          crossfade: width(outlet.querySelector(".app-tabpanel > .crossfade")),
          layer: width(outlet.querySelector(".app-tabpanel > .crossfade > .crossfade__layer")),
          skeletonStillMounted: !!outlet.querySelector(".crossfade__skeleton"),
        };
      });
      expect(Math.abs(route.crossfade - route.outlet)).toBeLessThan(1.5);
      expect(Math.abs(route.layer - route.outlet)).toBeLessThan(1.5);
      expect(route.skeletonStillMounted, "the fallback is gone once the route has loaded").toBe(
        false,
      );
      await page.screenshot({ path: evidencePath(TICKET, `route-width-${width}.png`) });
    });
  }
});

test.describe("HEL-1584 chart refresh", () => {
  test("a same-shape data refresh morphs the series in place under Full (bars never collapse to zero)", async ({
    page,
    request,
  }) => {
    test.setTimeout(150_000);
    const world = await start(page, request, "full", "refresh");
    await openDashboard(page, world.dashboardId);
    await waitForChartCanvas(page);
    await page.waitForTimeout(2500);

    const put = await request.put(`/api/data-sources/${world.sourceId}/rows`, {
      data: {
        rows: [
          ["East", 90],
          ["West", 640],
          ["North", 150],
          ["South", 700],
        ],
      },
      headers: json,
    });
    expect(put.status(), await put.text()).toBe(200);
    await post(request, `/api/pipelines/${world.pipelineId}/run`, {});
    const refreshedAt = await page.evaluate(() => performance.now());
    await page
      .locator(".panel-grid-card", { hasText: "M-refresh Chart" })
      .getByRole("button", { name: "Refresh M-refresh Chart" })
      .click();
    // HEL-1658: wait on the chart's own state, not a wall-clock window. The morph is done once the zrender animation
    // clock has gone unfinished after the click and then finished again; a hard cut never makes it unfinished.
    const chartState = () =>
      page.evaluate(() => {
        const w = window as unknown as {
          __chartBars: Array<{ t: number; sum: number }>;
          __chartEdges: Array<{ t: number; unfinished: boolean }>;
        };
        return { bars: [...w.__chartBars], edges: [...w.__chartEdges] };
      });
    await expect
      .poll(
        async () => {
          const { edges } = await chartState();
          const started = edges.findIndex((e) => e.t >= refreshedAt && e.unfinished);
          return started >= 0 && edges.slice(started + 1).some((e) => !e.unfinished);
        },
        {
          message:
            "the chart animation clock ran (went unfinished, then finished) after the refresh",
        },
      )
      .toBe(true);
    const { bars: samples, edges } = await chartState();
    const started = edges.find((e) => e.t >= refreshedAt && e.unfinished)!;
    const finished = edges.find((e) => e.t > started.t && !e.unfinished)!;

    const settled = samples.filter((b) => b.t < refreshedAt).at(-1)?.sum ?? 0;
    // Frames from the click until one frame after the clock finished: the whole morph, however slow the runner is.
    const after = samples.filter((b) => b.t >= refreshedAt).filter((b) => b.t <= finished.t + 100);
    const final = samples.at(-1)?.sum ?? 0;
    expect(Math.abs(final - settled), "the data really changed").toBeGreaterThan(1);
    expect(
      Math.abs((after.at(-1)?.sum ?? 0) - final),
      "the morph reached the new bars when the clock finished",
    ).toBeLessThan(Math.abs(final - settled) * 0.05);
    const lo = Math.min(settled, final);
    const hi = Math.max(settled, final);
    const between = after
      .map((b) => b.sum)
      .filter((v) => v > lo + (hi - lo) * 0.05 && v < hi - (hi - lo) * 0.05);
    // A hard cut draws 0 frames between the old and the new bars and never starts the animation clock; a slow runner
    // draws fewer frames per tween, so one frame is the floor and the clock edges are the second, hard-cut-proof signal.
    expect(
      between.length,
      "intermediate frames between the old and the new bars (a morph)",
    ).toBeGreaterThanOrEqual(1);
    expect(
      Math.min(...after.map((b) => b.sum)) / settled,
      "bars never collapse toward zero",
    ).toBeGreaterThan(0.4);
    const ids = await page.evaluate(() => {
      const chart = (
        window as unknown as {
          __findChart: () => { getOption(): { series: Array<{ id?: string }> } };
        }
      ).__findChart();
      return chart.getOption().series.map((s) => s.id);
    });
    expect(ids).toEqual(["bar:amount"]);
    writeFileSync(
      evidencePath(TICKET, "chart-refresh-morph.json"),
      JSON.stringify(
        {
          settled,
          final,
          framesBetween: between.length,
          minRatio: Math.min(...after.map((b) => b.sum)) / settled,
          ids,
        },
        null,
        2,
      ),
    );
  });
});

test.describe("HEL-1584 save and run feedback", () => {
  for (const theme of ["light", "dark"] as const) {
    test(`a layout save pops a check beside the save state under Full (${theme})`, async ({
      page,
      request,
    }) => {
      test.setTimeout(150_000);
      const world = await start(page, request, "full", `save-${theme}`, theme);
      await openDashboard(page, world.dashboardId);
      await page.waitForTimeout(1500);
      await page.getByRole("button", { name: "Edit layout" }).click();
      await expect(page.locator(".panel-grid--editing")).toBeVisible();
      await page.waitForTimeout(600);
      const handle = page
        .locator(".panel-grid > .react-grid-item")
        .filter({ hasText: "Metric" })
        .locator(".panel-grid-card__handle");
      const box = (await handle.boundingBox())!;
      await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
      await page.mouse.down();
      await page.mouse.move(box.x + 140, box.y + 30, { steps: 8 });
      await page.mouse.up();
      await expect(page.getByText("Unsaved changes").first()).toBeVisible();
      await clearLog(page);
      await page.getByRole("button", { name: "Save now" }).first().click();
      const check = page.getByRole("img", { name: "Saved" }).first();
      await expect(check).toBeVisible({ timeout: 10_000 });
      // HEL-1658: the recorder logs the pop on animationstart, which can land a frame after the check is visible.
      const pops = async () =>
        (await log(page)).filter(
          (r) => r.name === "motion-enter" && r.target.includes("motion-pop"),
        );
      await expect
        .poll(async () => (await pops()).length, { message: "the check pops" })
        .toBeGreaterThanOrEqual(1);
      const pop = await pops();
      const checkCurve = await check.evaluate((el) => getComputedStyle(el).animationTimingFunction);
      expect(checkCurve).toContain("1.1");
      await page.screenshot({ path: evidencePath(TICKET, `save-check-${theme}.png`) });
      writeFileSync(evidencePath(TICKET, `save-check-${theme}.json`), JSON.stringify(pop, null, 2));
    });
  }
});
