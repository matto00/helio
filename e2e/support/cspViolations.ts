import type { Page } from "@playwright/test";

// HEL-1859 D7: records every `securitypolicyviolation` of a page, across navigations. The page-side listener calls an
// exposed function (which survives navigations), so a violation of ANY document the page showed is kept. Report-Only
// violations fire the same event as enforced ones, so these specs stay valid when HEL-2167 enforces the policy.

export interface Violation {
  directive: string;
  blocked: string;
  disposition: string;
  source: string;
  line: number;
  page: string;
}

export interface ViolationRecorder {
  all: Violation[];
  /** Throws, naming each violation, if any was recorded since the last call (or the start). */
  expectNone(where: string): void;
}

export async function recordViolations(page: Page): Promise<ViolationRecorder> {
  const all: Violation[] = [];
  let reported = 0;
  await page.exposeFunction("__helioCspViolation", (v: Violation) => {
    all.push(v);
  });
  await page.addInitScript(() => {
    document.addEventListener("securitypolicyviolation", (e) => {
      const report = (window as unknown as Record<string, (v: unknown) => void>)
        .__helioCspViolation;
      report?.({
        directive: e.effectiveDirective,
        blocked: e.blockedURI,
        disposition: e.disposition,
        source: e.sourceFile,
        line: e.lineNumber,
        page: location.pathname,
      });
    });
  });
  return {
    all,
    expectNone(where: string) {
      const fresh = all.slice(reported);
      reported = all.length;
      if (fresh.length > 0)
        throw new Error(
          `${where}: ${fresh.length} policy violation(s):\n${fresh
            .map(
              (v) =>
                `  ${v.directive} blocked=${v.blocked} (${v.disposition}) on ${v.page} src=${v.source}:${v.line}`,
            )
            .join("\n")}`,
        );
    },
  };
}

/** Lets late requests (fonts, secondary reads, images) finish so their violations are recorded before checking. */
export async function settle(page: Page): Promise<void> {
  // A signed-in dashboard polls (panel status every 15 s), so the network may never be idle: bound the wait.
  await page.waitForLoadState("networkidle", { timeout: 5_000 }).catch(() => undefined);
  await page.waitForTimeout(300);
}
