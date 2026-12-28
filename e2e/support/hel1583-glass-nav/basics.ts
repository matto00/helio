import { expect, type APIRequestContext, type Page } from "@playwright/test";
import { registerAndLogin } from "../auth";
import { settleTransitions } from "../settleTransitions";

// Shared by the parts of the HEL-1583 spec (split by HEL-1778); moved verbatim from the original spec file.
export const AUTH = {
  prefix: "hel1583b",
  displayName: "HEL-1583 B",
  domain: "example.com",
} as const;
export const CSRF = { "X-Helio-Requested-With": "1" };
export const THEMES = ["light", "dark"] as const;
export const NAV = "nav[aria-label='Primary']";

export async function setTheme(page: Page, theme: string) {
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
}

export async function openAt(
  page: Page,
  request: APIRequestContext,
  width: number,
  theme: string,
  label: string,
  path = "/dashboards",
) {
  await page.setViewportSize({ width, height: 800 });
  await setTheme(page, theme);
  await registerAndLogin(page, request, { ...AUTH, label, isolate: true });
  await page.goto(path);
  await expect(page.locator(".bottom-nav")).toBeVisible();
  await settleNav(page);
}

export async function settleNav(page: Page) {
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
  await settleTransitions(page, 2000);
}

export interface Box {
  left: number;
  right: number;
  top: number;
  bottom: number;
  width: number;
  height: number;
}

/** Geometry of the nav, its tabs, lozenges, labels and icons, all from rendered boxes. */
export async function navGeometry(page: Page) {
  return page.evaluate(() => {
    const box = (el: Element): Box => {
      const r = el.getBoundingClientRect();
      return {
        left: r.left,
        right: r.right,
        top: r.top,
        bottom: r.bottom,
        width: r.width,
        height: r.height,
      };
    };
    const nav = document.querySelector<HTMLElement>(".bottom-nav")!;
    const style = getComputedStyle(nav);
    const navBox = box(nav);
    const inset = {
      left: parseFloat(style.borderLeftWidth) + parseFloat(style.paddingLeft),
      right: parseFloat(style.borderRightWidth) + parseFloat(style.paddingRight),
    };
    const tabs = Array.from(nav.querySelectorAll<HTMLElement>(".bottom-nav__tab")).map((t) => {
      const label = t.querySelector<HTMLElement>(".bottom-nav__label")!;
      const labelStyle = getComputedStyle(label);
      return {
        name: t.getAttribute("aria-label")!,
        active: t.classList.contains("bottom-nav__tab--active"),
        current: t.getAttribute("aria-current"),
        tab: box(t),
        lozenge: box(t.querySelector(".bottom-nav__lozenge")!),
        label: box(label),
        icon: box(t.querySelector(".bottom-nav__icon")!),
        labelOpacity: parseFloat(labelStyle.opacity),
        labelScrollWidth: label.scrollWidth,
        labelClientWidth: label.clientWidth,
        labelColor: labelStyle.color,
      };
    });
    return {
      nav: navBox,
      content: { left: navBox.left + inset.left, right: navBox.right - inset.right },
      tabs,
    };
  });
}
