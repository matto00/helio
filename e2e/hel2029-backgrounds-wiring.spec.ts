import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { CONTRACT_RATIO } from "../frontend/src/theme/contrastFloor";
import { evidencePath } from "./support/evidencePath";
import {
  contrast,
  loginFor,
  meanColor,
  openBoard,
  parseCssColor,
  seedBoard,
  type Rgb,
} from "./support/hel2029-backgrounds";
import { withChart } from "./support/hel1306-chart-reference-lines";

// HEL-2029 task 4.1a -- the readability WIRING, measured on rendered output. A light-theme gradient that is NOT strong
// (`#9ca3af -> #a1a1aa`: stops differ by about 1.04:1, body text 9.8:1) leaves muted text at 3.74:1 and the `success` tone
// at 3.72:1 on the unadapted theme tokens, so the 4.5:1 floor holds ONLY when the adapted colours reach the rendered
// panel. Phone width included: the phone stack renders outside `.panel-grid` (its own selector branch in
// App.dashboardCanvas.css). Mutations (recorded in the change's mutations.md): dropping the carrier rule, dropping its
// phone-stack branch, dropping the chart host argument, or reading the chart tones from the root each turns this red.

test.setTimeout(120_000);

const SOFT_GRADIENT = {
  background: "transparent",
  gridBackground: "transparent",
  canvas: { kind: "gradient", stops: ["#9ca3af", "#a1a1aa"], direction: "to-bottom" },
};

for (const width of [1280, 390]) {
  test(`light unscrimmed gradient at ${width}px: table meta text and a success reference-line label read at 4.5:1`, async ({
    page,
    request,
  }) => {
    await loginFor(page, request, `wiring-${width}`);
    const board = await seedBoard(request, SOFT_GRADIENT, `wiring-${width}`);
    await openBoard(page, "light", width, board.dashboardId);

    const shell = page.locator(".app-shell");
    await expect(shell).toHaveAttribute("data-dashboard-canvas", "gradient");
    await expect(shell).not.toHaveAttribute("data-dashboard-scrim", /.*/);
    await expect(shell).toHaveAttribute("data-dashboard-adapted", "");

    // Table meta text: the header cell's muted colour against the pixels around it (the opaque header tint included).
    const th = page.locator(".ui-data-grid__table thead th").first();
    await th.scrollIntoViewIfNeeded();
    const thBox = (await th.boundingBox())!;
    const metaColor = parseCssColor(await th.evaluate((el) => getComputedStyle(el).color));
    const metaPatch: Rgb = await meanColor(page, {
      x: thBox.x + 1,
      y: thBox.y + 1,
      width: 3,
      height: 3,
    });
    const metaRatio = contrast(metaColor, metaPatch);

    // The carrier itself: the header's muted colour IS the adapted value the host emits. The header's pixel ratio alone is red
    // by only 0.007 at 390 px with the phone branch broken (the opaque header tint lightens its patch), so this equality
    // goes red on its own when the carrier does not reach the card.
    const adaptedMuted = parseCssColor(
      await shell.evaluate((el) => {
        const probe = document.createElement("span");
        probe.style.color = "var(--dashboard-text-muted)";
        el.appendChild(probe);
        const resolved = getComputedStyle(probe).color;
        probe.remove();
        return resolved;
      }),
    );

    // Chart reference line label: the tone ECharts is given, against the chart card's own backdrop.
    const chartCard = page.locator(".panel-grid-card", { has: page.locator("canvas") }).first();
    const tone = await withChart(chartCard, (chart) => {
      const series = chart.getOption().series ?? [];
      const carrier = series.find((s) => s.markLine?.data?.length);
      const line = carrier?.markLine?.data?.[0] as
        | { lineStyle?: { color?: string }; label?: { color?: string } }
        | undefined;
      return line?.label?.color ?? line?.lineStyle?.color ?? null;
    });
    expect(tone, "the chart's reference line tone").not.toBeNull();
    await chartCard.scrollIntoViewIfNeeded();
    const chartBox = (await chartCard.boundingBox())!;
    const chartPatch = await meanColor(page, {
      x: Math.min(chartBox.x + chartBox.width - 14, page.viewportSize()!.width - 12),
      y: Math.min(chartBox.y + chartBox.height - 14, page.viewportSize()!.height - 12),
      width: 6,
      height: 6,
    });
    const toneRatio = contrast(parseCssColor(tone as string), chartPatch);

    const result = {
      width,
      metaColor,
      metaPatch,
      metaRatio,
      adaptedMuted,
      tone,
      chartPatch,
      toneRatio,
    };
    console.log(`HEL2029-WIRING ${JSON.stringify(result)}`);
    writeFileSync(
      evidencePath("HEL-2029", `wiring-${width}.json`),
      JSON.stringify(result, null, 2),
    );
    await page.screenshot({ path: evidencePath("HEL-2029", `wiring-${width}.png`) });
    expect(metaColor, "the header's muted colour is the adapted carrier value").toEqual(
      adaptedMuted,
    );
    expect(metaRatio, "table meta text").toBeGreaterThanOrEqual(CONTRACT_RATIO);
    expect(toneRatio, "success reference-line label").toBeGreaterThanOrEqual(CONTRACT_RATIO);
  });
}
