import { expect, type Browser, type BrowserContext, type Page, test } from "@playwright/test";

// HEL-2151: the share-view viewer of the HEL-2029 specs, with a loud, bounded guard against a stalled renderer.
//
// Measured cause (openspec/changes/fix-hel2029-background-e2e-flakes/measurements.md section 2): on the CI runner class
// about 1 share-view open in 100 leaves the viewer's renderer main thread blocked for good inside Chromium's
// compositor (`cc::LayerTreeHost::WaitForProtectedSequenceCompletion`, called from
// `blink::PropertyTreeManager::DirectlyUpdateScrollOffsetTransform`), at 0 % CPU, while the dev server answers every
// module request. Playwright's next traced call (a screenshot, an evaluate) then waits in its pre-call snapshot until the
// 3-minute test timeout, which reports `target closed`.
//
// A hung renderer is a browser defect, not a product slowdown: it never recovers, and an identical second open
// succeeds. So the viewer is opened at most twice, each attempt checked with a bounded evaluate that races a timer
// (a Playwright call alone is not bounded: its own timeout starts after the snapshot that stalls). A stall on the
// first attempt is recorded as a test annotation and a console line; a stall on the second fails the test within
// seconds, naming the step.

export const RESPONSIVE_TIMEOUT_MS = 5_000;
export const SCREENSHOT_TIMEOUT_MS = 20_000;
const MAX_ATTEMPTS = 2;

const sleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

/** True when the page answers a trivial evaluate within `ms`. Never throws, never outlives the timer. */
export async function isResponsive(page: Page, ms = RESPONSIVE_TIMEOUT_MS): Promise<boolean> {
  return Promise.race([
    page
      .evaluate(() => 1)
      .then(
        () => true,
        () => false,
      ),
    sleep(ms).then(() => false),
  ]);
}

/** Bounds a traced call made on an open viewer: a renderer that stalls AFTER the responsiveness check fails the test
 *  within `ms`, naming the step, instead of running to the test timeout. */
export async function bounded<T>(step: string, work: Promise<T>, ms = 15_000): Promise<T> {
  let timer: NodeJS.Timeout | undefined;
  const stalled = new Promise<never>((_, reject) => {
    timer = setTimeout(
      () => reject(new Error(`${step}: the share-view renderer stopped answering mid-test`)),
      ms,
    );
  });
  try {
    return await Promise.race([work, stalled]);
  } finally {
    clearTimeout(timer);
    work.catch(() => undefined);
  }
}

async function closeQuietly(context: BrowserContext): Promise<void> {
  await Promise.race([context.close().catch(() => undefined), sleep(5_000)]);
}

export interface ShareViewOptions {
  url: string;
  width: number;
  theme: "light" | "dark";
  /** The `data-dashboard-canvas` value the host must reach before the viewer counts as open. */
  canvasKind: string;
  /** Names the spec step in the failure message of a stalled renderer. */
  step: string;
}

export interface ShareView {
  context: BrowserContext;
  viewer: Page;
}

/** Opens `url` in a fresh context, waits for the canvas host and the 800 ms paint settle, and returns only a viewer that
 *  answered a bounded evaluate. A stalled renderer is retried once in a new context. */
export async function openShareView(
  browser: Browser,
  options: ShareViewOptions,
): Promise<ShareView> {
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    const context = await browser.newContext({ viewport: { width: options.width, height: 900 } });
    const viewer = await context.newPage();
    await viewer.addInitScript((t) => window.localStorage.setItem("helio-theme", t), options.theme);
    await viewer.goto(options.url);
    await expect(viewer.locator(".public-dashboard-canvas")).toHaveAttribute(
      "data-dashboard-canvas",
      options.canvasKind,
      { timeout: 30_000 },
    );
    // A Node-side sleep, not `viewer.waitForTimeout`: a traced Playwright call takes a DOM snapshot in the page after it
    // returns, and on a stalled renderer that snapshot never completes (the CI traces show exactly this).
    await sleep(800);
    if (await isResponsive(viewer)) return { context, viewer };
    const note = `${options.step}: the share-view renderer stopped answering ${RESPONSIVE_TIMEOUT_MS} ms after load (attempt ${attempt} of ${MAX_ATTEMPTS})`;
    await closeQuietly(context);
    if (attempt === MAX_ATTEMPTS) throw new Error(note);
    console.warn(`HEL-2151 ${note}; retrying in a fresh context`);
    // One stable, grep-able line per recovered stall: `grep -c HEL2151-STALL` over a CI log is the stall rate.
    console.warn(
      `HEL2151-STALL ${JSON.stringify({ step: options.step, attempt, width: options.width })}`,
    );
    test.info().annotations.push({ type: "hel2151-share-view-stall", description: note });
  }
  throw new Error(`${options.step}: unreachable`);
}

/** A screenshot that cannot hang the test: a bounded responsiveness check naming the step, then a screenshot with an
 *  explicit timeout (a backstop only: a stalled renderer holds the call in its pre-call snapshot). */
export async function shareScreenshot(viewer: Page, path: string, step: string): Promise<void> {
  if (!(await isResponsive(viewer))) {
    throw new Error(`${step}: the share-view renderer stopped answering before the screenshot`);
  }
  await viewer.screenshot({ path, timeout: SCREENSHOT_TIMEOUT_MS }); // e2e-evidence-path: reviewed — callers pass evidencePath()
}
