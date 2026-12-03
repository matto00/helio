import { expect, test } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { deleteExact } from "./support/remountBurstSeed";
import {
  measure,
  seed,
  titleOf,
  TOL,
  variants,
  type Variant,
} from "./support/hel1444-footnoted-chart-canvas";

// HEL-1444 -- a short (h=4) desktop chart card carrying footnotes, optionally with a viewer-control bar,
// keeps a usable canvas at every width, its value-axis labels never overprint, and its title is a native
// tooltip. Measured in the running app (layout geometry only reads in a browser), light + dark, 1440 + 1900.
// Red-first on unfixed main; the floors are the specs/ floors, never loosened.

// HEL-1444 cycle 2 -- D2 (the inline one-control bar) is keyed on the chart OUTPUT, not on rendered
// footnotes: a footnote-less chart inlines too, a non-chart panel keeps its stacked bar, and typing a
// filter that empties the result (which unmounts the footnotes) never moves the focused input.
test("HEL-1444 D2 is keyed on the chart output (footnote-less chart inlines, table stays stacked)", async ({
  page,
  request,
}) => {
  test.setTimeout(180_000);
  await registerAndLogin(page, request, {
    prefix: "hel1444k",
    label: "keyed",
    displayName: "HEL-1444 keyed",
    isolate: true,
  });
  const list: Variant[] = [
    { tag: "bare-one-w2", kind: "bare", ctl: "one", w: 2, h: 4, x: 0, y: 0 },
    { tag: "bare-text-w2", kind: "bare", ctl: "text", w: 2, h: 4, x: 2, y: 0 },
    { tag: "table-one-w2", kind: "table", ctl: "one", w: 2, h: 4, x: 4, y: 0 },
  ];
  const ids = await seed(request, list);
  try {
    await page.setViewportSize({ width: 1900, height: 1000 });
    await page.goto(`/dashboards/${ids.dashboard}`);
    for (const v of list) {
      await expect(
        page
          .locator(".react-grid-item", { hasText: titleOf(v) })
          .locator(".output-viewer-control-bar"),
      ).toBeVisible({ timeout: 25_000 });
    }
    await page.waitForTimeout(1_200);
    for (const v of list) {
      const card = page.locator(".react-grid-item", { hasText: titleOf(v) });
      const m = await measure(card);
      await card.screenshot({ path: evidencePath("HEL-1444", `keyed-${v.tag}.png`) });
      expect(m.footnotes.length, `${v.tag}: no footnote`).toBe(0);
      if (v.kind === "table") {
        expect
          .soft(m.label!.bottom, `${v.tag}: table label above input`)
          .toBeLessThanOrEqual(m.input!.top + TOL);
      } else {
        const mid = (m.label!.top + m.label!.bottom) / 2;
        expect
          .soft(mid, `${v.tag}: label on the input's row`)
          .toBeGreaterThanOrEqual(m.input!.top - TOL);
        expect
          .soft(mid, `${v.tag}: label on the input's row`)
          .toBeLessThanOrEqual(m.input!.bottom + TOL);
        expect
          .soft(m.label!.right, `${v.tag}: label left of input`)
          .toBeLessThanOrEqual(m.input!.left + TOL);
        expect.soft(m.labelClipped, `${v.tag}: label text is not truncated`).toBe(false);
      }
    }
  } finally {
    await deleteExact(request, `/api/dashboards/${ids.dashboard}`);
    await deleteExact(request, `/api/pipelines/${ids.pipeline}`);
    await deleteExact(request, `/api/data-sources/${ids.source}`);
    if (ids.extra) {
      await deleteExact(request, `/api/pipelines/${ids.extra.pipeline}`);
      await deleteExact(request, `/api/data-sources/${ids.extra.source}`);
    }
  }
});

for (const width of [1504, 1900]) {
  test(`HEL-1444 typing into a footnoted chart's text control never moves the input @${width}px`, async ({
    page,
    request,
  }) => {
    test.setTimeout(180_000);
    await registerAndLogin(page, request, {
      prefix: "hel1444t",
      label: `typing-${width}`,
      displayName: "HEL-1444 typing",
      isolate: true,
    });
    const v: Variant = { tag: "bar-text-w2", kind: "bar", ctl: "text", w: 2, h: 4, x: 0, y: 0 };
    const ids = await seed(request, [v]);
    try {
      await page.setViewportSize({ width, height: 1000 });
      await page.goto(`/dashboards/${ids.dashboard}`);
      const card = page.locator(".react-grid-item", { hasText: titleOf(v) });
      await expect(card.locator(".chart-panel__truncation-note")).toBeVisible({ timeout: 25_000 });
      await page.waitForTimeout(1_200);
      const input = card.getByRole("textbox", { name: "Region" });
      const box = async () => (await input.boundingBox())!;
      const before = await box();
      await input.click();
      await input.fill("zzzz"); // matches no region: the result is empty and the footnotes unmount
      await expect(card.locator(".chart-panel__truncation-note")).toHaveCount(0, {
        timeout: 15_000,
      });
      await page.waitForTimeout(500);
      const after = await box();
      await card.screenshot({ path: evidencePath("HEL-1444", `typing-${width}-empty.png`) });
      for (const k of ["x", "y", "width", "height"] as const) {
        expect
          .soft(after[k], `input ${k} unchanged after an empty result`)
          .toBeCloseTo(before[k], 0);
      }
    } finally {
      await deleteExact(request, `/api/dashboards/${ids.dashboard}`);
      await deleteExact(request, `/api/pipelines/${ids.pipeline}`);
      await deleteExact(request, `/api/data-sources/${ids.source}`);
    }
  });
}

// The phone stack is HEL-1438's: reported (screenshots) and asserted unchanged by canvas height only.
for (const theme of ["light", "dark"] as const) {
  test(`HEL-1444 phone stack at 375px is unchanged (${theme})`, async ({ page, request }) => {
    test.setTimeout(180_000);
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await registerAndLogin(page, request, {
      prefix: "hel1444p",
      label: theme,
      displayName: "HEL-1444 phone",
      isolate: true,
    });
    const list = variants().filter((v) => v.tag === "bar-one-w2");
    const ids = await seed(request, list);
    try {
      await page.setViewportSize({ width: 375, height: 800 });
      await page.goto(`/dashboards/${ids.dashboard}`);
      const stackCard = page.locator(".mobile-panel-stack__item", { hasText: titleOf(list[0]) });
      await expect(stackCard.locator(".chart-panel__truncation-note")).toBeVisible({
        timeout: 25_000,
      });
      await page.waitForTimeout(1_000);
      await page.mouse.move(0, 0);
      await stackCard.screenshot({ path: evidencePath("HEL-1444", `phone-375-${theme}.png`) });
      const canvas = await stackCard.locator(".chart-panel__canvas").boundingBox();
      expect(canvas!.height, "phone stack canvas keeps its 100px").toBe(100);
    } finally {
      await deleteExact(request, `/api/dashboards/${ids.dashboard}`);
      await deleteExact(request, `/api/pipelines/${ids.pipeline}`);
      await deleteExact(request, `/api/data-sources/${ids.source}`);
    }
  });
}
