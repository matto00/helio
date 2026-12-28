import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  THEMES,
  box,
  log,
  near,
  verticalGap,
  seedDatasetSource,
  setTheme,
  shot,
} from "./support/hel2034-spacing";

// HEL-2034 examples 2 and 5: buttons in one group share one control height and one gap, and the SQL form's action
// row reaches both edges of the form's fields. Computed boxes are measured in the real app.
const CONTROL_MD = 32;
const GAP = 8;

async function openAddSource(page: Page): Promise<void> {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
}

test.describe("HEL-2034 button groups", () => {
  test("dataset schema Save and the Rows toolbar are one height with one gap", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "groups", isolate: true });
    const sourceId = await seedDatasetSource(page);
    for (const [theme, width] of THEMES.flatMap((t) => [1280, 390].map((w) => [t, w] as const))) {
      await page.setViewportSize({ width, height: 900 });
      await page.goto("/sources");
      await setTheme(page, theme);
      await page.goto(`/sources/${sourceId}`);
      await expect(page.getByRole("button", { name: "Save schema" })).toBeVisible();
      await expect(page.getByRole("button", { name: "Next", exact: true })).toBeVisible();
      const names = ["Save schema", "Add row", "Refresh", "Prev", "Next"];
      const boxes = new Map<string, Awaited<ReturnType<typeof box>>>();
      for (const n of names) {
        boxes.set(n, await box(page.getByRole("button", { name: n, exact: true })));
      }
      const label = await box(page.getByText("Page 1", { exact: true }));
      log(`${theme}|group boxes`, Object.fromEntries(boxes));
      for (const n of names) near(boxes.get(n)!.height, CONTROL_MD, `${theme} ${n} height`);
      const add = boxes.get("Add row")!;
      const refresh = boxes.get("Refresh")!;
      const prev = boxes.get("Prev")!;
      const next = boxes.get("Next")!;
      const gaps = [refresh.left - add.right, label.left - prev.right, next.left - label.right];
      log(`${theme}|toolbar gaps (add-refresh, prev-label, label-next)`, gaps);
      for (const g of gaps) near(g, GAP, `${theme} toolbar gap`);
      // The "Page N" label's line box is centred on the buttons.
      near(
        (label.top + label.bottom) / 2,
        (prev.top + prev.bottom) / 2,
        `${theme} page label vertical centre`,
      );
      // The Save row clears the Rows section's top rule by the panel's section gap (--space-3).
      const sectionGap = await verticalGap(
        page,
        ".source-detail-panel__schema-edit",
        ".source-detail-panel__rows",
      );
      log(`${theme}|schema section to rows section`, sectionGap);
      near(sectionGap, 12, `${theme} Schema section to Rows section gap`);
      await shot(page, `2-schema-${width}-${theme}`);
    }
  });

  test("SQL form: three buttons at one height, row aligned to the fields' edges", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "sqlrow", isolate: true });
    // At 390px the row wraps (SqlTab.css, max-width 430px): Create drops to a second line but must stay at the
    // trailing edge, like every other add-source footer.
    for (const [theme, width] of THEMES.flatMap((t) => [1280, 390].map((w) => [t, w] as const))) {
      await page.setViewportSize({ width, height: 900 });
      await page.goto("/sources");
      await setTheme(page, theme);
      await openAddSource(page);
      await page.getByRole("radio", { name: "SQL Database", exact: true }).click();
      await expect(page.locator("#sql-host")).toBeVisible();
      const geometry = await page.evaluate(() => {
        const field = document.querySelector("#sql-host")?.closest(".add-source-modal__field");
        const buttons = Array.from(
          document.querySelectorAll(".sql-tab .add-source-modal__actions button"),
        ).map((b) => {
          const r = b.getBoundingClientRect();
          return { name: b.textContent ?? "", left: r.left, right: r.right, height: r.height };
        });
        const f = field?.getBoundingClientRect();
        return { fieldLeft: f?.left ?? Number.NaN, fieldRight: f?.right ?? Number.NaN, buttons };
      });
      const tag = `${theme} ${width}`;
      log(`${tag}|sql row`, geometry);
      expect(geometry.buttons.map((b) => b.name)).toEqual([
        "Infer schema",
        "Test connection",
        "Create source",
      ]);
      for (const b of geometry.buttons) near(b.height, CONTROL_MD, `${tag} ${b.name} height`);
      near(geometry.buttons[0].left, geometry.fieldLeft, `${tag} first button to fields' left`);
      near(geometry.buttons[2].right, geometry.fieldRight, `${tag} Create to fields' right`);
      const [infer, test_, create] = geometry.buttons;
      near(test_.left - infer.right, GAP, `${tag} Infer to Test gap`);
      // On the wide row Create shares the line with Test; at 390px it wraps below, so there is no horizontal gap.
      if (width === 1280) {
        expect
          .soft(create.left - test_.right, `${tag} Test to Create gap`)
          .toBeGreaterThanOrEqual(GAP);
      }
      // The Infer / Test / Create row sits below the fold of the modal; scroll it into view so the shot shows it.
      await page.locator(".sql-tab .add-source-modal__actions").scrollIntoViewIfNeeded();
      await shot(page, width === 1280 ? `5-sql-actions-${theme}` : `5-sql-actions-phone-${theme}`);
      await page.keyboard.press("Escape");
    }
  });
});
