import { expect, type Locator, test } from "@playwright/test";
import { gotoAndAwaitAppBoot } from "../appBootWait";
import { waitForSettingsAuditTable } from "../settingsReady";
import {
  CHROME_EXCLUDE,
  CONNECTOR_NAME,
  type Counts,
  DASH_NAME,
  MAX_ELEMENTS_PER_VIEW,
  PIPELINE_NAME,
  type RouteKey,
  SOURCE_NAME,
  THEMES,
  awaitSampleRefreshReady,
  sampleRefreshName,
} from "./constants";
import { assertConnectorControlsCovered, newCell } from "./cell";
import { DOC_ID_ATTR, type ElementResult } from "./backdrop";
import { assertPartitioned, collectCandidates, stampDocument } from "./partition";
import { probeView } from "./probe";
import { finishCell } from "./finish";

/** Registers the per-route cells (every route in `routeKeys`, both themes). Called inside the guard's describe by each
 *  `state-surface-contrast-guard-routes-*.spec.ts` part, so the cell body lives once. */
export function registerRouteCells(routeKeys: readonly RouteKey[]) {
  for (const routeKey of routeKeys) {
    for (const theme of THEMES) {
      test(`${routeKey}: every interactive state background differs measurably from its resolved backdrop (${theme})`, async ({
        page,
        request,
      }) => {
        const { client, pipelineId } = await newCell(page, request, theme, {
          seedHomeActivity: routeKey === "/home",
          seedConnector: routeKey === "/connectors",
        });
        const results: ElementResult[] = [];
        const counts: Counts = { resolved: 0, unresolved: 0, pass: 0, fail: 0, advisory: 0 };
        const route = routeKey === "pipeline-detail" ? `/pipelines/${pipelineId}` : routeKey;
        const viewName = routeKey === "pipeline-detail" ? "/pipelines/:id" : routeKey;

        await gotoAndAwaitAppBoot(page, route);
        await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
        // `location.href` re-checked before every reading, per CON-165.
        await expect(page).toHaveURL(
          new RegExp(`${route.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}$`),
        );
        // Readiness gate (HEL-1288 evaluation-1): the route's OWN content, in `<main>` and in the
        // sidebar rail where the rail lists seeded data, must have rendered before anything is
        // stamped or probed. A fixed sleep let a fresh, concurrently loaded page be probed with a
        // half-rendered rail (`/sources:sidebar-rail` measured 1/1 and 3/0 on CI vs 3/3 on main).
        const sidebar = page.locator(".context-list");
        const seeded = (scope: Locator, text: string) =>
          expect(scope.getByText(text, { exact: true }).first()).toBeVisible();
        if (routeKey === "/home") {
          // The unresolved failed item names the seeded pipeline; its Retry and the timeline marks render with it.
          await seeded(page.locator("main"), PIPELINE_NAME);
          await expect(page.getByRole("button", { name: "Retry" })).toBeVisible();
          await expect(
            page.getByRole("group", { name: "Pipeline runs, last 24 hours" }),
          ).toBeVisible();
        } else if (routeKey === "/dashboards") {
          await seeded(sidebar, DASH_NAME);
        } else if (routeKey === "/sources") {
          // HEL-1574: the sources / pipelines context lists are compact foldered name lists (HEL-2035), not a
          // copy of the table, so the seeded names are read from `<main>` only.
          await seeded(page.locator("main"), SOURCE_NAME);
        } else if (routeKey === "/pipelines") {
          await seeded(page.locator("main"), PIPELINE_NAME);
        } else if (routeKey === "pipeline-detail") {
          await seeded(page.locator("main"), PIPELINE_NAME);
          // HEL-1806: the spine card's refresh button is absent until access resolves and disabled while the
          // sample loads (the stamp skips disabled elements), so wait for it before anything is stamped.
          await awaitSampleRefreshReady(page);
        } else if (routeKey === "/settings") {
          await expect(page.getByRole("heading", { name: "Appearance" })).toBeVisible();
          // async-loaded audit-log table (see newCell); HEL-1336's shared readiness helper.
          await waitForSettingsAuditTable(page);
        } else if (routeKey === "/connectors") {
          await seeded(page.locator("main"), CONNECTOR_NAME);
        } else {
          await expect(page.locator("main")).toBeVisible();
        }
        await page.waitForTimeout(200); // post-render CSS settle only; readiness is gated above

        // skeptic-final-2.md / 2B CR2 — `/pipelines/:id` was previously visited only in its
        // DEFAULT (collapsed) DOM state, so the `--expanded` step-card branch was exercised by no
        // gate. HEL-1579: the desktop page has no expandable cards; its equivalent of that branch is
        // the SELECTED spine row (accent wash) with its focused editor open, which the default
        // selection already shows. Asserted, not conditionally skipped: a missing selected row or
        // editor fails loudly.
        if (routeKey === "pipeline-detail") {
          await expect(page.locator(".spine-row--selected")).toHaveCount(1);
          await expect(page.locator(".step-focused")).toHaveCount(1);
        }

        // THE STRUCTURAL FIX (skeptic-final-1.md CR3 / 1B CR2): stamp every visible/enabled
        // interactive element in this route's rendered document, probe every declared view
        // against it, then assert nothing was left uncovered.
        const totalStamped = await stampDocument(page);
        const sidebarRailDocIds = await probeView(
          page,
          client,
          `${viewName}:sidebar-rail`,
          theme,
          page.locator(".context-list"),
          results,
          counts,
        );
        const main = page.locator("main");
        await expect(main).toBeVisible();
        const mainSampledDocIds = new Set<string>();
        const mainDocIds = await probeView(
          page,
          client,
          viewName,
          theme,
          main,
          results,
          counts,
          undefined,
          mainSampledDocIds,
        );
        // Chrome's coverage on THIS route's fresh stamp — collected (not re-probed; the `chrome`
        // cell measures hover/focus) purely to credit chrome's elements for the partition check.
        const { docIds: chromeCoverageHere } = await collectCandidates(
          page,
          page.locator("body"),
          MAX_ELEMENTS_PER_VIEW,
          CHROME_EXCLUDE,
        );
        if (routeKey === "pipeline-detail") {
          // HEL-1806: the refresh button's hover/focus must have been PROBED (sampled), not merely present.
          const refresh = page.getByRole("button", { name: sampleRefreshName() });
          await expect(refresh, "refresh button is present exactly once").toHaveCount(1);
          const refreshId = await refresh.getAttribute(DOC_ID_ATTR);
          expect(refreshId, `"${sampleRefreshName()}" was stamped`).not.toBeNull();
          expect(
            mainSampledDocIds.has(refreshId ?? ""),
            `"${sampleRefreshName()}" was not among the elements probed in view "${viewName}" at 1440px`,
          ).toBe(true);
          console.log(
            `[HEL-1806 guard] "${sampleRefreshName()}" probed at 1440px (${theme}) in view "${viewName}" (doc id ${refreshId})`,
          );
        }
        if (routeKey === "/connectors") {
          await assertConnectorControlsCovered(page, mainSampledDocIds, 1440, viewName);
        }
        await assertPartitioned(page, viewName, totalStamped, [
          chromeCoverageHere,
          sidebarRailDocIds,
          mainDocIds,
        ]);
        finishCell(`${viewName}(${theme})`, results, counts);
      });
    }
  }
}
