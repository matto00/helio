import { expect, test, type Locator, type Page } from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { setUserTierForTest } from "./support/historySeed";
import { loginThenIsolate } from "./support/isolateLivePage";

// HEL-2063: the composer's Send button is whole, inside its visible container and tappable at phone widths, in the
// quick-launcher overlay and on /chat. Geometry only: no message is ever sent, so no model key is needed.
// The 1280 px same-row test and the /chat tests are GUARDS if they pass on main (see measurements.md); the launcher
// containment tests are the red-first proof.

const THEMES = ["light", "dark"] as const;
const PHONE_WIDTHS = [375, 390, 768] as const;
const EPS = 1;

interface Box {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

const toBox = (b: { x: number; y: number; width: number; height: number }): Box => ({
  left: b.x,
  top: b.y,
  right: b.x + b.width,
  bottom: b.y + b.height,
});

function inside(inner: Box, outer: Box): boolean {
  return (
    inner.left >= outer.left - EPS &&
    inner.top >= outer.top - EPS &&
    inner.right <= outer.right + EPS &&
    inner.bottom <= outer.bottom + EPS
  );
}

/** The visible box of the nearest ancestor of `el` that clips (overflow other than visible), else the viewport. */
async function clipBox(el: Locator): Promise<{ box: Box; tag: string }> {
  return el.evaluate((node) => {
    let p = node.parentElement;
    while (p !== null) {
      const cs = getComputedStyle(p);
      if (cs.overflowX !== "visible" || cs.overflowY !== "visible") {
        const r = p.getBoundingClientRect();
        // The padding box is what clips.
        return {
          tag: `${p.tagName.toLowerCase()}.${p.className}`,
          box: {
            left: r.left + p.clientLeft,
            top: r.top + p.clientTop,
            right: r.left + p.clientLeft + p.clientWidth,
            bottom: r.top + p.clientTop + p.clientHeight,
          },
        };
      }
      p = p.parentElement;
    }
    return { tag: "viewport", box: { left: 0, top: 0, right: innerWidth, bottom: innerHeight } };
  });
}

async function newBetaUser(page: Page, request: Parameters<typeof registerUser>[0], label: string) {
  const credentials = await registerUser(request, {
    prefix: "hel2063",
    label,
    displayName: "HEL-2063",
    logEmail: false,
  });
  const id = await currentUserId(request);
  setUserTierForTest(id, "beta");
  await loginThenIsolate(page, credentials);
}

async function openThemed(page: Page, path: string, theme: string): Promise<void> {
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(path);
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await page.evaluate(() => document.fonts.ready);
}

async function openLauncher(page: Page): Promise<Locator> {
  const dialog = page.getByRole("dialog", { name: "Assistant conversation" });
  await expect(async () => {
    await page.keyboard.press("Control+j");
    await expect(dialog).toBeVisible({ timeout: 1500 });
  }).toPass({ timeout: 12_000 });
  // ModelPicker renders nothing until the model list loads; measuring before that hides the overflow it causes.
  await expect(dialog.locator(".model-picker")).toBeVisible();
  return dialog;
}

async function expectSendWhole(
  page: Page,
  send: Locator,
  container: Locator | null,
): Promise<void> {
  await expect(send).toBeVisible();
  // No scrollIntoView: a button that is only reachable by scrolling its clipping ancestor is a clipped button.
  const sb = toBox((await send.boundingBox())!);
  const clip = await clipBox(send);
  const viewport = page.viewportSize()!;
  const vp: Box = { left: 0, top: 0, right: viewport.width, bottom: viewport.height };
  const measured = JSON.stringify({ send: sb, clip, viewport });
  expect(inside(sb, clip.box), `inside clipping ancestor ${measured}`).toBe(true);
  expect(inside(sb, vp), `inside viewport ${measured}`).toBe(true);
  if (container !== null) {
    const cb = toBox((await container.boundingBox())!);
    expect(inside(sb, cb), `inside dialog ${measured}`).toBe(true);
  }
  expect(sb.bottom - sb.top, "44 px touch target").toBeGreaterThanOrEqual(44 - EPS);
  const hit = await send.evaluate((el) => {
    const r = el.getBoundingClientRect();
    const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    return top !== null && (top === el || el.contains(top));
  });
  expect(hit, "element at the button's centre is Send").toBe(true);
}

for (const theme of THEMES) {
  for (const width of PHONE_WIDTHS) {
    test(`quick launcher Send is whole and tappable at ${width}px (${theme})`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize({ width, height: 844 });
      await newBetaUser(page, request, `l${width}${theme}`);
      await openThemed(page, "/home", theme);
      const dialog = await openLauncher(page);
      const send = dialog.getByRole("button", { name: "Send" });
      await expectSendWhole(page, send, dialog);
    });
  }

  // The same containment on the full-page composer (red on main through the card assertion).
  test(`/chat Send is whole and tappable at 390px (${theme})`, async ({ page, request }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await newBetaUser(page, request, `c${theme}`);
    await openThemed(page, "/chat", theme);
    await expect(page.locator(".model-picker")).toBeVisible();
    const send = page.getByRole("button", { name: "Send" });
    // On main Send also overflowed its card here; assert containment in the card too.
    await expectSendWhole(page, send, page.locator(".active-conversation-panel").first());
  });
}

// GUARD: desktop layout unchanged, picker and Send share a row.
test("quick launcher picker and Send share one row at 1280px", async ({ page, request }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await newBetaUser(page, request, "desktop");
  await openThemed(page, "/home", "light");
  const dialog = await openLauncher(page);
  const picker = dialog.locator(".model-picker");
  await expect(picker).toBeVisible();
  const send = toBox((await dialog.getByRole("button", { name: "Send" }).boundingBox())!);
  const pb = toBox((await picker.boundingBox())!);
  expect(
    Math.min(send.bottom, pb.bottom) - Math.max(send.top, pb.top),
    "vertical overlap of picker and Send",
  ).toBeGreaterThan(0);
});
