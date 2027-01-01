import { expect, type Locator } from "@playwright/test";
import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
} from "../apiRequestCounter";
import { EPS } from "./seed";

interface Geometry {
  dialog: { scrollHeight: number; clientHeight: number; contentBottom: number };
  body: { scrollHeight: number; clientHeight: number; contentBottom: number };
}

/** Waits for every finite, time-based animation (the modal's open animation scales the dialog, which skews rects
 *  mid-flight). A scroll-driven animation (the panel scroll-fade mask, `animation-timeline: scroll(self)`, on every
 *  panel body inside Inspect and the fullscreen dialog) has one iteration but is driven by a scroll offset, not by the
 *  clock: it never reports `finished` while its scroller sits short of the end, so it is not something to wait for. */
export async function settleAnimations(dialog: Locator): Promise<void> {
  await dialog.page().evaluate(async () => {
    const finite = document
      .getAnimations()
      .filter(
        (a) =>
          a.timeline === document.timeline && a.effect?.getComputedTiming().iterations !== Infinity,
      );
    await Promise.all(finite.map((a) => a.finished.catch(() => undefined)));
  });
}

export async function measure(dialog: Locator): Promise<Geometry> {
  await settleAnimations(dialog);
  return dialog.evaluate((dlg: HTMLElement) => {
    const inner = dlg.querySelector(".ui-modal__inner") as HTMLElement;
    const body = dlg.querySelector(".ui-modal__body") as HTMLElement;
    const last = body.lastElementChild as HTMLElement | null;
    const dr = dlg.getBoundingClientRect();
    const br = body.getBoundingClientRect();
    const inFlowBottom = (el: HTMLElement | null) => {
      // The last child that is in flow (the injected span is absolute, so it is skipped).
      let e = el;
      while (e && getComputedStyle(e).position === "absolute") {
        e = e.previousElementSibling as HTMLElement | null;
      }
      return e ? e.getBoundingClientRect().bottom : br.top;
    };
    return {
      dialog: {
        scrollHeight: dlg.scrollHeight,
        clientHeight: dlg.clientHeight,
        contentBottom: inner.getBoundingClientRect().bottom - dr.top + dlg.scrollTop,
      },
      body: {
        scrollHeight: body.scrollHeight,
        clientHeight: body.clientHeight,
        contentBottom:
          inFlowBottom(last) -
          br.top +
          body.scrollTop +
          parseFloat(getComputedStyle(body).paddingBottom),
      },
    };
  });
}

interface AbsChild {
  el: string;
  position: string;
  containingBlock: string;
  hidden: boolean;
  rect: { top: number; left: number; width: number; height: number };
}

/** Every `position: absolute|fixed` descendant of the body, with its containing block and whether it is hidden. */
export async function listPositioned(dialog: Locator): Promise<AbsChild[]> {
  return dialog.evaluate((dlg: HTMLElement) => {
    const body = dlg.querySelector(".ui-modal__body") as HTMLElement;
    const out: AbsChild[] = [];
    for (const e of Array.from(body.querySelectorAll<HTMLElement>("*"))) {
      if (e.hasAttribute("data-hel1774-hidden") || e.hasAttribute("data-hel1774-spacer")) continue;
      const cs = getComputedStyle(e);
      if (cs.position !== "absolute" && cs.position !== "fixed") continue;
      let cb = "dialog";
      for (let a = e.parentElement; a && a !== dlg; a = a.parentElement) {
        if (getComputedStyle(a).position === "static") continue;
        cb =
          a === body ? "body" : `${a.tagName.toLowerCase()}.${String(a.className).split(" ")[0]}`;
        break;
      }
      const r = e.getBoundingClientRect();
      const clipped = cs.clip !== "auto" && cs.clip !== "";
      out.push({
        el: `${e.tagName.toLowerCase()}.${String(e.className).split(" ")[0]}`,
        position: cs.position,
        containingBlock: cb,
        hidden: clipped || (r.width <= 1 && r.height <= 1) || cs.opacity === "0",
        rect: { top: r.top, left: r.left, width: r.width, height: r.height },
      });
    }
    return out;
  });
}

/** Makes the body overflow with an in-flow spacer, then appends one `.sr-only` span as its LAST child. */
export async function injectHidden(dialog: Locator): Promise<void> {
  await dialog.evaluate((dlg: HTMLElement) => {
    const body = dlg.querySelector(".ui-modal__body") as HTMLElement;
    const spacer = document.createElement("div");
    spacer.setAttribute("data-hel1774-spacer", "");
    spacer.style.height = `${Math.max(body.clientHeight, window.innerHeight) * 2}px`;
    body.appendChild(spacer);
    const span = document.createElement("span");
    span.className = "sr-only";
    span.setAttribute("data-hel1774-hidden", "");
    span.textContent = "hidden helper text";
    body.appendChild(span);
    body.scrollTop = 0;
    dlg.scrollTop = 0;
  });
}

export function expectBounded(g: Geometry, what: string): void {
  // A box that fills its container (the phone step sheet's body) legitimately has scrollHeight == clientHeight above
  // its content, so the bound is the larger of the content bottom and the box's own height.
  expect(
    g.dialog.scrollHeight,
    `${what}: dialog scrollHeight ${g.dialog.scrollHeight} vs content bottom ${g.dialog.contentBottom}`,
  ).toBeLessThanOrEqual(Math.max(g.dialog.contentBottom, g.dialog.clientHeight) + EPS);
  expect(
    g.body.scrollHeight,
    `${what}: body scrollHeight ${g.body.scrollHeight} vs content bottom ${g.body.contentBottom}`,
  ).toBeLessThanOrEqual(Math.max(g.body.contentBottom, g.body.clientHeight) + EPS);
}

export const VIEWPORTS = [
  { width: 375, height: 812 },
  { width: 1280, height: 800 },
];

/** Logs the user's /api traffic and fails the test when it nears the per-user rate limit (CI defaults, no overrides). */
export async function expectUnderRateLimit(
  counter: ReturnType<typeof attachApiRequestCounter>,
  label: string,
): Promise<void> {
  await counter.settle();
  const r = counter.report();
  console.log(`[HEL-1774 api] ${label} ${counter.describe()}`);
  expect(r.count429, `${label}: ${counter.describe()}`).toBe(0);
  expect(r.maxWindow, `${label}: ${counter.describe()}`).toBeLessThanOrEqual(MAX_WINDOW_TARGET);
  expect(r.maxWindowWithBackground, label).toBeLessThanOrEqual(MAX_WINDOW_WITH_BACKGROUND);
}
