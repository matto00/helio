import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { AUTH, json, setPref } from "./support/hel1572-appearance-preferences";
import { LIVE_GRID_ITEMS, waitForPanelGrid } from "./support/panelGridReady";
import { measureBox } from "./support/touchTargetProbe";
import { assertTypeStyleActive } from "./support/typeStyle";
import { waitForWebFonts } from "./support/webFonts";

// HEL-1572 — Settings -> Appearance in a real browser: type style (no reload, survives a fresh browser context =
// another device, no flash of the default face), density (grid gutter + list rows), motion (Off / Full vs OS
// reduced-motion) and the accent / segment tap floor. Every test registers its own user (parallel-safe).
test.describe.configure({ mode: "parallel" });

test.describe("HEL-1572 density", () => {
  async function seedDashboard(request: APIRequestContext) {
    const dash = await request.post("/api/dashboards", {
      data: { name: "HEL-1572 Density" },
      headers: json,
    });
    expect(dash.status()).toBe(201);
    const dashboardId = ((await dash.json()) as { id: string }).id;
    const ids: string[] = [];
    for (const title of ["A", "B", "C"]) {
      const panel = await request.post("/api/panels", {
        data: {
          dashboardId,
          title: `HEL-1572 ${title}`,
          type: "markdown",
          config: { content: title },
        },
        headers: json,
      });
      expect(panel.status()).toBe(201);
      ids.push(((await panel.json()) as { id: string }).id);
    }
    const item = (panelId: string, x: number, y: number, w: number) => ({ panelId, x, y, w, h: 5 });
    const row = (w: number) => [
      item(ids[0], 0, 0, w),
      item(ids[1], w, 0, w),
      item(ids[2], 0, 5, w),
    ];
    // Two columns per row on lg / md / sm (half of 12 / 10 / 6 columns); xs is one 2-wide column.
    const layout = {
      lg: row(6),
      md: row(5),
      sm: row(3),
      xs: [item(ids[0], 0, 0, 2), item(ids[1], 0, 5, 2), item(ids[2], 0, 10, 2)],
    };
    const patch = await request.patch(`/api/dashboards/${dashboardId}/update`, {
      data: { fields: ["layout"], dashboard: { layout } },
      headers: json,
    });
    expect(patch.status(), await patch.text()).toBe(200);
  }

  /** The real grid's items. The skeleton grid fades out under it for a moment after the panels load (HEL-1584) and has
   *  `.react-grid-item`s of its own, so the items are taken from the live crossfade layer only. */
  const GRID_ITEMS = LIVE_GRID_ITEMS;

  /** Grid items in visual order (top, then left): DOM order follows the panel list, not the layout. */
  async function gridBoxes(page: Page) {
    const boxes = await page.locator(GRID_ITEMS).evaluateAll((els) =>
      els.map((el) => {
        const r = (el as HTMLElement).getBoundingClientRect();
        return { top: r.top, left: r.left, width: r.width, height: r.height };
      }),
    );
    return boxes.sort((a, b) => a.top - b.top || a.left - b.left);
  }

  test("Compact changes the grid gutter and row padding; panel tops do not move", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "density", isolate: true });
    await seedDashboard(page.request);
    await page.setViewportSize({ width: 1600, height: 1000 });
    await page.goto("/dashboards");
    await waitForPanelGrid(page, 3);
    await expect(page.locator("html")).toHaveAttribute("data-density", "comfortable");
    // Resolve the token to px through a real box (the computed custom property may still read "0.5rem").
    const gapToken = () =>
      page.evaluate(() => {
        const probe = document.createElement("div");
        probe.style.width = "var(--density-grid-gap)";
        document.body.appendChild(probe);
        const px = probe.getBoundingClientRect().width;
        probe.remove();
        return px;
      });
    const comfortableGap = await gapToken();
    // Let RGL settle its first layout pass.
    await expect.poll(async () => (await gridBoxes(page))[0]?.height).toBeGreaterThan(100);
    const before = await gridBoxes(page);
    const horizontalGapBefore = before[1].left - (before[0].left + before[0].width);
    expect(horizontalGapBefore).toBeCloseTo(comfortableGap, 0);

    await page.goto("/settings");
    await page.getByRole("radio", { name: "Compact" }).click();
    await expect(page.locator("html")).toHaveAttribute("data-density", "compact");
    const compactGap = await gapToken();
    expect(compactGap).toBeLessThan(comfortableGap);
    await page.goto("/dashboards");
    await waitForPanelGrid(page, 3);
    await expect.poll(async () => (await gridBoxes(page))[0]?.height).toBeGreaterThan(100);
    const after = await gridBoxes(page);

    const horizontalGapAfter = after[1].left - (after[0].left + after[0].width);
    expect(horizontalGapAfter).toBeCloseTo(compactGap, 0);
    // Panel tops never move; every panel is exactly the gutter difference taller.
    after.forEach((box, i) => {
      expect(box.top).toBeCloseTo(before[i].top, 0);
      expect(box.height).toBeCloseTo(before[i].height + (comfortableGap - compactGap), 0);
    });
    // The vertical gutter between row 1 and row 2 shrank by the same difference.
    const verticalGapBefore = before[2].top - (before[0].top + before[0].height);
    const verticalGapAfter = after[2].top - (after[0].top + after[0].height);
    expect(verticalGapBefore).toBeCloseTo(comfortableGap, 0);
    expect(verticalGapAfter).toBeCloseTo(compactGap, 0);
  });

  test("Compact tightens overview list rows and the context list by the documented token difference", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "density-rows", isolate: true });
    const source = await page.request.post("/api/data-sources", {
      data: {
        name: "HEL-1572 Source",
        type: "static",
        columns: [{ name: "a", type: "string" }],
        rows: [["x"]],
      },
      headers: json,
    });
    expect(source.status()).toBe(201);
    await page.setViewportSize({ width: 1280, height: 900 });
    const rowHeight = async () =>
      (await measureBox(page.locator(".source-list-table tbody tr").first())).height;
    await page.goto("/sources");
    await expect(page.locator(".source-list-table tbody tr").first()).toBeVisible();
    const padTop = () =>
      page
        .locator(".source-list-table tbody td")
        .first()
        .evaluate((el) => parseFloat(getComputedStyle(el).paddingTop));
    expect(await padTop()).toBe(8);
    // The row re-flows ~2px when the web face swaps in; measure only after it has (HEL-1613).
    await waitForWebFonts(page.locator(".source-list-table tbody tr").first());
    const comfortable = await rowHeight();

    await setPref(page.request, { density: "compact" });
    await page.goto("/sources");
    await expect(page.locator("html")).toHaveAttribute("data-density", "compact");
    await expect(page.locator(".source-list-table tbody tr").first()).toBeVisible();
    expect(await padTop()).toBe(4);
    // Top and bottom padding each shrink 8 -> 4.
    await waitForWebFonts(page.locator(".source-list-table tbody tr").first());
    expect(comfortable - (await rowHeight())).toBeCloseTo(8, 0);
  });
});

test.describe("HEL-1572 tabular numerals under every style", () => {
  // The failable alignment check (design D3): `.run-history-modal__row-duration` inherits the sans stack and sets
  // `tabular-nums`, so equal-digit-count values must render at EQUAL width under every style. `.mono` cannot serve:
  // it is always JetBrains Mono, so its widths are equal with or without `tabular-nums`.
  test("equal-digit durations render at equal width under sans / mono / serif, and the check fails without tabular-nums", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "tabular", isolate: true });
    const source = await page.request.post("/api/data-sources", {
      data: {
        name: "HEL-1572 Tabular",
        type: "static",
        columns: [{ name: "a", type: "string" }],
        rows: [["x"]],
      },
      headers: json,
    });
    expect(source.status()).toBe(201);
    const sourceId = ((await source.json()) as { id: string }).id;
    const pipeline = await page.request.post("/api/pipelines", {
      data: { name: "HEL-1572 Tabular Pipeline", roots: [{ sourceId }] },
      headers: json,
    });
    expect(pipeline.status()).toBe(201);
    const pipelineId = ((await pipeline.json()) as { id: string }).id;
    const run = await page.request.post(`/api/pipelines/${pipelineId}/run`, {
      data: {},
      headers: json,
    });
    expect(run.status()).toBe(200);

    const widths = (selector: string) =>
      page
        .locator(selector)
        .first()
        .evaluate((el) => {
          const measure = (text: string) => {
            el.textContent = text;
            return (el as HTMLElement).getBoundingClientRect().width;
          };
          // `min-width: 40px` would hide a difference: widen the box floor out of the way.
          (el as HTMLElement).style.minWidth = "0";
          (el as HTMLElement).style.display = "inline-block";
          return { ones: measure("1111"), eights: measure("8888") };
        });

    for (const style of ["sans", "mono", "serif"] as const) {
      await setPref(page.request, { typeStyle: style });
      await page.setViewportSize({ width: 1280, height: 900 });
      await page.goto(`/pipelines/${pipelineId}`);
      await assertTypeStyleActive(page, style);
      await page.getByRole("button", { name: "Pipeline actions" }).click();
      await page.getByRole("menuitem", { name: "Run history" }).click();
      await expect(page.locator(".run-history-modal__row-duration").first()).toBeVisible();
      await waitForWebFonts(page.getByRole("dialog", { name: "Run history" }));

      const { ones, eights } = await widths(".run-history-modal__row-duration");
      expect(Math.abs(ones - eights), `${style}: 1111 vs 8888`).toBeLessThanOrEqual(0.5);

      if (style === "sans") {
        // Mutation: without tabular-nums the Sans + mono run must go red (proportional digits differ in width).
        await page
          .locator(".run-history-modal__row-duration")
          .first()
          .evaluate((el) => ((el as HTMLElement).style.fontVariantNumeric = "proportional-nums"));
        const mutated = await widths(".run-history-modal__row-duration");
        expect(Math.abs(mutated.ones - mutated.eights)).toBeGreaterThan(0.5);
      }
    }
  });
});
