import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { selectRow } from "./support/pipelineSpine";
import {
  AUTH,
  EDITOR,
  OUTPUT,
  SPINE,
  ariaNow,
  dragBy,
  height,
  openPipeline,
  seed,
  separator,
  storedSizes,
  width,
} from "./support/hel2033-resizable-panes";

// HEL-2033: handles, keyboard, drag limits, reset, persistence and window clamping on the desktop pipeline page.

test.describe("HEL-2033 resizable pipeline panes: handles (live)", () => {
  test.setTimeout(75_000);
  let pipelineId = "";

  test.beforeEach(async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "handles" });
    pipelineId = (await seed(page)).pipelineId;
  });

  test("three labelled, focusable separators with aria values at 1280x800", async ({ page }) => {
    await openPipeline(page, pipelineId, { width: 1280, height: 800 });
    await selectRow(page, 0);
    for (const [name, orientation] of [
      [SPINE, "vertical"],
      [EDITOR, "horizontal"],
      [OUTPUT, "vertical"],
    ] as const) {
      const handle = separator(page, name);
      await expect(handle).toHaveCount(1);
      await expect(handle).toHaveAttribute("aria-orientation", orientation);
      const [now, min, max] = await Promise.all(
        ["aria-valuenow", "aria-valuemin", "aria-valuemax"].map(async (a) =>
          Number(await handle.getAttribute(a)),
        ),
      );
      expect(min).toBeLessThanOrEqual(now);
      expect(now).toBeLessThanOrEqual(max);
      const controls = await handle.getAttribute("aria-controls");
      expect(controls).toBeTruthy();
      await expect(page.locator(`#${controls}`)).toHaveCount(1);
      await handle.focus();
      await expect(handle).toBeFocused();
    }
  });

  test("the narrow-desktop layout has the steps and editor handles and a horizontal Output bar once opened", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 900, height: 800 });
    await selectRow(page, 0);
    await expect(separator(page, SPINE)).toHaveAttribute("aria-orientation", "vertical");
    await expect(separator(page, EDITOR)).toHaveAttribute("aria-orientation", "horizontal");
    await expect(separator(page, OUTPUT)).toHaveCount(0);
    await page.locator(".live-output__toggle").click();
    await expect(separator(page, OUTPUT)).toHaveAttribute("aria-orientation", "horizontal");
    const scroller = page.locator(".spine-body__live-output-scroll");
    const before = await height(scroller);
    await separator(page, OUTPUT).focus();
    await page.keyboard.press("ArrowUp");
    await expect.poll(() => height(scroller)).toBeCloseTo(before + 16, 0);
    await page.locator(".live-output__toggle").click();
    await expect(separator(page, OUTPUT)).toHaveCount(0);
  });

  test("keyboard: steps list ArrowRight +16, Output ArrowLeft +16", async ({ page }) => {
    await openPipeline(page, pipelineId, { width: 1600, height: 900 });
    const spine = page.locator(".spine-body__spine");
    const s0 = await width(spine);
    await separator(page, SPINE).focus();
    await page.keyboard.press("ArrowRight");
    await expect.poll(() => width(spine)).toBeCloseTo(s0 + 16, 0);
    expect(await ariaNow(separator(page, SPINE))).toBe(Math.round(s0 + 16));

    const out = page.locator(".spine-body__live-output");
    const o0 = await width(out);
    await separator(page, OUTPUT).focus();
    await page.keyboard.press("ArrowLeft");
    await expect.poll(() => width(out)).toBeCloseTo(o0 + 16, 0);
  });

  test("a drag stops at the maximum and leaves the centre column 320px", async ({ page }) => {
    await openPipeline(page, pipelineId, { width: 1280, height: 800 });
    const handle = separator(page, SPINE);
    await dragBy(page, handle, 900, 0);
    const spine = await width(page.locator(".spine-body__spine"));
    expect(spine).toBeLessThanOrEqual(480.5);
    expect(await ariaNow(handle)).toBe(Math.round(spine));
    expect(await width(page.locator(".spine-body__main"))).toBeGreaterThanOrEqual(319.5);
    await dragBy(page, handle, -900, 0);
    expect(await width(page.locator(".spine-body__spine"))).toBeCloseTo(180, 0);
  });

  test("double-click resets a pane and a reload shows the default", async ({ page }) => {
    await openPipeline(page, pipelineId, { width: 1280, height: 800 });
    const spine = page.locator(".spine-body__spine");
    const d0 = await width(spine);
    await dragBy(page, separator(page, SPINE), 60, 0);
    const moved = await width(spine);
    expect(moved).toBeGreaterThan(d0 + 20);
    expect((await storedSizes(page))?.spineWidth).toBeCloseTo(moved, 0);
    await page.reload();
    await expect(page.locator(".spine-body")).toBeVisible();
    expect(await width(spine)).toBeCloseTo(moved, 0);
    await separator(page, SPINE).dblclick();
    await expect.poll(() => width(spine)).toBeCloseTo(d0, 0);
    expect(await storedSizes(page)).toBeNull();
    await page.reload();
    await expect(page.locator(".spine-body")).toBeVisible();
    expect(await width(spine)).toBeCloseTo(d0, 0);
  });

  test("narrowing the window clamps the applied Output width, widening restores the stored one", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1600, height: 900 });
    const out = page.locator(".spine-body__live-output");
    const handle = separator(page, OUTPUT);
    await handle.focus();
    await page.keyboard.press("End");
    await expect.poll(() => width(out)).toBeGreaterThan(560);
    const wide = await width(out);
    const stored = (await storedSizes(page))?.outputWidth;
    expect(stored).toBeCloseTo(wide, 0);

    await page.setViewportSize({ width: 1280, height: 800 });
    await expect.poll(() => width(out)).toBeLessThan(wide - 100);
    const narrowed = await width(out);
    expect(await ariaNow(handle)).toBe(Math.round(narrowed));
    expect(narrowed).toBeLessThanOrEqual(Number(await handle.getAttribute("aria-valuemax")) + 0.5);
    expect(await width(page.locator(".spine-body__main"))).toBeGreaterThanOrEqual(319.5);
    expect((await storedSizes(page))?.outputWidth).toBeCloseTo(stored ?? 0, 0);

    await page.setViewportSize({ width: 1600, height: 900 });
    await expect.poll(() => width(out)).toBeCloseTo(wide, 0);
  });

  test("after a window shrink, moving the steps list left and back neither locks it nor grows the Output", async ({
    page,
  }) => {
    // The skeptic's repro (HEL-2033 final gate): a stored Output width larger than the room used to lock the neighbour
    // and grow into every pixel the user freed.
    await openPipeline(page, pipelineId, { width: 1600, height: 900 });
    const out = page.locator(".spine-body__live-output");
    const spine = page.locator(".spine-body__spine");
    await dragBy(page, separator(page, OUTPUT), -600, 0);
    await page.setViewportSize({ width: 1280, height: 800 });
    await expect.poll(async () => (await width(out)) < 500).toBe(true);
    const spine0 = await width(spine);
    const out0 = await width(out);
    await dragBy(page, separator(page, SPINE), -60, 0);
    await expect.poll(() => width(spine)).toBeCloseTo(spine0 - 60, 0);
    expect(await width(out)).toBeCloseTo(out0, 0);
    await dragBy(page, separator(page, SPINE), 60, 0);
    await expect.poll(() => width(spine)).toBeCloseTo(spine0, 0);
    expect(await width(out)).toBeCloseTo(out0, 0);
  });

  test("after a shrink with the steps list stored at its maximum, the centre column keeps 320px and the Output handle reports its painted width", async ({
    page,
  }) => {
    // Skeptic final-2 CR1: neighbour range math must use the painted (not the clamped) Output width.
    await openPipeline(page, pipelineId, { width: 1600, height: 900 });
    await separator(page, SPINE).focus();
    await page.keyboard.press("End");
    await expect.poll(async () => (await storedSizes(page))?.spineWidth).toBeGreaterThan(400);
    await page.setViewportSize({ width: 1280, height: 800 });
    const out = page.locator(".spine-body__live-output");
    const main = page.locator(".spine-body__main");
    await expect.poll(async () => (await width(main)) >= 319.5).toBe(true);
    expect(await width(main)).toBeGreaterThanOrEqual(319.5);
    const painted = await width(out);
    expect(Math.abs((await ariaNow(separator(page, OUTPUT))) - painted)).toBeLessThanOrEqual(1);
    const spine = page.locator(".spine-body__spine");
    expect(
      Math.abs((await ariaNow(separator(page, SPINE))) - (await width(spine))),
    ).toBeLessThanOrEqual(1);
  });

  test("an unsized editor painted above its range: a downward drag never shrinks it and the handle reports its painted height", async ({
    page,
  }) => {
    // Skeptic final-2 CR2 at 900x700 with the Output section open and nothing stored.
    await openPipeline(page, pipelineId, { width: 900, height: 700 });
    await selectRow(page, 0);
    await page.locator(".live-output__toggle").click();
    await expect(separator(page, OUTPUT)).toHaveCount(1);
    const editor = page.locator(".spine-body__editor");
    const h0 = await height(editor);
    expect(Math.abs((await ariaNow(separator(page, EDITOR))) - h0)).toBeLessThanOrEqual(1);
    await dragBy(page, separator(page, EDITOR), 0, 6);
    const h1 = await height(editor);
    expect(h1).toBeGreaterThanOrEqual(h0 - 0.5);
    expect(Math.abs((await ariaNow(separator(page, EDITOR))) - h1)).toBeLessThanOrEqual(1);
  });

  test("an unsized editor painted above its range: a shrinking drag paints what it commits and stays inside the range", async ({
    page,
  }) => {
    // Evaluation-4 CR1 at 900x700: the frame under the pointer must equal the size after release.
    await openPipeline(page, pipelineId, { width: 900, height: 700 });
    await selectRow(page, 0);
    await page.locator(".live-output__toggle").click();
    await expect(separator(page, OUTPUT)).toHaveCount(1);
    const editor = page.locator(".spine-body__editor");
    const handle = separator(page, EDITOR);
    const h0 = await height(editor);
    await dragBy(page, handle, 0, -30, false);
    await expect.poll(() => height(editor)).toBeLessThan(h0 - 1);
    const before = await height(editor);
    await page.mouse.up();
    await expect.poll(async () => (await storedSizes(page))?.editorHeight).toBeGreaterThan(0);
    const after = await height(editor);
    const valueMax = Number(await handle.getAttribute("aria-valuemax"));
    expect(Math.abs(after - before)).toBeLessThanOrEqual(1);
    expect(before).toBeLessThanOrEqual(valueMax + 1);
    expect(after).toBeLessThanOrEqual(valueMax + 1);
    expect(valueMax).toBeLessThan(h0);
    expect((await storedSizes(page))?.editorHeight).toBeCloseTo(after, 0);
  });

  test("an unsized editor painted above its range: ArrowUp moves it to at most the range maximum and stores that size", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 900, height: 700 });
    await selectRow(page, 0);
    await page.locator(".live-output__toggle").click();
    await expect(separator(page, OUTPUT)).toHaveCount(1);
    const editor = page.locator(".spine-body__editor");
    const handle = separator(page, EDITOR);
    const h0 = await height(editor);
    await handle.focus();
    await page.keyboard.press("ArrowUp");
    await expect.poll(() => height(editor)).toBeLessThan(h0 - 1);
    const after = await height(editor);
    const valueMax = Number(await handle.getAttribute("aria-valuemax"));
    expect(after).toBeLessThanOrEqual(valueMax + 1);
    expect((await storedSizes(page))?.editorHeight).toBeCloseTo(after, 0);
  });

  for (const viewport of [
    { width: 1280, height: 800 },
    { width: 900, height: 700 },
  ]) {
    test(`a drag right after a double-click reset still resizes the pane at ${viewport.width}x${viewport.height}`, async ({
      page,
    }) => {
      // Evaluation-4 CR2: a double-click used to leave a text selection, so the next drag ended in pointercancel.
      await openPipeline(page, pipelineId, viewport);
      await selectRow(page, 0);
      const spine = page.locator(".spine-body__spine");
      const s0 = await width(spine);
      await separator(page, SPINE).dblclick();
      await dragBy(page, separator(page, SPINE), 40, 0);
      await expect.poll(() => width(spine)).toBeGreaterThan(s0 + 20);
      const editor = page.locator(".spine-body__editor");
      const e0 = await height(editor);
      await separator(page, EDITOR).dblclick();
      await dragBy(page, separator(page, EDITOR), 0, -30);
      await expect.poll(() => height(editor)).toBeLessThan(e0 - 10);
    });
  }

  test("a press and release on the editor handle without movement changes nothing", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1280, height: 800 });
    await selectRow(page, 0);
    const editor = page.locator(".spine-body__editor");
    const h0 = await height(editor);
    await dragBy(page, separator(page, EDITOR), 0, 0);
    expect(await height(editor)).toBeCloseTo(h0, 0);
    expect(await storedSizes(page)).toBeNull();
  });

  test("tab order: the steps handle follows the steps list, the Output handle precedes the Output", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1280, height: 800 });
    const order = await page.evaluate(() => {
      const spine = document.querySelector(".spine-body__spine")!;
      const output = document.querySelector(".spine-body__live-output")!;
      const steps = document.querySelector('[aria-label="Resize steps list"]');
      const outputHandle = document.querySelector('[aria-label="Resize output pane"]');
      return {
        stepsAfterList: spine.nextElementSibling === steps,
        outputBeforeColumn: output.previousElementSibling === outputHandle,
      };
    });
    expect(order).toEqual({ stepsAfterList: true, outputBeforeColumn: true });
  });

  test("390x844 keeps the stacked phone layout with no pane separators", async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`/pipelines/${pipelineId}`);
    await page.waitForLoadState("networkidle");
    await expect(page.getByRole("separator")).toHaveCount(0);
    await expect(page.locator(".spine-body")).toHaveCount(0);
  });
});
