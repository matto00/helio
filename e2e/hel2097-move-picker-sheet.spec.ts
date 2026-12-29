import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  atRest,
  AUTH,
  moveSheet,
  openTablePicker,
  seedTable,
  swipeDown,
  tableOpener,
  TABLES,
  type TableKind,
} from "./support/hel2097MovePicker";
import { setMotion } from "./support/motionPrimitivesSeed";
import { cells } from "./support/nightly";
import { saved } from "./support/resourceFolders";

// HEL-2097 -- at 390 px the shared Move to picker is a bottom sheet titled "Move <item> to" on every surface that can
// open it at that width (D0: the three overview tables; the dashboards list and the side lists are desktop-only).
// Measurements are logged as `M|...`.
test.describe.configure({ mode: "parallel", timeout: 90_000 });
test.use({
  viewport: { width: 390, height: 844 },
  isMobile: true,
  hasTouch: true,
  deviceScaleFactor: 2,
});

const LONG = "Spare source with a very long descriptive name that must wrap inside the sheet title";

async function start(
  page: Page,
  request: Parameters<typeof registerAndLogin>[1],
  kind: TableKind,
  moving: string,
  label: string,
  theme = "light",
) {
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await registerAndLogin(page, request, { ...AUTH, label, isolate: true });
  await seedTable(page, kind, moving);
  await page.goto(`/${kind}`);
  await expect(page.locator("main").getByRole("rowgroup", { name: "Folder Raw" })).toBeVisible();
}

// Geometry and focus only, no colour: one theme.
// sweep: the other theme runs nightly
for (const theme of cells(["light"], ["dark"])) {
  for (const { kind, moving: base } of TABLES) {
    const moving = kind === "sources" ? LONG : base;
    test(
      `${kind}: the picker is a sheet that names the item, ${theme}`,
      { tag: "@nightly" },
      async ({ page, request }) => {
        await start(page, request, kind, moving, `sheet-${kind}-${theme}`, theme);
        // A phone user reaches the row's actions by scrolling the table sideways to its end; the seeded foldered tables
        // overflow at 390 px, so the read-back asserts the precondition instead of assuming it (HEL-2078).
        const scrolledTo = await tableOpener(page, kind, moving).evaluate((el) => {
          let node: HTMLElement | null = el.parentElement;
          while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
          if (!node) throw new Error("no overflow-x: auto ancestor");
          node.scrollLeft = node.scrollWidth;
          return node.scrollLeft;
        });
        expect(
          scrolledTo,
          "the table was scrolled sideways before opening the picker",
        ).toBeGreaterThan(0);
        await openTablePicker(page, kind, moving);
        const sheet = moveSheet(page, moving);
        await atRest(sheet);
        await expect(sheet.getByRole("heading", { name: `Move ${moving} to` })).toBeVisible();
        const group = sheet.getByRole("group", { name: `Move ${moving} to folder` });
        await expect(group.getByRole("button", { name: "Raw", exact: true })).toBeFocused();
        const m = await sheet.evaluate((dlg) => {
          const r = dlg.getBoundingClientRect();
          const title = dlg.querySelector(".ui-modal__title")!.getBoundingClientRect();
          const probe = document.createElement("div");
          probe.style.cssText = "position:absolute;padding:var(--space-2)";
          document.body.appendChild(probe);
          const token = parseFloat(getComputedStyle(probe).paddingTop);
          probe.remove();
          const g = dlg.querySelector<HTMLElement>("[role=group]")!;
          const gcs = getComputedStyle(g);
          // The group's scroller: its nearest computed `overflow-x: auto` ancestor (`.ui-modal__body` in the sheet).
          let scrollerEl: HTMLElement | null = g.parentElement;
          while (scrollerEl && getComputedStyle(scrollerEl).overflowX !== "auto") {
            scrollerEl = scrollerEl.parentElement;
          }
          if (!scrollerEl) throw new Error("no overflow-x: auto ancestor");
          const sr = scrollerEl.getBoundingClientRect();
          const buttons = [...g.querySelectorAll("button")].map((b) => {
            const br = b.getBoundingClientRect();
            return {
              name: (b.textContent ?? "").trim(),
              w: br.width,
              h: br.height,
              left: br.left,
              right: br.right,
              after: getComputedStyle(b, "::after").content,
            };
          });
          return {
            rect: { top: r.top, bottom: r.bottom, left: r.left, right: r.right, h: r.height },
            titleRight: title.right,
            overflowX: dlg.scrollWidth - dlg.clientWidth,
            token,
            gap: [gcs.rowGap, gcs.columnGap],
            group: g.getBoundingClientRect().width,
            scroller: { left: sr.left, right: sr.right },
            buttons,
          };
        });
        console.log(`M|${theme}|${kind}|${JSON.stringify(m)}`);
        expect(m.rect.left).toBeGreaterThanOrEqual(0);
        expect(m.rect.right).toBeLessThanOrEqual(390.5);
        expect(m.rect.h, "content-height sheet is shorter than the viewport").toBeLessThan(
          844 - 16,
        );
        expect(Math.abs(m.rect.bottom - 844)).toBeLessThanOrEqual(1);
        expect(m.titleRight).toBeLessThanOrEqual(m.rect.right + 0.5);
        expect(m.overflowX).toBeLessThanOrEqual(0);
        expect(m.buttons.map((b) => b.name)).toEqual([
          "Raw",
          "Finance",
          "Q1",
          "Archive",
          "Unfiled",
          "Cancel",
        ]);
        for (const b of m.buttons) {
          expect(b.h, `${b.name} height`).toBeGreaterThanOrEqual(43.5);
          expect(b.w, `${b.name} full width`).toBeGreaterThanOrEqual(m.group - 1);
          expect(b.w, `${b.name} width`).toBeGreaterThanOrEqual(43.5);
          expect(b.left, `${b.name} inside`).toBeGreaterThanOrEqual(0);
          expect(b.right, `${b.name} inside`).toBeLessThanOrEqual(390.5);
          expect(b.left, `${b.name} left edge inside the scroller`).toBeGreaterThanOrEqual(
            m.scroller.left - 0.5,
          );
          expect(b.right, `${b.name} right edge inside the scroller`).toBeLessThanOrEqual(
            m.scroller.right + 0.5,
          );
          // D5a: no compact hit expander inside the sheet.
          expect(["none", "normal"], `${b.name} ::after`).toContain(b.after);
        }
        // D5a: the sheet's own gap token, not the compact tiling gap.
        expect(m.gap).toEqual([`${m.token}px`, `${m.token}px`]);
        await page.screenshot({
          path: evidencePath("HEL-2097", `after-sheet-${kind}-${theme}-390.png`),
        });
      },
    );
  }
}

for (const { kind, moving } of TABLES) {
  test(`${kind}: a pick files the item and focus lands on its opener in the new folder`, async ({
    page,
    request,
  }) => {
    await start(page, request, kind, moving, `pick-${kind}`);
    await openTablePicker(page, kind, moving);
    const sheet = moveSheet(page, moving);
    await saved(page, "PUT", "/folder", () =>
      sheet.getByRole("button", { name: "Finance", exact: true }).click(),
    );
    await expect(sheet).toHaveCount(0);
    const finance = page.locator("main").getByRole("rowgroup", { name: "Folder Finance" });
    await expect(finance.getByText(moving)).toBeVisible();
    await expect(
      kind === "connectors"
        ? finance.getByRole("button", { name: `${moving} actions` })
        : finance.getByRole("button", { name: `Move ${moving}`, exact: true }),
    ).toBeFocused();
  });
}

test("sources: a pick into a collapsed folder focuses that folder's header toggle", async ({
  page,
  request,
}) => {
  await start(page, request, "sources", "Spare source", "pick-collapsed");
  const main = page.locator("main");
  const toggle = main
    .getByRole("rowgroup", { name: "Folder Archive" })
    .getByRole("button", { name: /^Archive \d+$/ });
  await toggle.click();
  await expect(toggle).toHaveAttribute("aria-expanded", "false");
  await openTablePicker(page, "sources", "Spare source");
  await moveSheet(page, "Spare source")
    .getByRole("button", { name: "Archive", exact: true })
    .click();
  await expect(moveSheet(page, "Spare source")).toHaveCount(0);
  await expect(toggle).toBeFocused();
});

test("pipelines: a failed move returns focus to the opener and shows the error", async ({
  page,
  request,
}) => {
  await start(page, request, "pipelines", "Ops pipeline", "pick-failed");
  await page.route("**/api/pipelines/*/folder", (route) =>
    route.request().method() === "PUT"
      ? route.fulfill({ status: 500, contentType: "application/json", body: "{}" })
      : route.continue(),
  );
  await openTablePicker(page, "pipelines", "Ops pipeline");
  await moveSheet(page, "Ops pipeline")
    .getByRole("button", { name: "Finance", exact: true })
    .click();
  await expect(page.locator("main").getByText("Failed to move item.")).toBeVisible();
  await expect(tableOpener(page, "pipelines", "Ops pipeline")).toBeFocused();
});

// D0: the dashboards list and the sources and pipelines side lists render only above the phone shell width, so no
// picker can open from them at 390 px (the phone nav sheet renders none either).
test("the list surfaces that carry a picker are not rendered at 390 px", async ({
  page,
  request,
}) => {
  await start(page, request, "sources", "Spare source", "d0");
  for (const path of ["dashboards", "sources", "pipelines"]) {
    await page.goto(`/${path}`);
    await expect(page.locator("main")).toBeVisible();
    await expect(page.getByRole("region", { name: path, exact: true })).toHaveCount(0);
  }
});

const PATHS = ["escape", "escape-header", "cancel", "close", "backdrop", "swipe"] as const;

for (const motion of ["full", "off"] as const) {
  test(`connectors: every close path returns focus to the opener, motion ${motion}`, async ({
    page,
    request,
  }) => {
    const moving = "Github conn";
    await start(page, request, "connectors", moving, `close-${motion}`);
    await setMotion(page.request, motion);
    await page.reload();
    await expect(page.locator("html")).toHaveAttribute("data-motion", motion);
    // Under Off only the keyboard and button paths are asserted; the full set runs under the default motion.
    for (const path of motion === "full" ? PATHS : (["escape", "cancel"] as const)) {
      await openTablePicker(page, "connectors", moving);
      const sheet = moveSheet(page, moving);
      await atRest(sheet);
      const group = sheet.getByRole("group", { name: `Move ${moving} to folder` });
      await expect(group.getByRole("button", { name: "Raw", exact: true })).toBeFocused();
      if (path === "escape") await page.keyboard.press("Escape");
      else if (path === "escape-header") {
        await sheet.getByRole("button", { name: "Close" }).focus();
        await page.keyboard.press("Escape");
      } else if (path === "cancel") await group.getByRole("button", { name: "Cancel" }).click();
      else if (path === "close") await sheet.getByRole("button", { name: "Close" }).click();
      else if (path === "backdrop") await page.touchscreen.tap(195, 20);
      else await swipeDown(page, sheet.locator(".ui-modal__header"));
      await expect(sheet, `${path}: sheet closed`).toHaveCount(0);
      await expect(
        tableOpener(page, "connectors", moving),
        `${path}: focus on the opener`,
      ).toBeFocused();
    }
  });
}
