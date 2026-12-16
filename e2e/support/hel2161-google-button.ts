import type { Page } from "@playwright/test";

// HEL-2161 helpers: the Google sign-in button's measurements, kept out of the spec so both stay small.

export const SELECTOR = ".google-signin-btn";
export const START_PATH = "**/api/auth/google/start";
export const FONT_ASSET = "google-sans-medium-ascii";
export const LOGO_ASSET = /google-g-(light|dark)/;
export const PAGES = [
  { name: "login", path: "/login" },
  { name: "register", path: "/register" },
] as const;
export const VIEWPORTS = [
  { name: "390", width: 390, height: 844 },
  { name: "1280", width: 1280, height: 800 },
] as const;
export const THEMES = ["light", "dark"] as const;
export type Theme = (typeof THEMES)[number];

/** Pins the app theme before the app boots (the ThemeProvider reads `helio-theme`). */
export async function pinTheme(page: Page, theme: Theme): Promise<void> {
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
}

/** Mocks the start request (never reaches Google) and stubs the consent host. Returns the start-request count. */
export async function mockGoogle(page: Page): Promise<{ starts: () => number }> {
  let count = 0;
  await page.route(START_PATH, async (route) => {
    count += 1;
    // Slow enough that the pending state is observable before the page leaves for the (stubbed) consent host.
    await new Promise((resolve) => setTimeout(resolve, 600));
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        authorizationUrl: "https://accounts.google.com/o/oauth2/v2/auth?state=hel2161",
      }),
    });
  });
  await page.route("https://accounts.google.com/**", (route) =>
    route.fulfill({ status: 200, contentType: "text/html", body: "<title>blocked</title>" }),
  );
  return { starts: () => count };
}

export interface Measures {
  bg: string;
  color: string;
  borderColor: string;
  borderWidth: string;
  borderStyle: string;
  radius: string;
  fontSize: string;
  lineHeight: string;
  fontWeight: string;
  fontFamily: string;
  height: number;
  submitHeight: number;
  logoW: number;
  logoH: number;
  logoImage: string;
  gap: number;
  leftSpace: number;
  rightSpace: number;
  clipped: boolean;
}

/** Everything the guideline rules are asserted on, read in the page. */
export async function measure(page: Page): Promise<Measures> {
  return page.evaluate((sel) => {
    const btn = document.querySelector(sel) as HTMLElement;
    const logo = btn.querySelector(".google-signin-btn__logo") as HTMLElement;
    const label = btn.querySelector(".google-signin-btn__label") as HTMLElement;
    const submit = document.querySelector(".auth-submit") as HTMLElement;
    const cs = getComputedStyle(btn);
    const b = btn.getBoundingClientRect();
    const l = logo.getBoundingClientRect();
    const t = label.getBoundingClientRect();
    return {
      bg: cs.backgroundColor,
      color: cs.color,
      borderColor: cs.borderTopColor,
      borderWidth: cs.borderTopWidth,
      borderStyle: cs.borderTopStyle,
      radius: cs.borderTopLeftRadius,
      fontSize: cs.fontSize,
      lineHeight: cs.lineHeight,
      fontWeight: cs.fontWeight,
      fontFamily: cs.fontFamily,
      height: b.height,
      submitHeight: submit.getBoundingClientRect().height,
      logoW: l.width,
      logoH: l.height,
      logoImage: getComputedStyle(logo).backgroundImage,
      gap: t.left - l.right,
      leftSpace: l.left - b.left,
      rightSpace: b.right - t.right,
      clipped:
        btn.scrollWidth > btn.clientWidth ||
        btn.scrollHeight > btn.clientHeight ||
        t.left < b.left ||
        t.right > b.right ||
        t.top < b.top ||
        t.bottom > b.bottom,
    };
  }, SELECTOR);
}

/** The platform fonts Chromium actually laid the label out with (CDP), so a fallback is never mistaken for the web face. */
export async function renderedFaces(
  page: Page,
): Promise<{ familyName: string; isCustomFont: boolean }[]> {
  const cdp = await page.context().newCDPSession(page);
  try {
    await cdp.send("DOM.enable");
    await cdp.send("CSS.enable");
    const { root } = await cdp.send("DOM.getDocument", { depth: 0 });
    const { nodeId } = await cdp.send("DOM.querySelector", {
      nodeId: root.nodeId,
      selector: `${SELECTOR} .google-signin-btn__label`,
    });
    const { fonts } = await cdp.send("CSS.getPlatformFontsForNode", { nodeId });
    return fonts.map((f) => ({ familyName: f.familyName, isCustomFont: f.isCustomFont }));
  } finally {
    await cdp.detach();
  }
}

/** Waits until the label's font has finished loading or failed (so both runs are measured settled). */
export async function fontsSettled(page: Page): Promise<void> {
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
}

/** Box of the logo and button in the page, for the blocked-font comparison. */
export async function boxes(page: Page): Promise<{
  btnH: number;
  logoX: number;
  logoY: number;
  labelW: number;
  labelH: number;
}> {
  return page.evaluate((sel) => {
    const btn = document.querySelector(sel) as HTMLElement;
    const logo = btn.querySelector(".google-signin-btn__logo") as HTMLElement;
    const label = btn.querySelector(".google-signin-btn__label") as HTMLElement;
    const b = btn.getBoundingClientRect();
    return {
      btnH: b.height,
      // relative to the button, so a page that sits at a slightly different offset cannot move the measurement
      logoX: logo.getBoundingClientRect().x - b.x,
      logoY: logo.getBoundingClientRect().y - b.y,
      labelW: label.getBoundingClientRect().width,
      labelH: label.getBoundingClientRect().height,
    };
  }, SELECTOR);
}
