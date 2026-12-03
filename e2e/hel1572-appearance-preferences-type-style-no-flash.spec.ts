import { expect, test } from "@playwright/test";
import { registerAndLogin, TEST_PASSWORD } from "./support/auth";
import { AUTH, fontFamily, probe, setPref } from "./support/hel1572-appearance-preferences";
import { isolateLivePage } from "./support/isolateLivePage";

// HEL-1572 — Settings -> Appearance in a real browser: type style (no reload, survives a fresh browser context =
// another device, no flash of the default face), density (grid gutter + list rows), motion (Off / Full vs OS
// reduced-motion) and the accent / segment tap floor. Every test registers its own user (parallel-safe).
test.describe.configure({ mode: "parallel" });

/** Records, at DOM insertion time, the computed font-family of the first heading and WHEN each root attribute was
 *  first written relative to React's first DOM (`#root` empty or not). Installed before any page script runs. */
const PROBE = () => {
  const w = window as unknown as { __probe: Record<string, unknown> };
  w.__probe = { firstHeadingFont: null, typeStyleSetWithRootEmpty: null };
  // `document` always exists at init-script time; `<html>` may not yet, so observe the document itself.
  new MutationObserver(() => {
    const p = w.__probe;
    const root = document.documentElement;
    if (p.typeStyleSetWithRootEmpty === null && root?.hasAttribute("data-type-style")) {
      const mount = document.getElementById("root");
      p.typeStyleSetWithRootEmpty = mount === null || mount.childElementCount === 0;
    }
    if (p.firstHeadingFont === null) {
      const heading = document.querySelector("h1, h2");
      if (heading) p.firstHeadingFont = getComputedStyle(heading).fontFamily;
    }
  }).observe(document, {
    attributes: true,
    attributeFilter: ["data-type-style"],
    childList: true,
    subtree: true,
  });
};

test.describe("HEL-1572 type style", () => {
  test("no flash: cached reload applies the style before React's first DOM, and the first heading is already serif", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "flash" });
    await setPref(page.request, { typeStyle: "serif" });
    await page.goto("/dashboards"); // populates the cache via ThemeProvider
    await expect(page.locator("html")).toHaveAttribute("data-type-style", "serif");

    await page.addInitScript(PROBE);
    await page.reload();
    await expect(page.locator("html")).toHaveAttribute("data-type-style", "serif");
    await expect(page.locator("h1, h2").first()).toBeVisible();
    const result = await probe(page);
    expect(
      result.typeStyleSetWithRootEmpty,
      "the attribute is written before any React DOM exists",
    ).toBe(true);
    expect(result.firstHeadingFont).toMatch(/^Fraunces/);
  });

  test("no flash: first heading is serif on a new device (no cache) too", async ({
    page,
    request,
    browser,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "flash-new" });
    await setPref(page.request, { typeStyle: "serif" });
    const ctx = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const other = await ctx.newPage();
    await other.addInitScript(PROBE);
    // The signed-out login page has default-face headings by design; only the AUTHENTICATED headings are the claim.
    // HEL-1578: sign-in now lands on Home, whose first h1/h2 is the visually hidden shell heading (body face) and
    // eyebrow labels (mono), not a heading-face element. The claim is about the first authenticated heading of the
    // page the user lands on, so this device deep-links to the dashboard view (signed out, it is sent to /login and
    // back); Home's own heading-face text is covered by the next test.
    await other.goto("/dashboards");
    await other.waitForURL(/\/login/);
    await other.fill("#email", creds.email);
    await other.fill("#password", TEST_PASSWORD);
    await other.evaluate(() => {
      (
        window as unknown as { __probe: { firstHeadingFont: string | null } }
      ).__probe.firstHeadingFont = null;
    });
    await other.click("button[type=submit]");
    await other.waitForURL("/dashboards");
    await expect(other.locator("html")).toHaveAttribute("data-type-style", "serif");
    await expect(other.locator("h1, h2").first()).toBeVisible();
    const result = await probe(other);
    // The probe resets per document; assert on the post-login document's first authenticated heading.
    expect(result.firstHeadingFont).toMatch(/^Fraunces/);
    await ctx.close();
  });

  test("no flash: Home's opening sentence is serif on a new device (no cache) after sign-in (HEL-1578)", async ({
    page,
    request,
    browser,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "flash-home" });
    await setPref(page.request, { typeStyle: "serif" });
    const ctx = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const other = await ctx.newPage();
    await other.goto("/login");
    await other.fill("#email", creds.email);
    await other.fill("#password", TEST_PASSWORD);
    await other.click("button[type=submit]");
    await other.waitForURL("/home");
    await expect(other.locator("html")).toHaveAttribute("data-type-style", "serif");
    expect(await fontFamily(other, ".home-opening__sentence")).toMatch(/^Fraunces/);
    await ctx.close();
  });

  test("probe sensitivity (negative control): the heading probe FAILS when the server value is withheld", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "neg-heading" });
    await setPref(page.request, { typeStyle: "serif" });
    await isolateLivePage(page);
    await page.route("**/api/auth/me", async (route) => {
      const response = await route.fetch();
      const body = await response.json();
      if (body.preferences) delete body.preferences.typeStyle;
      await route.fulfill({ response, json: body });
    });
    await page.addInitScript(PROBE);
    await page.goto("/dashboards");
    await expect(page.locator("h1, h2").first()).toBeVisible();
    const result = await probe(page);
    expect(result.firstHeadingFont).not.toMatch(/^Fraunces/);
  });

  test("probe sensitivity (negative control): with the pre-paint script stripped, the attribute lands only after React's first DOM", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "neg-prepaint" });
    await setPref(page.request, { typeStyle: "serif" });
    await page.goto("/dashboards");
    await expect(page.locator("html")).toHaveAttribute("data-type-style", "serif"); // cache primed
    await page.route("**/*", async (route) => {
      const request = route.request();
      if (request.resourceType() !== "document") return route.continue();
      const response = await route.fetch();
      // String slicing, not a regex over tags: cut the inline pre-paint script (the one holding the IIFE).
      const text = await response.text();
      const marker = text.indexOf("(function ()");
      const start = text.lastIndexOf("<script", marker);
      const end = text.indexOf(">", text.indexOf("</script", marker)) + 1;
      expect(marker, "inline pre-paint script present in app.html").toBeGreaterThan(-1);
      const html = text.slice(0, start) + text.slice(end);
      await route.fulfill({ response, body: html });
    });
    await page.addInitScript(PROBE);
    await page.goto("/dashboards");
    await expect(page.locator("html")).toHaveAttribute("data-type-style", "serif");
    const result = await probe(page);
    expect(result.typeStyleSetWithRootEmpty).toBe(false);
  });
});
