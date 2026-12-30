import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { waitForChartCanvas } from "./support/chartReady";
import { maybeThrottleCpu } from "./support/cpuThrottle";
import { evidencePath } from "./support/evidencePath";
import { AUTH, TICKET } from "./support/hel1573-motion-grid-chart";
import { clearLog, log, RECORDER } from "./support/motionRecorder";
import { seedWorld, setMotion } from "./support/motionPrimitivesSeed";
import { waitForPanelGrid } from "./support/panelGridReady";

// HEL-1573 -- the panel-grid vendor overrides (C2, HEL-1032), a real drag and resize, and the chart entrance (C1,
// HEL-1034), all in a real browser. Split from the hel1573-motion-primitives-*.spec.ts parts, which hold the per-mode matrix.

test.describe.configure({ mode: "parallel" });
test.use({ video: "on", viewport: { width: 1900, height: 1000 } });

test.describe("HEL-1573 panel grid vendor overrides (C2) and chart entrance (C1)", () => {
  test("grid: dragging / resizing / placeholder-resizing keep transition none, and our timing wins in either stylesheet order", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await page.addInitScript(RECORDER);
    await registerAndLogin(page, request, { ...AUTH, label: "c2", isolate: true });
    await setMotion(request, "full");
    await seedWorld(request, "M-c2");
    await page.goto("/dashboards");
    await waitForPanelGrid(page, 3);
    await page.waitForTimeout(800);

    const read = () =>
      page.evaluate(() => {
        const grid = document.querySelector(".panel-grid") as HTMLElement;
        const item = grid.querySelector(":scope > .react-grid-item") as HTMLElement;
        const timing = (el: Element) => {
          const s = getComputedStyle(el);
          return {
            property: s.transitionProperty,
            duration: s.transitionDuration,
            easing: s.transitionTimingFunction,
          };
        };
        const withClass = (el: HTMLElement, ...names: string[]) => {
          el.classList.add(...names);
          const result = timing(el);
          el.classList.remove(...names);
          return result;
        };
        const placeholder = document.createElement("div");
        placeholder.className = "react-grid-item react-grid-placeholder cssTransforms";
        grid.appendChild(placeholder);
        const out = {
          container: timing(grid),
          item: timing(item),
          dragging: withClass(item, "react-draggable-dragging"),
          resizing: withClass(item, "resizing"),
          placeholder: timing(placeholder),
          placeholderResizing: withClass(placeholder, "placeholder-resizing"),
        };
        placeholder.remove();
        return out;
      });

    const check = (t: Awaited<ReturnType<typeof read>>) => {
      const curve = "cubic-bezier(0.3, 0.9, 0.4, 1)";
      expect(t.container).toMatchObject({ property: "height", duration: "0.28s", easing: curve });
      expect(t.item).toMatchObject({
        property: "transform, width, height",
        easing: `${curve}, ${curve}, ${curve}`,
      });
      expect(t.item.duration).toBe("0.28s, 0.28s, 0.28s");
      // The placeholder sets only the duration and the curve (longhands), so the vendor 100ms cannot survive.
      expect(t.placeholder.duration).toBe("0.28s");
      expect(t.placeholder.easing).toContain(curve);
      for (const none of [t.dragging, t.resizing, t.placeholderResizing]) {
        expect(none.property).toBe("none");
        expect(none.duration).toBe("0s");
      }
    };

    check(await read());
    // Same page, vendor stylesheet moved AFTER ours: the result must not depend on stylesheet order.
    const moved = await page.evaluate(() => {
      const styles = [
        ...document.querySelectorAll("style[data-vite-dev-id], link[rel=stylesheet]"),
      ];
      const vendor = styles.find((s) =>
        (s.getAttribute("data-vite-dev-id") ?? s.getAttribute("href") ?? "").includes(
          "react-grid-layout/css/styles.css",
        ),
      );
      if (!vendor) return false;
      document.head.appendChild(vendor);
      return true;
    });
    expect(moved, "found the vendor react-grid-layout stylesheet").toBe(true);
    check(await read());
  });

  test("grid: a real drag and a real resize track the pointer with no transition, and the siblings then reflow at the move token", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await page.addInitScript(RECORDER);
    await registerAndLogin(page, request, { ...AUTH, label: "drag", isolate: true });
    await setMotion(request, "full");
    const world = await seedWorld(request, "M-drag");
    await page.goto(`/dashboards/${world.dashboardId}`);
    await waitForPanelGrid(page, 3);
    await page.waitForTimeout(1500);
    await page.getByRole("button", { name: "Edit layout" }).click();

    const items = page.locator(".panel-grid > .react-grid-item");
    const metric = items.filter({ hasText: "M-drag Metric" });
    const probe = (locator: typeof metric) =>
      locator.evaluate((el) => {
        const r = el.getBoundingClientRect();
        return {
          left: r.left,
          top: r.top,
          width: r.width,
          transition: getComputedStyle(el).transitionProperty,
          classes: el.className,
        };
      });

    // Drag by the handle: the item follows the pointer and carries transition: none while it is held.
    const start = await probe(metric);
    const handle = metric.locator(".panel-grid-card__handle");
    const hb = (await handle.boundingBox())!;
    const hx = hb.x + hb.width / 2;
    const hy = hb.y + hb.height / 2;
    await page.mouse.move(hx, hy);
    await page.mouse.down();
    await page.mouse.move(hx + 40, hy + 10, { steps: 4 });
    const samples: Array<{ dx: number; moved: number; transition: string }> = [];
    for (const dx of [120, 260, 420]) {
      await page.mouse.move(hx + dx, hy + 10, { steps: 6 });
      await page.waitForTimeout(60);
      const now = await probe(metric);
      samples.push({ dx, moved: now.left - start.left, transition: now.transition });
    }
    await clearLog(page);
    await page.screenshot({ path: evidencePath(TICKET, "grid-drag-held.png") });
    await page.mouse.up();
    await page.waitForTimeout(700);
    const afterDrag = await log(page);
    for (const sample of samples) {
      expect(sample.transition, `dragging item has no transition at dx=${sample.dx}`).toBe("none");
      expect(
        Math.abs(sample.moved - sample.dx),
        `item tracks the pointer at dx=${sample.dx}`,
      ).toBeLessThan(30);
    }

    // Resize by the SE handle: the width follows the pointer with no transition, then the placeholder settles.
    const w0 = (await probe(metric)).width;
    const rh = (await metric.locator(".react-resizable-handle-se").boundingBox())!;
    const rx = rh.x + rh.width / 2;
    const ry = rh.y + rh.height / 2;
    await page.mouse.move(rx, ry);
    await page.mouse.down();
    await page.mouse.move(rx + 60, ry, { steps: 4 });
    const resizeSamples: Array<{ dx: number; grew: number; transition: string }> = [];
    for (const dx of [150, 300]) {
      await page.mouse.move(rx + dx, ry, { steps: 6 });
      await page.waitForTimeout(60);
      const now = await probe(metric);
      resizeSamples.push({ dx, grew: now.width - w0, transition: now.transition });
    }
    await page.screenshot({ path: evidencePath(TICKET, "grid-resize-held.png") });
    await clearLog(page);
    await page.mouse.up();
    await page.waitForTimeout(700);
    const afterResize = await log(page);
    for (const sample of resizeSamples) {
      expect(sample.transition, `resizing item has no transition at dx=${sample.dx}`).toBe("none");
      expect(
        Math.abs(sample.grew - sample.dx),
        `width tracks the pointer at dx=${sample.dx}`,
      ).toBeLessThan(40);
    }

    // On release the reflow of the other items uses the move token, not 180ms / 200ms.
    const reflow = [...afterDrag, ...afterResize].filter(
      (r) => r.target.includes("react-grid-item") && r.name === "transform",
    );
    writeFileSync(
      evidencePath(TICKET, "grid-drag-resize.json"),
      JSON.stringify(
        { samples, resizeSamples, reflowDurationsMs: reflow.map((r) => r.duration) },
        null,
        2,
      ),
    );
    expect(
      reflow.length,
      "released items settle with a transform transition",
    ).toBeGreaterThanOrEqual(1);
    expect(new Set(reflow.map((r) => Math.round(r.duration)))).toEqual(new Set([280]));
    await page.screenshot({ path: evidencePath(TICKET, "grid-after-release.png") });
  });

  test("shrinking a mounted panel after load keeps every chart canvas and table inside its card (Crossfade sizing, C3)", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "fit", isolate: true });
    await setMotion(request, "full");
    const world = await seedWorld(request, "M-fit");
    await maybeThrottleCpu(page);
    await page.goto(`/dashboards/${world.dashboardId}`);
    await waitForPanelGrid(page, 3);
    await waitForChartCanvas(page);
    await page.waitForTimeout(1200);

    const overflow = () =>
      page.evaluate(() => {
        const bad: string[] = [];
        for (const card of document.querySelectorAll(".panel-grid-card")) {
          const edge = card.getBoundingClientRect().right;
          const title = card.querySelector(".panel-grid-card__title")?.textContent ?? "?";
          for (const el of card.querySelectorAll(".chart-panel__canvas canvas, .panel-content")) {
            const right = el.getBoundingClientRect().right;
            if (right > edge + 1)
              bad.push(`${title}: ${el.tagName.toLowerCase()} right ${right} > card ${edge}`);
          }
        }
        return bad;
      });

    // Wider viewport (the lg columns grow, so the cards grow) and back: the mounted canvas must follow the card down.
    expect(await overflow()).toEqual([]);
    await page.setViewportSize({ width: 2500, height: 1000 });
    await page.waitForTimeout(1500);
    await page.setViewportSize({ width: 1900, height: 1000 });
    await page.waitForTimeout(2000);
    const bad = await overflow();
    await page.screenshot({ path: evidencePath(TICKET, "panel-fit-after-shrink.png") });
    expect(bad, "nothing overflows its card after a shrink").toEqual([]);
  });
});
