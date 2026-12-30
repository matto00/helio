import { expect, type Locator, type Page } from "@playwright/test";
import { waitForChartCanvas } from "../chartReady";
import { spineRows } from "../pipelineSpine";
import { OUTPUT_NAME, PANEL_TITLE, type Seed, type Theme, gotoThemed } from "./seed";

interface ModalCase {
  id: string;
  /** Phone tiers move Share into a kebab that did not offer it to this owner in the probe (inventory.md). */
  desktopOnly?: boolean;
  /** Only reachable on the phone tiers (the phone-only sheet). */
  phoneOnly?: boolean;
  /** Opens the modal and returns its dialog locator once it is settled. */
  open: (page: Page, seed: Seed, theme: Theme) => Promise<Locator>;
}

/** Opens the pipeline page's actions menu (desktop spine header or phone header) and clicks one item. */
async function openPipelineMenuItem(
  page: Page,
  s: Seed,
  theme: Theme,
  item: string | RegExp,
): Promise<void> {
  await gotoThemed(page, `/pipelines/${s.pipelineId}`, theme);
  await expect(spineRows(page).first()).toBeVisible();
  await page
    .getByRole("button", { name: /^Pipeline actions/ })
    .first()
    .click();
  await page.getByRole("menuitem", { name: item }).click();
}

/** An action that is a button on the desktop spine and an item of the header menu on the phone. */
async function openSpineAction(page: Page, s: Seed, theme: Theme, name: string): Promise<void> {
  if ((page.viewportSize()?.width ?? 0) >= 1000) {
    await gotoThemed(page, `/pipelines/${s.pipelineId}`, theme);
    await expect(spineRows(page).first()).toBeVisible();
    await page.getByRole("button", { name, exact: true }).first().click();
  } else {
    await openPipelineMenuItem(page, s, theme, name);
  }
}

const openDialog = (page: Page) => page.locator("dialog[open]").last();

export const CASES: ModalCase[] = [
  {
    id: "output-editor",
    open: async (page, s, theme) => {
      await gotoThemed(page, `/pipelines/${s.pipelineId}`, theme);
      await expect(spineRows(page).first()).toBeVisible();
      await page.getByRole("button", { name: `Open ${OUTPUT_NAME} output` }).click();
      const d = page.getByRole("dialog", { name: /^(New output|Edit )/ });
      await expect(d.getByLabel("Name")).toBeVisible();
      await expect(d.getByText("Checking column types")).toHaveCount(0);
      await waitForChartCanvas(d);
      const canvas = d.locator(".output-preview-pane__chart canvas").first();
      await expect.poll(async () => (await canvas.boundingBox())?.height ?? 0).toBeGreaterThan(20);
      return d;
    },
  },
  {
    id: "create-pipeline",
    open: async (page, _s, theme) => {
      await gotoThemed(page, "/pipelines", theme);
      await page
        .locator("#app-main-content")
        .getByRole("button", { name: "New pipeline" })
        .first()
        .click();
      const d = page.getByRole("dialog", { name: "Create pipeline" });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "add-source",
    open: async (page, _s, theme) => {
      await gotoThemed(page, "/sources", theme);
      await page.getByRole("button", { name: "Add source" }).first().click();
      const d = openDialog(page);
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "dashboard-share",
    desktopOnly: true,
    open: async (page, s, theme) => {
      await gotoThemed(page, `/dashboards/${s.dashboardId}`, theme);
      await page.getByRole("button", { name: "Share dashboard" }).first().click();
      const d = page.getByRole("dialog", { name: /^Share / });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "pipeline-share",
    open: async (page, s, theme) => {
      await openPipelineMenuItem(page, s, theme, "Share");
      const d = page.getByRole("dialog", { name: /^Share / });
      await expect(d).toBeVisible();
      // The grants load after the dialog opens: measure the loaded list (or its empty state), not "Loading…".
      await expect(
        d.locator(".pipeline-share-dialog__grant-list, .pipeline-share-dialog__empty"),
      ).toBeVisible();
      await expect(d.locator(".pipeline-share-dialog__loading")).toHaveCount(0);
      return d;
    },
  },
  {
    id: "pipeline-schedule",
    open: async (page, s, theme) => {
      await openPipelineMenuItem(page, s, theme, /(Set|Edit) schedule/);
      const d = page.getByRole("dialog", { name: /schedule/i });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "panel-detail-edit",
    open: async (page, s, theme) => {
      await gotoThemed(page, `/dashboards/${s.dashboardId}`, theme);
      await page.getByText("hel1774 total").first().click();
      await page.getByRole("button", { name: "Edit panel" }).click();
      const d = page.locator("dialog.panel-detail-modal");
      await expect(d.getByLabel("Panel title")).toBeVisible();
      return d;
    },
  },
  {
    id: "run-history",
    desktopOnly: true, // the phone pipeline header menu has no Run history item
    open: async (page, s, theme) => {
      await openPipelineMenuItem(page, s, theme, "Run history");
      const d = page.getByRole("dialog", { name: /^Run history/ });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "output-history",
    open: async (page, s, theme) => {
      await gotoThemed(page, `/pipelines/${s.pipelineId}`, theme);
      await expect(spineRows(page).first()).toBeVisible();
      await page.getByRole("button", { name: `Output actions for ${OUTPUT_NAME}` }).click();
      await page.getByRole("menuitem", { name: /History/ }).click();
      const d = page.getByRole("dialog", { name: `${OUTPUT_NAME} history` });
      await expect(d).toBeVisible();
      // Loaded state first (a point's rows or note, or the empty state), then no loading line left.
      await expect(
        d
          .locator(".output-history__rows, .output-history__note, .output-history .ui-empty-state")
          .first(),
      ).toBeVisible();
      await expect(d.locator(".output-history__loading")).toHaveCount(0);
      return d;
    },
  },
  {
    id: "step-palette", // GUARD only: its flex-column body absorbs the spacer, injected case is green on unfixed CSS
    open: async (page, s, theme) => {
      await gotoThemed(page, `/pipelines/${s.pipelineId}`, theme);
      await expect(spineRows(page).first()).toBeVisible();
      await page.getByRole("button", { name: /^\+ Add (transformation )?step/ }).click();
      const d = page.getByRole("dialog", { name: "Add step" });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "shape-picker",
    open: async (page, s, theme) => {
      await openSpineAction(page, s, theme, "Add Outputs from a shape");
      const d = page.getByRole("dialog", { name: /Add Outputs from a shape/ });
      await expect(d).toBeVisible();
      // The shape catalog loads after the dialog opens: measure the cards, not "Loading shapes…".
      await expect(d.locator(".shape-picker-modal__shape-card").first()).toBeVisible();
      return d;
    },
  },
  {
    id: "add-root",
    open: async (page, s, theme) => {
      await openSpineAction(page, s, theme, "Add source");
      const d = page.getByRole("dialog", { name: "Add a source" });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "command-palette", // GUARD only: same body as step-palette
    open: async (page, _s, theme) => {
      await gotoThemed(page, "/home", theme);
      await expect(page.locator("#app-main-content")).toBeVisible();
      const d = page.getByRole("dialog", { name: "Command palette" });
      await expect(async () => {
        await page.keyboard.press("Control+k");
        await expect(d).toBeVisible({ timeout: 1500 });
      }).toPass({ timeout: 12_000 });
      return d;
    },
  },
  {
    id: "mobile-step-sheet",
    phoneOnly: true,
    open: async (page, s, theme) => {
      await gotoThemed(page, `/pipelines/${s.pipelineId}?step=${s.stepId}`, theme);
      const d = page.getByRole("dialog", { name: "Step editor" });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "panel-fullscreen",
    desktopOnly: true, // the phone dashboard is a MobilePanelStack with no card menu, fullscreen button or Add panel here
    open: async (page, s, theme) => {
      await gotoThemed(page, `/dashboards/${s.dashboardId}`, theme);
      await page.getByRole("button", { name: `Fullscreen ${PANEL_TITLE}` }).click();
      const d = page.locator("dialog.panel-fullscreen-overlay[open]").last();
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "panel-inspect",
    desktopOnly: true, // the phone dashboard is a MobilePanelStack with no card menu, fullscreen button or Add panel here
    open: async (page, s, theme) => {
      await gotoThemed(page, `/dashboards/${s.dashboardId}`, theme);
      await page
        .getByRole("button", { name: new RegExp(`${PANEL_TITLE}.*(actions|menu)`, "i") })
        .first()
        .click();
      await page.getByRole("menuitem", { name: "Inspect" }).click();
      const d = page.getByRole("dialog", { name: `Inspect ${PANEL_TITLE}` });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "output-picker",
    desktopOnly: true, // the phone dashboard is a MobilePanelStack with no card menu, fullscreen button or Add panel here
    open: async (page, s, theme) => {
      await gotoThemed(page, `/dashboards/${s.dashboardId}`, theme);
      await page.getByRole("button", { name: "Add panel" }).first().click();
      const d = page.getByRole("dialog").last();
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "create-connector",
    open: async (page, _s, theme) => {
      await gotoThemed(page, "/connectors", theme);
      await page.getByRole("button", { name: "Add connector" }).first().click();
      const d = page.getByRole("dialog", { name: "Add connector" });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "quick-launcher",
    open: async (page, _s, theme) => {
      await gotoThemed(page, "/home", theme);
      await expect(page.locator("#app-main-content")).toBeVisible();
      const d = page.getByRole("dialog", { name: "Assistant conversation" });
      await expect(async () => {
        await page.keyboard.press("Control+j");
        await expect(d).toBeVisible({ timeout: 1500 });
      }).toPass({ timeout: 12_000 });
      return d;
    },
  },
  {
    id: "mfa-enroll",
    open: async (page, _s, theme) => {
      await gotoThemed(page, "/settings", theme);
      await page.getByRole("button", { name: "Enable two-factor authentication" }).click();
      const d = page.getByRole("dialog", { name: "Set up two-factor authentication" });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "ask-drawer",
    desktopOnly: true,
    open: async (page, s, theme) => {
      await gotoThemed(page, `/dashboards/${s.dashboardId}`, theme);
      // HEL-2031: the ask opens from the Output panel's actions menu.
      await page.getByRole("button", { name: `${PANEL_TITLE} panel actions` }).click();
      await page.getByRole("menuitem", { name: "Ask about this panel" }).click();
      const d = page.getByRole("dialog", { name: `Ask about "${PANEL_TITLE}"` });
      await expect(d).toBeVisible();
      return d;
    },
  },
  {
    id: "help-overlay",
    open: async (page, _s, theme) => {
      await gotoThemed(page, "/home", theme);
      await page.locator("body").click({ position: { x: 5, y: 5 } });
      await expect(page.locator("#app-main-content")).toBeVisible();
      const d = page.getByRole("dialog", { name: "Keyboard shortcuts" });
      // The global key handler attaches after the shell mounts; press until it answers.
      await expect(async () => {
        await page.keyboard.press("?");
        await expect(d).toBeVisible({ timeout: 1500 });
      }).toPass({ timeout: 12_000 });
      return d;
    },
  },
];
