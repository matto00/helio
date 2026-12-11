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
  type Appearance,
} from "./support/hel2029-backgrounds";

// HEL-2029 task 5.2 -- the table's sticky header (muted text over the translucent `--canvas-header-bg` tint and blur on a
// gradient; over the scrim on a strong or scrimmed canvas) reads at CONTRACT_RATIO (4.5:1) at the top AND the bottom of its
// box, measured from rendered pixels, for a soft gradient, a strong gradient and a scrimmed flat preset, in both themes.

test.setTimeout(120_000);

const CASES: { name: string; theme: "light" | "dark"; appearance: Appearance }[] = [
  ...(["light", "dark"] as const).flatMap((theme) => [
    {
      name: "soft-gradient",
      theme,
      appearance: {
        background: "transparent",
        gridBackground: "transparent",
        canvas: {
          kind: "gradient",
          stops: theme === "light" ? ["#fde8d8", "#f7d9e6"] : ["#232a45", "#3a2a4a"],
          direction: "to-bottom",
        },
      },
    },
    {
      name: "strong-gradient",
      theme,
      appearance: {
        background: "transparent",
        gridBackground: "transparent",
        canvas: {
          kind: "gradient",
          stops: theme === "light" ? ["#232a45", "#3a2a4a"] : ["#fde8d8", "#f7d9e6"],
          direction: "to-bottom",
        },
      },
    },
    {
      name: "scrimmed-flat",
      theme,
      appearance:
        theme === "light"
          ? { background: "#20232f", gridBackground: "#263040" }
          : { background: "#e7e2d8", gridBackground: "#f2eee5" },
    },
  ]),
];

for (const c of CASES) {
  test(`table header text reads at 4.5:1 top and bottom: ${c.name} ${c.theme}`, async ({
    page,
    request,
  }) => {
    await loginFor(page, request, `header-${c.name}-${c.theme}`);
    const board = await seedBoard(request, c.appearance, `header-${c.name}-${c.theme}`);
    await openBoard(page, c.theme, 1280, board.dashboardId);
    const th = page.locator(".ui-data-grid__table thead th").first();
    await th.scrollIntoViewIfNeeded();
    const box = (await th.boundingBox())!;
    const color = parseCssColor(await th.evaluate((el) => getComputedStyle(el).color));
    const top = await meanColor(page, { x: box.x + 1, y: box.y + 1, width: 3, height: 3 });
    const bottom = await meanColor(page, {
      x: box.x + 1,
      y: box.y + box.height - 4,
      width: 3,
      height: 3,
    });
    const result = {
      case: c.name,
      theme: c.theme,
      color,
      top,
      bottom,
      topRatio: contrast(color, top),
      bottomRatio: contrast(color, bottom),
    };
    console.log(`HEL2029-HEADER ${JSON.stringify(result)}`);
    writeFileSync(
      evidencePath("HEL-2029", `header-${c.name}-${c.theme}.json`),
      JSON.stringify(result, null, 2),
    );
    expect(result.topRatio, "header top").toBeGreaterThanOrEqual(CONTRACT_RATIO);
    expect(result.bottomRatio, "header bottom").toBeGreaterThanOrEqual(CONTRACT_RATIO);
  });
}
