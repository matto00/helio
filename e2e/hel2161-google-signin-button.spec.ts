import { expect, test, type Page } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import {
  FONT_ASSET,
  PAGES,
  SELECTOR,
  THEMES,
  VIEWPORTS,
  boxes,
  fontsSettled,
  measure,
  mockGoogle,
  renderedFaces,
  pinTheme,
  type Theme,
} from "./support/hel2161-google-button";

// HEL-2161: the sign-in pages' Google button follows Google's branding guidelines (design.md "Guideline text relied
// on"). No Google account, no registration: the start request is mocked and the consent host is stubbed, so nothing
// reaches Google. Screenshots go to the gitignored e2e-evidence/HEL-2161/.

const GOOGLE = {
  light: {
    bg: "rgb(255, 255, 255)",
    border: "rgb(116, 119, 117)",
    text: "rgb(31, 31, 31)",
    logo: "google-g-light",
  },
  dark: {
    bg: "rgb(19, 19, 20)",
    border: "rgb(142, 145, 143)",
    text: "rgb(227, 227, 227)",
    logo: "google-g-dark",
  },
} satisfies Record<Theme, { bg: string; border: string; text: string; logo: string }>;

async function open(page: Page, path: string, theme: Theme) {
  await pinTheme(page, theme);
  const google = await mockGoogle(page);
  await page.goto(path, { waitUntil: "domcontentloaded" });
  await expect(page.locator(SELECTOR)).toBeVisible();
  await fontsSettled(page);
  return google;
}

async function shot(page: Page, name: string) {
  await page.screenshot({ path: evidencePath("HEL-2161", `${name}.png`), fullPage: true });
}

for (const pg of PAGES) {
  for (const vp of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`${pg.name} ${vp.name}px ${theme}: Google's specified button`, async ({ page }) => {
        await page.setViewportSize({ width: vp.width, height: vp.height });
        await open(page, pg.path, theme);
        const g = GOOGLE[theme];
        const m = await measure(page);
        expect(m.bg).toBe(g.bg);
        expect(m.borderColor).toBe(g.border);
        expect(m.borderWidth).toBe("1px");
        expect(m.borderStyle).toBe("solid");
        expect(m.color).toBe(g.text);
        expect(m.fontSize).toBe("14px");
        expect(m.lineHeight).toBe("20px");
        expect(m.fontWeight).toBe("500");
        expect(m.fontFamily.startsWith('"Google Sans"')).toBe(true);
        expect(m.radius).toBe("4px");
        expect(m.height).toBeGreaterThanOrEqual(m.submitHeight - 0.01);
        expect(m.logoW).toBeCloseTo(20, 1);
        expect(m.logoH).toBeCloseTo(20, 1);
        expect(m.logoImage).toContain(g.logo);
        expect(m.gap).toBeCloseTo(10, 1);
        expect(m.leftSpace).toBeGreaterThanOrEqual(12);
        expect(m.rightSpace).toBeGreaterThanOrEqual(12);
        expect(m.clipped).toBe(false);
        // the Google Sans web face is the one actually rendered
        const faces = await renderedFaces(page);
        expect(faces.some((f) => f.isCustomFont && /Google Sans/.test(f.familyName))).toBe(true);
        await shot(page, `${pg.name}-${vp.name}-${theme}`);
      });
    }
  }
}

test("the logo is a PNG served from the app's own origin and decodes at Google's size", async ({
  page,
  baseURL,
}) => {
  await open(page, "/login", "light");
  const info = await page.evaluate(async (sel) => {
    const logo = document.querySelector(`${sel} .google-signin-btn__logo`) as HTMLElement;
    const url = /url\("?([^")]+)"?\)/.exec(getComputedStyle(logo).backgroundImage)?.[1] ?? "";
    const img = new Image();
    img.src = url;
    await img.decode();
    return { url, w: img.naturalWidth, h: img.naturalHeight, origin: location.origin };
  }, SELECTOR);
  expect(new URL(info.url, baseURL).origin).toBe(info.origin);
  expect([info.w, info.h]).toEqual([160, 160]);
});

test("with the web font blocked the button keeps its height and the logo barely moves", async ({
  page,
}) => {
  await open(page, "/login", "light");
  const loaded = { boxes: await boxes(page), faces: await renderedFaces(page) };
  expect(loaded.faces.some((f) => f.isCustomFont && /Google Sans/.test(f.familyName))).toBe(true);

  const blocked = await page.context().newPage();
  await blocked.route(
    (url) => url.href.includes(FONT_ASSET),
    (route) => route.abort(),
  );
  await pinTheme(blocked, "light");
  await mockGoogle(blocked);
  await blocked.goto("/login", { waitUntil: "domcontentloaded" });
  await expect(blocked.locator(SELECTOR)).toBeVisible();
  await fontsSettled(blocked);
  const fallback = { boxes: await boxes(blocked), faces: await renderedFaces(blocked) };
  // each run is shown to have used a different face, so the comparison cannot pass vacuously
  expect(fallback.faces.some((f) => /Google Sans/.test(f.familyName))).toBe(false);
  expect(
    fallback.faces.some((f) => /Arial|Liberation Sans|Arimo|Helvetica/.test(f.familyName)),
  ).toBe(true);
  expect(Math.abs(fallback.boxes.btnH - loaded.boxes.btnH)).toBeLessThan(0.5);
  // Chromium on Linux lays a local() face out with whole-pixel hinted advances (the label measures 143px in Google
  // Sans and 139px in the fallback at every size-adjust from 104% to 109%; the advance-width arithmetic gives
  // 142.66 vs 142.98), so the centred logo moves by half of that: 2px here, 0.16px where positioning is subpixel.
  // The bound is that measured rounding, not the arithmetic; the height and the vertical position must still match.
  expect(Math.abs(fallback.boxes.logoX - loaded.boxes.logoX)).toBeLessThanOrEqual(2);
  expect(Math.abs(fallback.boxes.logoY - loaded.boxes.logoY)).toBeLessThanOrEqual(1);
  expect(Math.abs(fallback.boxes.labelW - loaded.boxes.labelW)).toBeLessThanOrEqual(4);
  expect(fallback.boxes.labelH).toBe(loaded.boxes.labelH);
});

for (const theme of THEMES) {
  test(`under font-src 'self'; img-src 'self' nothing the button needs is blocked (${theme})`, async ({
    page,
  }) => {
    await page.route("**/*", async (route) => {
      if (route.request().resourceType() !== "document") return route.fallback();
      const res = await route.fetch();
      await route.fulfill({
        response: res,
        headers: { ...res.headers(), "content-security-policy": "font-src 'self'; img-src 'self'" },
      });
    });
    await page.addInitScript(() => {
      (window as unknown as { __csp: string[] }).__csp = [];
      document.addEventListener("securitypolicyviolation", (e) =>
        (window as unknown as { __csp: string[] }).__csp.push(e.blockedURI),
      );
    });
    await open(page, "/login", theme);
    await page.waitForLoadState("load");
    const violations = await page.evaluate(() => (window as unknown as { __csp: string[] }).__csp);
    expect(violations.filter((v) => /google-sans|google-g-/.test(v))).toEqual([]);
    const faces = await renderedFaces(page);
    expect(faces.some((f) => f.isCustomFont && /Google Sans/.test(f.familyName))).toBe(true);
    const logoOk = await page.evaluate(async (sel) => {
      const logo = document.querySelector(`${sel} .google-signin-btn__logo`) as HTMLElement;
      const url = /url\("?([^")]+)"?\)/.exec(getComputedStyle(logo).backgroundImage)?.[1] ?? "";
      const img = new Image();
      img.src = url;
      await img.decode();
      return img.naturalWidth;
    }, SELECTOR);
    expect(logoOk).toBe(160);
  });
}

test("keyboard focus shows the app's ring, the same one the submit button gets", async ({
  page,
}) => {
  await open(page, "/login", "light");
  const ring = () =>
    page.evaluate(() => {
      const cs = getComputedStyle(document.activeElement as Element);
      return `${cs.outlineStyle} ${cs.outlineWidth} ${cs.outlineColor} ${cs.outlineOffset}`;
    });
  for (let i = 0; i < 10; i++) {
    await page.keyboard.press("Tab");
    if (await page.locator(".auth-submit").evaluate((el) => el === document.activeElement)) break;
  }
  await expect(page.locator(".auth-submit")).toBeFocused();
  const submitRing = await ring();
  await page.keyboard.press("Tab");
  await expect(page.locator(SELECTOR)).toBeFocused();
  const googleRing = await ring();
  expect(googleRing).toBe(submitRing);
  expect(googleRing).not.toContain(" 0px ");
});

for (const pg of PAGES) {
  test(`${pg.name}: a click is pending at once and sends exactly one start request`, async ({
    page,
  }) => {
    const google = await open(page, pg.path, "light");
    await page.locator(SELECTOR).click();
    await expect(page.locator(SELECTOR)).toBeDisabled();
    await expect.poll(() => page.url()).toContain("accounts.google.com");
    expect(google.starts()).toBe(1);
  });
}

test.describe("200% zoom and long text", () => {
  test.use({ deviceScaleFactor: 2 });
  for (const w of [195, 640]) {
    test(`${w} css px (200% of ${w * 2}px): no clipping, fixed logo and padding`, async ({
      page,
    }) => {
      await page.setViewportSize({ width: w, height: 700 });
      await open(page, "/login", "dark");
      const m = await measure(page);
      expect(m.clipped).toBe(false);
      expect(m.logoW).toBeCloseTo(20, 1);
      expect(m.logoH).toBeCloseTo(20, 1);
      expect(m.leftSpace).toBeGreaterThanOrEqual(12);
      expect(m.rightSpace).toBeGreaterThanOrEqual(12);
      await shot(page, `zoom200-${w * 2}-dark`);

      await page.evaluate((sel) => {
        const label = document.querySelector(`${sel} .google-signin-btn__label`) as HTMLElement;
        label.textContent = "Continue with Google ".repeat(6).trim();
      }, SELECTOR);
      const long = await measure(page);
      expect(long.clipped).toBe(false);
      expect(long.height).toBeGreaterThan(m.height);
      expect(long.logoW).toBeCloseTo(20, 1);
      expect(long.logoH).toBeCloseTo(20, 1);
      expect(long.leftSpace).toBeGreaterThanOrEqual(12);
      expect(long.rightSpace).toBeGreaterThanOrEqual(12);
      await shot(page, `longtext-${w * 2}-dark`);
    });
  }
});
