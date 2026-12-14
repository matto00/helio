import { expect, type Locator, type Page, test } from "@playwright/test";

import { gotoAndAwaitAppBoot } from "./appBootWait";
import {
  assertCompactSpine,
  seedSecondStep,
  unselectedTriggerDocId,
} from "./state-surface-contrast-guard-compact-spine";
import {
  assertDisclosureSpine,
  assertToggleCovered,
  probeOpenDisclosure,
} from "./state-surface-contrast-guard-disclosure-spine";
import {
  assertConnectorControlsCovered,
  assertPartitioned,
  awaitSampleRefreshReady,
  CONNECTOR_NAME,
  CHROME_EXCLUDE,
  collectCandidates,
  type Counts,
  DASH_NAME,
  DOC_ID_ATTR,
  type ElementResult,
  finishCell,
  MAX_ELEMENTS_PER_VIEW,
  newCell,
  PIPELINE_NAME,
  probeView,
  type RouteKey,
  SOURCE_NAME,
  stampDocument,
  THEMES,
} from "./state-surface-contrast-guard";

// HEL-1649: the narrow half of the HEL-866 guard. The 1440px parts never render the layouts the redesign added at
// narrower widths (phone shell and its command bar / chip row / bottom nav, the mobile pipeline, the 1100px
// responsive tweaks), so a hover that is invisible only there (HEL-1628's spine-card refresh, 1.03 against a 1.10
// floor) passed CI. Same machinery as the 1440 cells (stamp, probe each declared view, assert the partition,
// fail under CONTRAST_THRESHOLD); only the viewport and the per-width view list differ.
//
// POINTER (design.md D1): fine at every width. The phone shell and mobile pipeline are WIDTH-gated
// (`max-width: 768px`), so a hover-capable 768/390 context renders them, and HEL-1735 gates feature hover rules
// behind `@media (hover: hover)`, so a touch context would render no hover at all and could never report an invisible
// one. Not measured here: layouts gated only on `(pointer: coarse)` above 768px (a touch tablet), for focus.
//
// POPULATION (design.md D2): only where the layout actually changes. 1100px: /home, /connectors. 768 and 390
// (phone shell): pipeline-detail, /dashboards, /home, /connectors (`DataSectionLinks` is shared with /sources, so
// /sources is covered once through /connectors). HEL-2110: 1000px (`compactSpine`): pipeline-detail only, the width
// inside the measured 769..1065px band where the steps column is compact (@container spine-column, max-width 226px),
// with a second, unselected step so the spine row menu trigger is measured. HEL-2119: 1160px (`disclosureSpine`):
// pipeline-detail only, inside the measured 1066..1262px band of regular rows + the Output disclosure; it measures the
// page as loaded, then opens the disclosure and measures the opened Output section (`.spine-body__live-output`) again. 2 + 1 + 1 + 4 + 4 = 12 width/route pairs x 2
// themes = 24 cells (1100, the 1000 compact cell, the 1160 disclosure cell, 768, 390).

export interface NarrowWidth {
  width: number;
  height: number;
  routes: readonly RouteKey[];
  /** HEL-2110: this width renders the pipeline detail's compact spine (steps column <= 226px content box); the cell
   *  seeds an unselected step and asserts the compact layout and that row's menu trigger are measured. */
  compactSpine?: boolean;
  /** HEL-2119: this width renders REGULAR spine rows with the Output as a disclosure (1066..1262px); the cell seeds
   *  a second step, asserts that layout, that the disclosure toggle was measured, and measures the OPEN disclosure. */
  disclosureSpine?: boolean;
}

export const NARROW_WIDTHS: readonly NarrowWidth[] = [
  { width: 1100, height: 900, routes: ["/home", "/connectors"] },
  { width: 1000, height: 900, routes: ["pipeline-detail"], compactSpine: true },
  { width: 1160, height: 900, routes: ["pipeline-detail"], disclosureSpine: true },
  {
    width: 768,
    height: 1024,
    routes: ["pipeline-detail", "/dashboards", "/home", "/connectors"],
  },
  {
    width: 390,
    height: 844,
    routes: ["pipeline-detail", "/dashboards", "/home", "/connectors"],
  },
];

/** HEL-1806: selects matrix entries by width VALUE, in the order named, so reordering `NARROW_WIDTHS` can never
 *  change what a part file covers. Throws naming any width that is absent from, or duplicated in, the matrix. */
export function narrowWidths(...values: number[]): NarrowWidth[] {
  return values.map((value) => {
    const matches = NARROW_WIDTHS.filter((entry) => entry.width === value);
    if (matches.length !== 1) {
      throw new Error(
        `narrowWidths: width ${value}px must appear exactly once in NARROW_WIDTHS, found ${matches.length}`,
      );
    }
    return matches[0];
  });
}

const PHONE_MAX_WIDTH = 768;

export function registerNarrowCells(widths: readonly NarrowWidth[]) {
  for (const { width, height, routes, compactSpine, disclosureSpine } of widths) {
    const phone = width <= PHONE_MAX_WIDTH;
    for (const routeKey of routes) {
      for (const theme of THEMES) {
        test(`${routeKey} @${width}px: every interactive state background differs measurably from its resolved backdrop (${theme})`, async ({
          page,
          request,
        }) => {
          // Set before the first `goto` (newCell's), so the app boots in the target layout.
          await page.setViewportSize({ width, height });
          const { client, pipelineId } = await newCell(page, request, theme, {
            seedHomeActivity: routeKey === "/home",
            seedConnector: routeKey === "/connectors",
            secondDashboard: phone,
          });
          if (compactSpine === true || disclosureSpine === true) {
            await seedSecondStep(request, pipelineId);
          }
          const results: ElementResult[] = [];
          const counts: Counts = { resolved: 0, unresolved: 0, pass: 0, fail: 0, advisory: 0 };
          const route = routeKey === "pipeline-detail" ? `/pipelines/${pipelineId}` : routeKey;
          const viewName = `${routeKey === "pipeline-detail" ? "/pipelines/:id" : routeKey}@${width}`;

          await gotoAndAwaitAppBoot(page, route);
          await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
          await expect(page).toHaveURL(
            new RegExp(`${route.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}$`),
          );
          await awaitReady(page, routeKey, phone);
          await page.waitForTimeout(200); // post-render CSS settle only; readiness is gated above
          if (compactSpine === true) await assertCompactSpine(page, width);
          if (disclosureSpine === true) await assertDisclosureSpine(page, width);

          const totalStamped = await stampDocument(page);
          const covered: Set<string>[] = [];
          // HEL-1649 (skeptic-design-4 note 2): a view with more visible elements than MAX_ELEMENTS_PER_VIEW is
          // SAMPLED, and a sampled-out element still satisfies the partition check while never being measured.
          // Every narrow view must therefore be fully sampled; if one ever is not, split the view rather than
          // raise the cap.
          const fullySampled = async (label: string, scope: Locator, exclude?: string) => {
            const { candidates, totalVisible } = await collectCandidates(
              page,
              scope,
              MAX_ELEMENTS_PER_VIEW,
              exclude,
            );
            expect(
              candidates.length,
              `narrow view "${label}" is under-sampled (${candidates.length}/${totalVisible}); split it`,
            ).toBe(totalVisible);
          };
          // Chrome outside `<main>`: the command bar, the rail (>768), and on the phone the chip row's host chrome,
          // the mobile nav trigger and the bottom nav. Probed in THIS cell, because the narrow-only chrome is the
          // point (the 1440 chrome cell cannot see it).
          covered.push(
            await probeView(
              page,
              client,
              `chrome@${width}`,
              theme,
              page.locator("body"),
              results,
              counts,
              CHROME_EXCLUDE,
            ),
          );
          if (!phone) {
            // At <= 768 there is no `.context-list` (App.tsx `showRail = !isPhoneShell`).
            covered.push(
              await probeView(
                page,
                client,
                `${viewName}:sidebar-rail`,
                theme,
                page.locator(".context-list"),
                results,
                counts,
              ),
            );
          }
          const main = page.locator("main");
          await expect(main).toBeVisible();
          const mainSampledDocIds = new Set<string>();
          covered.push(
            await probeView(
              page,
              client,
              viewName,
              theme,
              main,
              results,
              counts,
              undefined,
              mainSampledDocIds,
            ),
          );
          await fullySampled(`chrome@${width}`, page.locator("body"), CHROME_EXCLUDE);
          await fullySampled(viewName, main);
          if (routeKey === "pipeline-detail") {
            // M1's target: the spine card's sample-refresh button must be a measured candidate in this view.
            const refreshId = await page
              .getByRole("button", { name: `Refresh sample of ${SOURCE_NAME}` })
              .getAttribute(DOC_ID_ATTR);
            expect(refreshId, "refresh button was stamped").not.toBeNull();
            expect(covered.some((s) => s.has(refreshId ?? ""))).toBe(true);
            console.log(
              `[HEL-1649 guard] "Refresh sample of ${SOURCE_NAME}" probed at ${width}px (${theme}) in view "${viewName}" (doc id ${refreshId})`,
            );
          }
          if (compactSpine === true) {
            // HEL-2110's target: the unselected spine row's menu trigger must be a measured candidate in this view.
            const triggerId = await unselectedTriggerDocId(page);
            expect(
              covered.some((s) => s.has(triggerId)),
              `unselected spine row menu trigger (doc id ${triggerId}) is not in a covered view at ${width}px (${theme})`,
            ).toBe(true);
            console.log(
              `[HEL-2110 guard] unselected spine row menu trigger probed at ${width}px (${theme}) in view "${viewName}" (doc id ${triggerId})`,
            );
          }
          if (disclosureSpine === true) {
            await assertToggleCovered(page, covered, `${width}px (${theme}) in view "${viewName}"`);
          }
          if (routeKey === "/connectors") {
            await assertConnectorControlsCovered(page, mainSampledDocIds, width, viewName);
          }
          await assertPartitioned(page, viewName, totalStamped, covered);
          if (disclosureSpine === true) {
            await probeOpenDisclosure(page, client, theme, viewName, width, results, counts);
          }
          finishCell(`${viewName}(${theme})`, results, counts);
        });
      }
    }
  }
}

async function awaitReady(page: Page, routeKey: RouteKey, phone: boolean) {
  const seeded = (scope: Locator, text: string) =>
    expect(scope.getByText(text, { exact: true }).first()).toBeVisible();
  if (routeKey === "/home") {
    await seeded(page.locator("main"), PIPELINE_NAME);
    await expect(page.getByRole("button", { name: "Retry" })).toBeVisible();
    // The runs timeline is a `group` on the wide Home and a `list` (RunDisclosureList) on the phone.
    await expect(
      page.getByRole(phone ? "list" : "group", { name: "Pipeline runs, last 24 hours" }),
    ).toBeVisible();
  } else if (routeKey === "/dashboards") {
    // No context list on the phone; the seeded name is the phone chip.
    await expect(page.getByRole("button", { name: DASH_NAME, exact: true })).toBeVisible();
  } else if (routeKey === "pipeline-detail") {
    await seeded(page.locator("main"), PIPELINE_NAME);
    if (phone) await expect(page.locator(".pipeline-detail-page--mobile")).toBeVisible();
    // Absent until access resolves, disabled while the sample loads (and the stamp skips disabled elements).
    await awaitSampleRefreshReady(page);
  } else if (routeKey === "/connectors") {
    await seeded(page.locator("main"), CONNECTOR_NAME);
  } else {
    await expect(page.locator("main")).toBeVisible();
  }
}
