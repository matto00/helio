// The v3 app shell (DESIGN.md §9: rail, context list, tab bar) as the capture pipeline has to treat it (HEL-1591).
//  - settleContextList: keeps the board at the `md` breakpoint (grid container >= 1100px) through the same server-side
//    preference the app writes, never a CSS override or a DOM edit.
//  - primeTabs: opens the six dashboards by URL once so the server-side tab strip is the same in every capture.
//  - assertDashboard / dismissBanner: refuse to save a page that is not the expected, banner-free dashboard.
import { APP_BASE_URL } from "./config.mjs";
import { sleep } from "./api.mjs";

export const VIEWPORT = { width: 1440, height: 720 };
// 120 req/min API limit, and HEL-1577 logs the session out under rapid navigation: stay well clear.
export const PACE_MS = 20_000;
const MD_MIN_CONTAINER = 1100;
const CARDS = ".panel-grid-card";
const CONTENT_READY = `${CARDS} canvas, ${CARDS} img, ${CARDS} .markdown-panel`;

/** Context-list settings in order of preference (design D2): the default width, its 200px minimum, then collapsed. */
const LIST_OPTIONS = [
  { label: "expanded, default width", prefs: null },
  {
    label: "expanded, 200px minimum",
    prefs: { contextListCollapsed: false, contextListWidth: 200 },
  },
  { label: "collapsed", prefs: { contextListCollapsed: true } },
];

export async function newPage(browser, sessionCookie, theme = "light") {
  const ctx = await browser.newContext({
    viewport: VIEWPORT,
    deviceScaleFactor: 2,
    colorScheme: theme,
  });
  await ctx.addCookies([sessionCookie]);
  await ctx.addInitScript((t) => {
    try {
      localStorage.setItem("helio-theme", t);
    } catch {
      // storage unavailable: the capture would be in the wrong theme, which the screenshot would show
    }
  }, theme);
  return { ctx, page: await ctx.newPage() };
}

/** The width of the grid container the dashboard's panels lay out in. */
async function gridContainerWidth(page) {
  await page.waitForSelector(CARDS, { timeout: 30_000 });
  return page.$eval(CARDS, (card) => {
    const grid = card.closest(".react-grid-layout") ?? card.parentElement;
    return Math.round(grid.getBoundingClientRect().width);
  });
}

/** D1 + D2: measure the container at each option in turn and keep the first that stays at `md`. */
export async function settleContextList(rest, browser, sessionCookie, probeDashboardId) {
  for (const option of LIST_OPTIONS) {
    if (option.prefs) await rest("PATCH", "/api/users/me/preferences", option.prefs);
    const { ctx, page } = await newPage(browser, sessionCookie);
    await page.goto(`${APP_BASE_URL}/dashboards/${probeDashboardId}`);
    const width = await gridContainerWidth(page);
    await ctx.close();
    console.log(
      `  shell probe: context list ${option.label}: grid container ${width}px at 1440x720`,
    );
    if (width >= MD_MIN_CONTAINER) return { option: option.label, width };
    await sleep(8000);
  }
  throw new Error(
    "no context-list setting keeps the board at the md breakpoint (container >= 1100px)",
  );
}

/** D3: open every dashboard by URL, in order, until the server reports all of them as open tabs, in that order. */
export async function primeTabs(rest, browser, sessionCookie, ordered) {
  const { ctx, page } = await newPage(browser, sessionCookie);
  const wanted = ordered.map(([id]) => id);
  // 120 req/min per user, and one dashboard page load makes dozens: poll slowly and wait out a 429.
  const savedTabs = async () => {
    for (;;) {
      try {
        const me = await rest("GET", "/api/auth/me");
        return (me.preferences?.dashboardTabs?.tabs ?? []).map((t) => t.id);
      } catch (e) {
        if (!String(e.message).includes("429")) throw e;
        await sleep(30_000);
      }
    }
  };
  let tabs = [];
  await sleep(30_000);
  for (const [n, [id]] of ordered.entries()) {
    await page.goto(`${APP_BASE_URL}/dashboards/${id}`);
    await page.waitForSelector(CONTENT_READY, { timeout: 30_000 }).catch(() => {});
    // The tab is saved a moment after the page settles: wait until the server lists it before the next visit.
    for (let attempt = 0; attempt < 8; attempt++) {
      await sleep(6000);
      tabs = await savedTabs();
      if (tabs.length === n + 1) break;
    }
    await sleep(PACE_MS);
    console.log(
      `  tab primed ${n + 1}/${ordered.length}: server holds ${tabs.length} tab(s), page ${page.url()}`,
    );
  }
  await ctx.close();
  if (JSON.stringify(tabs) !== JSON.stringify(wanted))
    throw new Error(
      `the saved tab strip is ${JSON.stringify(tabs)}, expected ${JSON.stringify(wanted)}`,
    );
  console.log(`  tab strip primed: ${tabs.length} tabs in case order`);
}

/** D7a: HEL-1715's banner is a flow row for an unverified user; a verified user never sees it. Dismiss, then require it gone. */
export async function dismissBanner(page, label) {
  const dismiss = page.locator(".email-verification-banner__dismiss");
  if (await dismiss.count()) await dismiss.click();
  await page
    .locator(".email-verification-banner")
    .waitFor({ state: "detached", timeout: 10_000 })
    .catch(() => {});
  if (await page.locator(".email-verification-banner").count())
    throw new Error(`${label}: the verification banner is still on the page; refusing to save`);
}

/**
 * HEL-2028 draws adjacent panels that share a title as ONE story block (`.panel-grid-card.story-card`), on by default.
 * A board that does that no longer holds four panel items in the shared layout, so it is refused, not worked around.
 * Returns the number of story blocks on the page.
 */
export async function storyBlockCount(page) {
  return page.locator(".story-card").count();
}

/**
 * The resting state a user sees when the pointer is elsewhere: no panel is hovered or holds focus, so every panel's
 * action row (refresh, expand, more) is at opacity 0. The pointer must already be parked off the board, and the
 * action row's opacity transition needs time to finish before this runs.
 */
export async function assertResting(page, label) {
  const state = await page.$$eval(".panel-grid-card", (cards) => ({
    shown: cards.flatMap((c, i) => {
      const actions = c.querySelector(".panel-grid-card__actions");
      return actions && c.ownerDocument.defaultView.getComputedStyle(actions).opacity !== "0"
        ? [i]
        : [];
    }),
    focused: cards.filter((c) => c.matches(":focus-within")).length,
  }));
  if (state.shown.length || state.focused)
    throw new Error(
      `${label}: panel(s) ${JSON.stringify(state.shown)} show hover or focus controls (${state.focused} focused); refusing to save`,
    );
}

/** D3 + D4: the URL id, the active tab, the page heading, the six tabs in order, and no changed-dot. */
export async function assertDashboard(page, id, name, label, ordered) {
  await page.waitForSelector(CONTENT_READY, { timeout: 30_000 }).catch(() => {});
  // The grid mounts its panels as their data arrives: give all four a bounded time to appear before judging.
  let cards = await page.$$(CARDS);
  for (let attempt = 0; attempt < 20 && cards.length !== 4; attempt++) {
    await sleep(1000);
    cards = await page.$$(CARDS);
  }
  const heading = (await page.locator("h1.app-content__sr-heading").first().textContent()) ?? "";
  const tabs = await page.$$eval('[role="tab"]', (els) =>
    els.map((e) => ({
      id: e.getAttribute("data-tab-id"),
      selected: e.getAttribute("aria-selected") === "true",
      name: e.querySelector(".dashboard-tab__name")?.textContent?.trim() ?? "",
    })),
  );
  const dots = await page.locator(".dashboard-tab__dot").count();
  const problems = [];
  if (!page.url().includes(`/dashboards/${id}`)) problems.push(`url ${page.url()}`);
  if (cards.length !== 4) problems.push(`${cards.length} panels, expected 4`);
  const stories = await storyBlockCount(page);
  if (stories) problems.push(`${stories} story block(s): same-title panels were merged`);
  if (!heading.includes(name)) problems.push(`heading "${heading}" lacks "${name}"`);
  if (JSON.stringify(tabs.map((t) => t.id)) !== JSON.stringify(ordered.map(([i]) => i)))
    problems.push(
      `tab strip ${JSON.stringify(tabs.map((t) => t.name))}, expected the six cases in order`,
    );
  if (tabs.find((t) => t.selected)?.id !== id)
    problems.push("the active tab is not this dashboard");
  if (tabs.find((t) => t.id === id)?.name !== name) problems.push("the active tab's name differs");
  if (dots) problems.push(`${dots} changed-dot(s) on the tab strip`);
  if (problems.length)
    throw new Error(
      `${label}: not the expected "${name}" dashboard (${problems.join("; ")}); refusing to save a wrong capture`,
    );
}
