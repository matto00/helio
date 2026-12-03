import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  longestTask,
  LONG_TASK_BOUND_MS,
  outColumnCells,
  recordApi,
  SAMPLE_URL,
  seed,
  startLongTaskWindow,
  type ApiTimeline,
  type WindowReading,
} from "./support/hel1683-regex-main-thread";

// HEL-1683: a catastrophic-backtracking user regex in a draft extractRegex step must never block the browser main thread.
// Method: a `longtask` PerformanceObserver is installed before each pattern edit; the pattern is entered in ONE fill (not
// typed), so every long task in the window is the evaluation of that single pattern. The control edit proves the client
// evaluator ran in the window (no draft-preview request, client rows rendered) and bounds the host noise; the probe edit
// enters `^(.*.*.*.*.*.*.*.*x)` over 2 rows of "a"x28 + "!", which V8 backtracks catastrophically when the client
// evaluates it, so the unmodified tree produces a finite long task far above the 100 ms bound (the server needs about
// 0.37 s per such cell, see ROW_COUNT). The failing assertions report the measured duration, never a timeout.
// HEL-1816: all three tests are `@prod-build` (HEL-1691): they run on the production build in the `e2e-prod-build` lane, not
// the Vite dev server, whose React development-mode render cost in the input handler is not what users pay.

const PROBE_PATTERN = "^(.*.*.*.*.*.*.*.*x)";
const CONTROL_PATTERN = "(a+)!";
// Measured (evidence/server-overrun.md) to exceed the server's 2 s per-step regex budget on one such cell.
const OVERRUN_PATTERN = "^(a*a*a*a*a*a*a*a*a*a*)$";
/** How the rows table renders a null cell. */
const NULL_CELL = "—";

/** One line per window: every long task plus the animation frames (script/render split) that contained work. */
function attribution(reading: WindowReading, api: ApiTimeline): string {
  const frames = reading.loaf
    .filter((f) => f.dur >= 30)
    .map(
      (f) =>
        `LoAF@${(f.at - reading.t0).toFixed(0)}ms dur=${f.dur.toFixed(0)} block=${f.blocking.toFixed(0)} render=${f.render.toFixed(0)} styleLayout=${f.styleLayout.toFixed(0)} scripts=[${f.scripts.join("; ")}]`,
    );
  return `frames: ${frames.join(" || ") || "none >= 30 ms"}; api: ${api.timeline(reading.t0)}`;
}

/**
 * HEL-1808 diagnostic only: HEL1808_CPU_THROTTLE=4 slows the page's CPU (CDP) to reproduce the slow-CI-host tail.
 * Unset (CI never sets it) or 1 makes no CDP call; any other non-integer-or-below-1 value throws.
 */
async function applyDiagnosticThrottle(page: Page): Promise<void> {
  const raw = process.env.HEL1808_CPU_THROTTLE;
  if (raw === undefined || raw === "" || raw === "1") return;
  if (!/^[2-9]$|^[1-9][0-9]+$/.test(raw)) {
    throw new Error(`HEL1808_CPU_THROTTLE must be an integer >= 1 (e.g. 4), got "${raw}"`);
  }
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Emulation.setCPUThrottlingRate", { rate: Number(raw) });
}

test.describe("HEL-1683 client regex main-thread guard (live)", () => {
  test.use({ viewport: { width: 1280, height: 800 } });
  test.setTimeout(120_000);

  test(
    "a catastrophic extractRegex pattern in a draft never blocks the main thread for more than 100 ms",
    { tag: "@prod-build" },
    async ({ page, request }) => {
      const creds = await registerAndLogin(page, request, { ...AUTH, label: "regex" });
      expect(creds.email).toContain("hel1683");
      const pipelineId = await seed(page);
      const sample = page.waitForResponse((r) =>
        SAMPLE_URL.test(new URL(r.url()).pathname + new URL(r.url()).search),
      );
      await page.goto(`/pipelines/${pipelineId}`);
      await sample;
      await expect(page.getByRole("region", { name: /^Rows after step 1/ })).toBeVisible();
      await page.waitForLoadState("networkidle");
      const pattern = page.getByRole("textbox", { name: "Pattern" });
      await expect(pattern).toBeVisible();
      const rows = page.getByRole("region", { name: /^Rows after step 1/ });
      await applyDiagnosticThrottle(page);

      // Control: a safe pattern is evaluated by the client, inside the same kind of window.
      await startLongTaskWindow(page);
      const controlApi = recordApi(page);
      await pattern.fill(CONTROL_PATTERN);
      await expect(page.getByText("Draft · unsaved changes")).toBeVisible();
      await expect(rows.getByText("2 rows")).toBeVisible();
      await expect(rows.getByText("a".repeat(28), { exact: true }).first()).toBeVisible();
      await page.waitForTimeout(1500);
      const controlRequests = controlApi.stop();
      const control = await longestTask(page);
      console.log(
        `[HEL-1683 e2e] control longest long task: ${control.longest.toFixed(1)} ms (tasks: ${control.all.map((n) => n.toFixed(1)).join(", ")}); ${attribution(control, controlApi)}`,
      );
      expect(
        controlRequests.filter((r) => r.includes("/draft-preview")),
        `control must be client-evaluated (no draft-preview request): ${controlRequests.join(", ")}`,
      ).toEqual([]);
      expect(
        control.longest,
        `control (client-evaluated) longest task ${control.longest.toFixed(1)} ms must be <= ${LONG_TASK_BOUND_MS} ms; escalate, do not relax`,
      ).toBeLessThanOrEqual(LONG_TASK_BOUND_MS);

      // Probe: a catastrophic pattern over the same rows.
      await startLongTaskWindow(page);
      const probeApi = recordApi(page);
      await pattern.fill(PROBE_PATTERN);
      await page.waitForTimeout(3000);
      const probeRequests = probeApi.stop();
      const probe = await longestTask(page);
      console.log(
        `[HEL-1683 e2e] probe longest long task: ${probe.longest.toFixed(1)} ms (tasks: ${probe.all.map((n) => n.toFixed(1)).join(", ")}); requests: ${probeRequests.join(", ")}; ${attribution(probe, probeApi)}`,
      );
      expect(
        probe.longest,
        `probe pattern ${PROBE_PATTERN}: longest main-thread task was ${probe.longest.toFixed(1)} ms, must be <= ${LONG_TASK_BOUND_MS} ms (control ${control.longest.toFixed(1)} ms)`,
      ).toBeLessThanOrEqual(LONG_TASK_BOUND_MS);

      // Green only: the declined step is evaluated by the server draft preview.
      expect(
        probeRequests.filter((r) => r.includes("/draft-preview")).length,
        `the declined step goes to the server: ${probeRequests.join(", ")}`,
      ).toBeGreaterThan(0);
      // Either exact server outcome proves the server evaluated the step; which one appears depends on runner speed (the
      // engine needs ~0.3 s per probe cell against a 2 s per-step budget), so neither is assumed. If NEITHER appears this fails.
      const live = page.getByLabel("Preview is live");
      const budgetError = page
        .getByText(/pattern '.*' exceeded the 2 s regex time budget for this step/)
        .filter({ hasText: "^(.*.*.*.*.*.*.*.*x)" })
        .first();
      await expect(
        live.or(budgetError).first(),
        "the server's live result or its exact time-budget step error for the probe step",
      ).toBeVisible({ timeout: 15_000 });
      if (await live.isVisible()) {
        await expect(rows.getByText("2 rows")).toBeVisible();
        // The probe pattern matches nothing, so the server's `out` cell is null (rendered "—") for both rows.
        expect(await outColumnCells(rows), "the server's out cells for the probe pattern").toEqual([
          NULL_CELL,
          NULL_CELL,
        ]);
      }

      // Overrun: the server's time-budget step error is what the draft shows, and the main thread stays free meanwhile.
      await startLongTaskWindow(page);
      const overrunApi = recordApi(page);
      await pattern.fill(OVERRUN_PATTERN);
      await expect(
        page
          .getByText(/pattern '.*' exceeded the 2 s regex time budget for this step/)
          .filter({ hasText: OVERRUN_PATTERN })
          .first(),
      ).toBeVisible({ timeout: 30_000 });
      overrunApi.stop();
      const overrun = await longestTask(page);
      console.log(
        `[HEL-1683 e2e] overrun longest long task: ${overrun.longest.toFixed(1)} ms; ${attribution(overrun, overrunApi)}`,
      );
      expect(
        overrun.longest,
        `overrun pattern ${OVERRUN_PATTERN}: longest main-thread task was ${overrun.longest.toFixed(1)} ms, must be <= ${LONG_TASK_BOUND_MS} ms`,
      ).toBeLessThanOrEqual(LONG_TASK_BOUND_MS);
    },
  );
});
