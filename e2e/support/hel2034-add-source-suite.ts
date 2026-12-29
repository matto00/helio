import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./auth";
import { AUTH, box, log, near, setTheme, shot, type Theme } from "./hel2034-spacing";
import { registerSheetsOwner } from "./hel514Sheets";
import { cells } from "./nightly";

// HEL-2034 examples 4 and 6 and the folded-in HEL-2050: the add-source modal stacks fields with one vertical rhythm
// for every source type. FIELD_GAP is the form's `--space-4` (16px); LABEL_GAP the label-to-own-field `--space-2`
// (8px). Computed boxes are measured in the real app (jsdom has no layout). The suite is defined here and registered
// by one spec file per viewport (hel2034-add-source-spacing.desktop/.phone.spec.ts) so the CI sharder can place the
// two viewports on different legs.
const FIELD_GAP = 16;
const LABEL_GAP = 8;
const TYPES = [
  "REST API",
  "CSV File",
  "Manual",
  "SQL Database",
  "Text/Markdown",
  "PDF",
  "Image",
  "Google BigQuery",
] as const;
type SourceType = (typeof TYPES)[number];

export const VIEWPORTS = {
  desktop: { name: "desktop", width: 1280, height: 900 },
  phone: { name: "phone", width: 390, height: 844 },
} as const;
export type Viewport = (typeof VIEWPORTS)[keyof typeof VIEWPORTS];

const typeField = (page: Page): Locator =>
  page
    .locator(".add-source-modal__field")
    .filter({ has: page.getByRole("radiogroup", { name: "Source type" }) });
const nameField = (page: Page): Locator =>
  page
    .locator(".add-source-modal__field")
    .filter({ has: page.locator('input[aria-label="Source name"]') });

async function gapBetween(a: Locator, b: Locator): Promise<number> {
  return (await box(b)).top - (await box(a)).bottom;
}

/** Opens the add-source modal (retrying: the sources list re-rendering can detach the button mid-click). */
async function openModal(page: Page, theme: Theme): Promise<void> {
  await page.goto("/sources");
  await setTheme(page, theme);
  for (let attempt = 0; ; attempt += 1) {
    await page.goto("/sources");
    await page.waitForLoadState("networkidle");
    try {
      // The modal asks for the brand list when it opens and shows a shorter fallback until it answers; the extra tiles then
      // move everything below the picker, and a gap is read as two boxes one after the other. Measure only once the list is in.
      const listed = page.waitForResponse(
        (r) => new URL(r.url()).pathname === "/api/connector-brands",
        { timeout: 15_000 },
      );
      listed.catch(() => {}); // a failed click retries below; this promise is then abandoned
      await page
        .locator("#app-main-content")
        .getByRole("button", { name: "Add source" })
        .click({ timeout: 15_000 });
      await page.getByRole("dialog").waitFor({ timeout: 10_000 });
      const brands = (await (await listed).json()) as unknown[];
      await expect(
        page.getByRole("radiogroup", { name: "Source type" }).getByRole("radio"),
      ).toHaveCount(brands.length);
      return;
    } catch (error) {
      if (attempt >= 3) throw error;
    }
  }
}

async function selectType(page: Page, type: SourceType): Promise<void> {
  await page.getByRole("radio", { name: type, exact: true }).click();
  await expect(typeField(page)).toBeVisible();
}

async function openModalOfType(page: Page, theme: Theme, type: SourceType): Promise<void> {
  await openModal(page, theme);
  await selectType(page, type);
}

async function measureRhythm(page: Page, viewport: Viewport, theme: Theme, type: SourceType) {
  const tag = `${viewport.name} ${theme} ${type}`;
  // HEL-2181: the picker is mounted once above the name field (choose the source, then name it).
  const typeToName = await gapBetween(typeField(page), nameField(page));
  const nameToNext = await gapBetween(
    nameField(page),
    nameField(page).locator("xpath=following-sibling::*[1]"),
  );
  const nameLabelToInput = await gapBetween(
    nameField(page).locator("label"),
    nameField(page).locator("input"),
  );
  log(`${tag}|type->name, name->next, label->input`, [typeToName, nameToNext, nameLabelToInput]);
  near(typeToName, FIELD_GAP, `${tag} Source type field to Source name field`);
  near(nameToNext, FIELD_GAP, `${tag} Source name field to the form below`);
  near(nameLabelToInput, LABEL_GAP, `${tag} Source name label to its input`);
  if (type === "Text/Markdown" || type === "PDF" || type === "Image") {
    const method = page.locator(".add-source-modal__field").filter({ hasText: "Ingestion method" });
    near(
      await gapBetween(nameField(page), method),
      FIELD_GAP,
      `${tag} Ingestion method field to the Source name field`,
    );
  }
}

async function measureDatasetForm(page: Page, viewport: Viewport, theme: Theme): Promise<void> {
  const tag = `${viewport.name} ${theme}`;
  const hint = page.getByText("Declare the fields for your dataset.");
  near(await gapBetween(nameField(page), hint), FIELD_GAP, `${tag} name field to hint`);
  await page.getByRole("button", { name: "+ Add field" }).click();
  const actions = page.locator(".field-declaration-table__actions").first();
  const row = await page.evaluate(() => {
    const actionsEl = document.querySelector<HTMLElement>(".field-declaration-table__actions");
    const cell = actionsEl?.closest("td");
    const tr = cell?.closest("tr");
    const input = tr?.querySelector("input");
    if (!actionsEl || !cell || !tr || !input) return null;
    // The icon buttons' own box is what must sit on the row's centre; the cell must stay a table cell.
    const c = actionsEl.getBoundingClientRect();
    const r = tr.getBoundingClientRect();
    const i = input.getBoundingClientRect();
    return {
      display: getComputedStyle(cell).display,
      cellHeight: c.height,
      rowHeight: r.height,
      cellMid: (c.top + c.bottom) / 2,
      inputMid: (i.top + i.bottom) / 2,
    };
  });
  log(`${tag}|action cell`, row);
  expect(row, `${tag} action cell present`).not.toBeNull();
  expect.soft(row?.display, `${tag} action cell stays a table cell`).toBe("table-cell");
  near(row?.cellMid ?? Number.NaN, row?.inputMid ?? Number.NaN, `${tag} action cell centre`);
  await expect(actions).toBeVisible();
  const edge = await page.evaluate(() => {
    const field = document
      .querySelector('input[aria-label="Source name"]')
      ?.closest(".add-source-modal__field");
    const bar = document.querySelector(".add-source-modal__actions");
    return {
      fieldRight: field?.getBoundingClientRect().right ?? Number.NaN,
      barRight: bar?.getBoundingClientRect().right ?? Number.NaN,
    };
  });
  near(edge.barRight, edge.fieldRight, `${tag} action row right edge to fields' right edge`);
}

async function measureSqlTab(page: Page, viewport: Viewport, theme: Theme): Promise<void> {
  await expect(page.locator("#sql-verify-tls")).toBeAttached();
  const tag = `${viewport.name} ${theme}`;
  const field = (id: string) =>
    page.locator(".add-source-modal__field").filter({ has: page.locator(id) });
  const pairs: Array<[string, string]> = [
    ["#sql-host", "#sql-port"],
    ["#sql-port", "#sql-database"],
    ["#sql-database", "#sql-username"],
    ["#sql-username", "#sql-password"],
  ];
  for (const [a, b] of pairs) {
    near(await gapBetween(field(a), field(b)), FIELD_GAP, `${tag} ${a} to ${b}`);
  }
  const toggle = page.locator(".sql-tab .ui-toggle");
  const hint = page.locator("#sql-role-hint");
  const query = field("#sql-query");
  // Verify on (default): warning hidden, role note 8px under the toggle, a field gap above Query.
  near(await gapBetween(toggle, hint), 8, `${tag} toggle to role note (verify on)`);
  near(await gapBetween(hint, query), FIELD_GAP, `${tag} role note to Query field (verify on)`);
  // Verify off: warning 8px under the toggle, role note 8px under the warning.
  await page.locator("#sql-verify-tls").uncheck({ force: true });
  const warning = page.locator(".sql-tab .sql-tls-warning");
  await expect(warning).toBeVisible();
  near(await gapBetween(toggle, warning), 8, `${tag} toggle to warning`);
  near(await gapBetween(warning, hint), 8, `${tag} warning to role note`);
  near(await gapBetween(hint, query), FIELD_GAP, `${tag} role note to Query field (verify off)`);
  // The relation to the credentials fields survives the move.
  await expect(page.locator("#sql-username")).toHaveAttribute("aria-describedby", "sql-role-hint");
}

export function defineAddSourceSpacingSuite(viewport: Viewport): void {
  test.describe(
    `HEL-2034 add-source modal spacing, ${viewport.name} ${viewport.width}px`,
    { tag: "@nightly" },
    () => {
      test.use({ viewport: { width: viewport.width, height: viewport.height } });
      // One theme per size: boxes only, no colour.
      const desktop = viewport.name === "desktop";
      const themes = cells<Theme>([desktop ? "light" : "dark"], [desktop ? "dark" : "light"]);

      test("every source type: name, type toggle and the form below use one gap", async ({
        page,
        request,
      }) => {
        test.setTimeout(180_000);
        // HEL-2252 set-up: TYPES includes Google BigQuery, on for the owner tier only on the e2e backend.
        await registerSheetsOwner(page, request, {
          ...AUTH,
          label: `rhythm${viewport.width}`,
          isolate: true,
        });
        // sweep: the other theme runs nightly
        for (const theme of themes) {
          // One modal per theme; each type is chosen from the chips, as a user does.
          await openModal(page, theme);
          for (const type of TYPES) {
            await selectType(page, type);
            await measureRhythm(page, viewport, theme, type);
            if (theme === "light" || type === "Manual" || type === "Text/Markdown")
              await shot(page, `4-modal-${viewport.name}-${type.replace(/\W/g, "")}-${theme}`);
          }
          await page.keyboard.press("Escape");
        }
      });

      test("dataset: hint clears the chips, action column is centred, action row reaches the edges", async ({
        page,
        request,
      }) => {
        test.setTimeout(120_000);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `dataset${viewport.width}`,
          isolate: true,
        });
        // sweep: the other theme runs nightly
        for (const theme of themes) {
          await openModalOfType(page, theme, "Manual");
          await measureDatasetForm(page, viewport, theme);
          await shot(page, `4-modal-dataset-fields-${viewport.name}-${theme}`);
          await page.keyboard.press("Escape");
        }
      });

      test("SQL tab: no 0px pair, role note attached to the TLS group", async ({
        page,
        request,
      }) => {
        test.setTimeout(120_000);
        await registerAndLogin(page, request, {
          ...AUTH,
          label: `sql${viewport.width}`,
          isolate: true,
        });
        // sweep: the other theme runs nightly
        for (const theme of themes) {
          await openModalOfType(page, theme, "SQL Database");
          await measureSqlTab(page, viewport, theme);
          await shot(page, `5-modal-sql-${viewport.name}-${theme}`);
          await page.keyboard.press("Escape");
        }
      });
    },
  );
}
