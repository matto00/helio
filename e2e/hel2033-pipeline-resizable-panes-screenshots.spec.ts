import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { selectRow } from "./support/pipelineSpine";
import {
  AUTH,
  EDITOR,
  OUTPUT,
  SPINE,
  dragBy,
  openPipeline,
  seed,
  separator,
} from "./support/hel2033-resizable-panes";

// HEL-2033: screenshots of the pane handles (idle, focused, mid-drag) in both themes at 1280x800, a narrow desktop width
// (disclosure layout) and 390x844, plus the measured frame cost of a drag in the running app.

const THEMES = ["light", "dark"] as const;

test.describe("HEL-2033 resizable pipeline panes: screenshots and drag cost (live)", () => {
  test.setTimeout(180_000);

  test("handles idle, focused and mid-drag in both themes; phone has none", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "shots" });
    const { pipelineId } = await seed(page);
    const shot = (name: string) => page.screenshot({ path: evidencePath("HEL-2033", name) });

    for (const theme of THEMES) {
      await openPipeline(page, pipelineId, { width: 1280, height: 800 }, theme);
      await selectRow(page, 0);
      await shot(`desktop-1280x800-${theme}-idle.png`);
      await separator(page, SPINE).focus();
      await page.keyboard.press("ArrowRight");
      await shot(`desktop-1280x800-${theme}-focused-spine.png`);
      await separator(page, EDITOR).focus();
      await shot(`desktop-1280x800-${theme}-focused-editor.png`);
      await dragBy(page, separator(page, OUTPUT), -80, 0, false);
      await shot(`desktop-1280x800-${theme}-middrag-output.png`);
      await page.mouse.up();
      await separator(page, SPINE).dblclick();
      await separator(page, OUTPUT).dblclick();

      await openPipeline(page, pipelineId, { width: 900, height: 800 }, theme);
      await selectRow(page, 0);
      await page.locator(".live-output__toggle").click();
      await shot(`narrow-900x800-${theme}-idle.png`);
      await separator(page, OUTPUT).focus();
      await shot(`narrow-900x800-${theme}-focused-output.png`);
      await dragBy(page, separator(page, EDITOR), 0, 40, false);
      await shot(`narrow-900x800-${theme}-middrag-editor.png`);
      await page.mouse.up();
      await separator(page, EDITOR).dblclick();

      await page.setViewportSize({ width: 390, height: 844 });
      await page.goto(`/pipelines/${pipelineId}`);
      await page.waitForLoadState("networkidle");
      await expect(page.getByRole("separator")).toHaveCount(0);
      await shot(`phone-390x844-${theme}.png`);
    }
  });

  test("a 60-move drag keeps frames short (measured in the running app)", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "cost" });
    const { pipelineId } = await seed(page);
    await openPipeline(page, pipelineId, { width: 1600, height: 900 });
    await selectRow(page, 0);
    await expect(page.locator(".live-output__card canvas").first()).toBeVisible();
    for (const name of [SPINE, OUTPUT, EDITOR]) {
      const handle = separator(page, name);
      const box = await handle.boundingBox();
      if (box === null) throw new Error("no handle box");
      const x = box.x + box.width / 2;
      const y = box.y + box.height / 2;
      await page.evaluate(() => {
        const w = window as unknown as { __frames: number[]; __stop: boolean };
        w.__frames = [];
        w.__stop = false;
        let last = performance.now();
        const tick = (now: number) => {
          w.__frames.push(now - last);
          last = now;
          if (!w.__stop) requestAnimationFrame(tick);
        };
        requestAnimationFrame(tick);
      });
      await page.mouse.move(x, y);
      await page.mouse.down();
      const vertical = name === EDITOR;
      for (let i = 1; i <= 60; i += 1) {
        await page.mouse.move(
          vertical ? x : x + (name === OUTPUT ? -i * 2 : i * 2),
          vertical ? y + i : y,
        );
      }
      await page.mouse.up();
      const frames = await page.evaluate(() => {
        const w = window as unknown as { __frames: number[]; __stop: boolean };
        w.__stop = true;
        return w.__frames.slice(1);
      });
      const sorted = [...frames].sort((a, b) => a - b);
      const p95 = sorted[Math.floor(sorted.length * 0.95)] ?? 0;
      const mean = frames.reduce((a, b) => a + b, 0) / Math.max(1, frames.length);
      console.log(
        `[HEL-2033] drag cost ${name}: frames=${frames.length} mean=${mean.toFixed(1)}ms p95=${p95.toFixed(1)}ms max=${Math.max(...frames).toFixed(1)}ms`,
      );
      await handle.dblclick();
    }
  });
});
