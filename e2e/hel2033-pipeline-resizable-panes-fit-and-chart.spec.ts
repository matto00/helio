import { expect, test } from "@playwright/test";

import {
  EDITOR_MIN,
  PREVIEW_MIN,
  PREVIEW_TITLE_ROW,
} from "../frontend/src/features/pipelines/ui/spine/paneSizeRanges";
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

// HEL-2033: the page fits the viewport, the chart follows the Output pane live, and the vertical panes keep a chosen height.

test.describe("HEL-2033 resizable pipeline panes: fit, chart, vertical panes (live)", () => {
  test.setTimeout(75_000);
  let pipelineId = "";

  test.beforeEach(async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "fit" });
    pipelineId = (await seed(page)).pipelineId;
  });

  for (const size of [
    { width: 1280, height: 800 },
    { width: 900, height: 800 },
  ]) {
    test(`the outer containers never scroll with 30+ steps and a tall step config at ${size.width}x${size.height}`, async ({
      page,
    }, testInfo) => {
      await openPipeline(page, pipelineId, size);
      await selectRow(page, 0);
      await expect(page.locator(".spine-row")).toHaveCount(31);
      const probe = await page.evaluate(() => {
        const page = document.querySelector<HTMLElement>(".pipeline-detail-page--spine")!;
        const scrollers: HTMLElement[] = [page];
        for (let el = page.parentElement; el !== null; el = el.parentElement) {
          const overflow = getComputedStyle(el).overflowY;
          if (overflow === "auto" || overflow === "scroll") scrollers.push(el);
        }
        for (const sel of ["#app-main-content", ".app-body"]) {
          const el = document.querySelector<HTMLElement>(sel);
          if (el !== null && !scrollers.includes(el)) scrollers.push(el);
        }
        scrollers.push(document.documentElement);
        const named = (el: HTMLElement) =>
          `${el.tagName.toLowerCase()}${el.id ? `#${el.id}` : ""}${
            el.className && typeof el.className === "string" ? `.${el.className.split(" ")[0]}` : ""
          }`;
        return scrollers.map((el) => ({
          name: named(el),
          scrollHeight: el.scrollHeight,
          clientHeight: el.clientHeight,
        }));
      });
      await testInfo.attach("scrollers.json", { body: JSON.stringify(probe, null, 2) });
      console.log(`[HEL-2033] scrollers ${size.width}x${size.height}: ${JSON.stringify(probe)}`);
      const names = probe.map((p) => p.name);
      expect(names.some((n) => n.includes("pipeline-detail-page"))).toBe(true);
      expect(names.some((n) => n.startsWith("main#app-main-content"))).toBe(true);
      expect(names.some((n) => n.startsWith("div.app-body"))).toBe(true);
      for (const p of probe) expect(p.scrollHeight, `${p.name} scrolls`).toBe(p.clientHeight);
      const inner = await page.evaluate(() => ({
        spine: (() => {
          const el = document.querySelector<HTMLElement>(".spine-body__spine")!;
          return el.scrollHeight > el.clientHeight;
        })(),
        editor: (() => {
          const el = document.querySelector<HTMLElement>(".spine-body__editor")!;
          return el.scrollHeight > el.clientHeight;
        })(),
      }));
      expect(inner.spine, "the steps pane scrolls inside itself").toBe(true);
      expect(inner.editor, "the editor pane scrolls inside itself").toBe(true);
    });
  }

  test("the chart is wider and taller mid-drag; a table card keeps its height", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1600, height: 900 });
    await selectRow(page, 0);
    const canvas = page.locator(".live-output__card canvas").first();
    await expect(canvas).toBeVisible();
    const out = page.locator(".spine-body__live-output");
    const o0 = await width(out);
    const c0 = await canvas.boundingBox();
    const handle = separator(page, OUTPUT);
    await dragBy(page, handle, -120, 0, false);
    await expect.poll(() => width(out)).toBeGreaterThan(o0 + 100);
    await expect
      .poll(async () => (await canvas.boundingBox())?.width ?? 0)
      .toBeGreaterThan((c0?.width ?? 0) + 60);
    await expect
      .poll(async () => (await canvas.boundingBox())?.height ?? 0)
      .toBeGreaterThan((c0?.height ?? 0) + 20);
    await page.mouse.up();

    await selectRow(page, 1);
    const card = page.locator(".live-output__card");
    await expect(card).toBeVisible();
    expect(await height(card)).toBeCloseTo(220, 0);
    await dragBy(page, handle, 60, 0);
    expect(await height(card)).toBeCloseTo(220, 0);
  });

  test("a stored Output width leaves no third track in the narrow-desktop layout", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1600, height: 900 });
    await separator(page, OUTPUT).focus();
    await page.keyboard.press("End");
    await expect.poll(async () => (await storedSizes(page))?.outputWidth).toBeGreaterThan(500);
    await openPipeline(page, pipelineId, { width: 900, height: 800 });
    const layout = await page.evaluate(() => {
      const body = document.querySelector<HTMLElement>(".spine-body")!;
      const tracks = getComputedStyle(body).gridTemplateColumns.split(" ");
      return {
        tracks,
        body: body.getBoundingClientRect().width,
        spine: document.querySelector(".spine-body__spine")!.getBoundingClientRect().width,
        main: document.querySelector(".spine-body__main")!.getBoundingClientRect().width,
      };
    });
    expect(layout.tracks.length === 2 || layout.tracks[2] === "0px").toBe(true);
    expect(layout.main).toBeCloseTo(layout.body - layout.spine, 0);
  });

  test("a chosen editor height holds across steps, resets on double-click, spacing unchanged", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1280, height: 800 });
    await selectRow(page, 0);
    const editor = page.locator(".spine-body__editor");
    const preview = page.locator(".step-preview");
    const gap = async () =>
      (await preview.evaluate((el) => el.getBoundingClientRect().top)) -
      (await editor.evaluate((el) => el.getBoundingClientRect().bottom));
    const rowGap = await page
      .locator(".spine-body__main")
      .evaluate((el) => parseFloat(getComputedStyle(el).rowGap));
    expect(await gap()).toBeCloseTo(rowGap, 0);

    const handle = separator(page, EDITOR);
    const h0 = await height(editor);
    await handle.focus();
    await page.keyboard.press("ArrowDown");
    await expect.poll(() => height(editor)).toBeCloseTo(h0 + 16, 0);
    const chosen = await height(editor);
    expect(await ariaNow(handle)).toBe(Math.round(chosen));
    expect(await gap()).toBeCloseTo(rowGap, 0);

    await selectRow(page, 2);
    await expect(handle).toBeVisible();
    expect(await height(editor)).toBeCloseTo(chosen, 0);
    expect(await height(preview)).toBeGreaterThan(90);

    await handle.dblclick();
    await expect
      .poll(async () => {
        const el = await editor.evaluate((e) => ({
          h: e.getBoundingClientRect().height,
          s: e.scrollHeight,
        }));
        return Math.abs(el.h - el.s) < 1.5 && el.h < chosen - 20;
      })
      .toBe(true);
    expect(await storedSizes(page)).toBeNull();
    expect(await ariaNow(separator(page, SPINE))).toBeGreaterThan(0);
  });

  test("records the Output's growth headroom at 1280x800 with the list open, with the steps list narrowed, and collapsed", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1280, height: 800 });
    const handle = separator(page, OUTPUT);
    const room = async (label: string) => {
      const now = await ariaNow(handle);
      const max = Number(await handle.getAttribute("aria-valuemax"));
      const centre = await width(page.locator(".spine-body__main"));
      console.log(
        `[HEL-2033] headroom 1280x800 ${label}: now=${now} max=${max} grow=${max - now} centre=${Math.round(centre)}`,
      );
      return max - now;
    };
    expect(await room("list open")).toBeGreaterThanOrEqual(0);
    await separator(page, SPINE).focus();
    await page.keyboard.press("Home");
    await expect.poll(() => width(page.locator(".spine-body__spine"))).toBeCloseTo(180, 0);
    expect(await room("list open, steps list at its minimum")).toBeGreaterThan(100);
    await page.keyboard.press("End");
    const list = page.getByRole("separator", { name: /^Resize .* list$/ }).first();
    await list.focus();
    await page.keyboard.press("Enter");
    await expect.poll(() => width(page.locator(".spine-body"))).toBeGreaterThan(1100);
    expect(await room("list collapsed, steps list at its maximum")).toBeGreaterThan(100);
  });

  test("the Output section at its maximum still leaves the preview its minimum (editor at its maximum)", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 900, height: 800 });
    await selectRow(page, 0);
    await page.locator(".live-output__toggle").click();
    await separator(page, OUTPUT).focus();
    await page.keyboard.press("Home");
    await page.keyboard.press("End");
    await separator(page, EDITOR).focus();
    await page.keyboard.press("End");
    const preview = page.locator(".step-preview");
    await expect.poll(async () => height(preview)).toBeGreaterThanOrEqual(PREVIEW_MIN - 1);
    const editor = page.locator(".spine-body__editor");
    expect(await height(editor)).toBeGreaterThanOrEqual(EDITOR_MIN - 1);
  });

  test("1024x800 with the Output open and nothing stored: the editor default sits inside its range and a key never moves it against the arrow", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 1024, height: 800 });
    await selectRow(page, 0);
    await page.locator(".live-output__toggle").click();
    const handle = separator(page, EDITOR);
    await expect.poll(async () => ariaNow(handle)).toBeGreaterThan(0);
    const now = await ariaNow(handle);
    expect(now).toBeLessThanOrEqual(Number(await handle.getAttribute("aria-valuemax")));
    // The unsized default keeps the editor's first row in view (HEL-1685), so the preview may sit under its 133px
    // minimum here (down to its title row, HEL-1704) until the user sizes the editor.
    expect(await height(page.locator(".step-preview"))).toBeGreaterThanOrEqual(
      PREVIEW_TITLE_ROW - 1,
    );
    await handle.focus();
    await page.keyboard.press("ArrowDown");
    expect(await ariaNow(handle)).toBeGreaterThanOrEqual(now);
  });

  test("the preview's title row matches the constant the editor range reserves", async ({
    page,
  }) => {
    await openPipeline(page, pipelineId, { width: 900, height: 800 });
    await selectRow(page, 0);
    const minHeight = await page
      .locator(".step-preview")
      .evaluate((el) => parseFloat(getComputedStyle(el).minHeight));
    console.log(`[HEL-2033] preview title row (disclosure min-height) = ${minHeight}px`);
    expect(Math.abs(minHeight - PREVIEW_TITLE_ROW)).toBeLessThanOrEqual(2);
  });
});
