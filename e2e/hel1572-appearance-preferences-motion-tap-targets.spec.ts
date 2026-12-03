import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { AUTH } from "./support/hel1572-appearance-preferences";
import { bisectHitExtent, measureBox } from "./support/touchTargetProbe";
import { assertTypeStyleActive, seedTypeStyle } from "./support/typeStyle";
import { waitForWebFonts } from "./support/webFonts";

// HEL-1572 — Settings -> Appearance in a real browser: type style (no reload, survives a fresh browser context =
// another device, no flash of the default face), density (grid gutter + list rows), motion (Off / Full vs OS
// reduced-motion) and the accent / segment tap floor. Every test registers its own user (parallel-safe).
test.describe.configure({ mode: "parallel" });

/** "Clipped" = a block/inline-block/flex container whose computed `text-overflow` is NOT `ellipsis` and whose TEXT is
 *  wider than its box. The text width comes from a Range over the element's contents, not `scrollWidth`: a
 *  control's `::after` hit expander overflows its box by design and must not read as clipping. Intentionally
 *  ellipsized text is excluded by definition; bare inline spans have no box of their own and are skipped. */
async function findClipped(page: Page, selectors: string[]): Promise<string[]> {
  return page.evaluate((list) => {
    const bad: string[] = [];
    for (const el of document.querySelectorAll<HTMLElement>(list.join(","))) {
      const style = getComputedStyle(el);
      if (style.display === "inline" || style.display === "none") continue;
      if (style.textOverflow === "ellipsis") continue;
      if (!el.textContent?.trim()) continue;
      // HEL-1583: the bottom nav's inactive tabs carry a deliberately collapsed label (max-width 0, opacity 0, aria-hidden), which
      // is clipped by design and invisible. Measure only text a user can see: skip any text node under an opacity-0 ancestor.
      const range = document.createRange();
      let left = Infinity;
      let right = -Infinity;
      const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        if (!node.textContent?.trim()) continue;
        let hidden = false;
        for (let up = node.parentElement; up && up !== el.parentElement; up = up.parentElement) {
          if (getComputedStyle(up).opacity === "0") hidden = true;
        }
        if (hidden) continue;
        range.selectNodeContents(node);
        const rect = range.getBoundingClientRect();
        left = Math.min(left, rect.left);
        right = Math.max(right, rect.right);
      }
      if (right - left > el.clientWidth + 1) {
        bad.push(`${el.className} "${el.textContent.trim().slice(0, 30)}"`);
      }
    }
    return bad;
  }, selectors);
}

test.describe("HEL-1572 motion", () => {
  const duration = (page: Page) =>
    page.evaluate(() => {
      const root = getComputedStyle(document.documentElement);
      const probe = document.createElement("button");
      probe.style.transition = "color var(--app-transition)";
      document.body.appendChild(probe);
      const element = getComputedStyle(probe).transitionDuration;
      probe.remove();
      return {
        quick: root.getPropertyValue("--motion-duration-quick").trim(),
        element,
      };
    });

  test("Off pins the tokens near zero; Full keeps them; no saved choice follows OS reduce-motion; explicit Full beats it", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "motion", isolate: true });
    await page.goto("/settings");
    await expect(page.locator("html")).not.toHaveAttribute("data-motion", /.*/);

    // No saved choice, OS without reduce -> Full.
    await page.emulateMedia({ reducedMotion: "no-preference" });
    expect((await duration(page)).quick).toBe("160ms");
    await expect(page.getByRole("radio", { name: "Full", checked: true })).toBeVisible();

    // No saved choice, OS reduce -> behaves as Off, and Off is shown as selected.
    await page.emulateMedia({ reducedMotion: "reduce" });
    expect((await duration(page)).quick).toBe("0.01ms");
    expect((await duration(page)).element).toBe("1e-05s");
    await expect(page.getByRole("radio", { name: "Off", checked: true })).toBeVisible();

    // An explicit Full beats the OS setting.
    await page.getByRole("radio", { name: "Full" }).click();
    await expect(page.locator("html")).toHaveAttribute("data-motion", "full");
    expect((await duration(page)).quick).toBe("160ms");
    expect((await duration(page)).element).toBe("0.16s");

    // Off with the OS NOT asking for reduce.
    await page.emulateMedia({ reducedMotion: "no-preference" });
    await page.getByRole("radio", { name: "Off" }).click();
    await expect(page.locator("html")).toHaveAttribute("data-motion", "off");
    expect((await duration(page)).quick).toBe("0.01ms");
    expect((await duration(page)).element).toBe("1e-05s");

    // Saved server-side, survives a reload; "Use system setting" removes it again.
    await page.goto("/settings");
    await expect(page.locator("html")).toHaveAttribute("data-motion", "off");
    await page.getByRole("button", { name: "Use system setting" }).click();
    await expect(page.locator("html")).not.toHaveAttribute("data-motion", /.*/);
    await expect
      .poll(async () => (await (await page.request.get("/api/auth/me")).json()).preferences?.motion)
      .toBeUndefined();
  });
});

test.describe("HEL-1572 Appearance tap targets", () => {
  for (const width of [375, 768, 1280]) {
    test(`accent swatches and segments clear the 44px floor by hit extent at ${width}px`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize({ width, height: 900 });
      await registerAndLogin(page, request, { ...AUTH, label: `tap-${width}`, isolate: true });
      await page.goto("/settings");
      await expect(page.getByRole("heading", { name: "Appearance" })).toBeVisible();
      const touch = width <= 768;
      const swatches = page.locator(".accent-picker__swatch");
      await expect(swatches).toHaveCount(8);
      if (touch) {
        for (const index of [0, 3, 7]) {
          await bisectHitExtent(page, swatches.nth(index), "x", 0.25);
          await bisectHitExtent(page, swatches.nth(index), "y", 0.25);
        }
        // Painted swatch stays 28px, expanders (44) never overlap: pitch is 44px.
        const a = await measureBox(swatches.nth(0));
        expect(a.width).toBe(28);
        const first = await swatches.nth(0).boundingBox();
        const second = await swatches.nth(1).boundingBox();
        const pitch = second!.x - first!.x;
        expect(Math.round(pitch)).toBe(44);
        for (const name of ["Comfortable", "Compact", "Full", "Subtle", "Off"]) {
          const option = page.getByRole("radio", { name, exact: true });
          // Below the fold at phone width: elementFromPoint is null off-screen, and an edge-aligned control would truncate the extent at the viewport edge, so centre it first.
          await option.evaluate((el) => el.scrollIntoView({ block: "center" }));
          await bisectHitExtent(page, option, "y", 0.25);
        }
      }
      // One row of 8 above 768px (the board), 4x2 at 768px and below.
      const rows = new Set(
        await swatches.evaluateAll((els) =>
          els.map((el) => Math.round(el.getBoundingClientRect().y)),
        ),
      );
      expect(rows.size).toBe(touch ? 2 : 1);
      // Type cards are at least 88px tall by content at every width.
      for (const card of await page.locator(".appearance__type-card").all()) {
        expect((await measureBox(card)).height).toBeGreaterThanOrEqual(88);
      }
    });
  }

  test("under Mono no Appearance control or bottom-nav/command-bar label is clipped (non-ellipsized overflow) at 375/768/820/1280", async ({
    page,
    request,
  }) => {
    const creds = await registerAndLogin(page, request, { ...AUTH, label: "clip", isolate: true });
    void creds;
    await seedTypeStyle(page.request, "mono");
    for (const width of [375, 768, 820, 1280]) {
      await page.setViewportSize({ width, height: 900 });
      await page.goto("/settings");
      await assertTypeStyleActive(page, "mono");
      await expect(page.getByRole("heading", { name: "Appearance" })).toBeVisible();
      await waitForWebFonts(page.locator(".app-shell"));
      const clipped = await findClipped(page, [
        ".appearance button",
        ".appearance .appearance__label",
        ".appearance .appearance__type-card-title",
        ".app-command-bar button",
        ".bottom-nav button",
        ".bottom-nav a",
        ".app-rail a",
        ".app-rail button",
      ]);
      expect(clipped, `clipped at ${width}px`).toEqual([]);
    }
  });

  test("clipping sweep is failable: an injected fixed-width label is flagged", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "clip-mut", isolate: true });
    await seedTypeStyle(page.request, "mono");
    await page.setViewportSize({ width: 375, height: 900 });
    await page.goto("/settings");
    await assertTypeStyleActive(page, "mono");
    await page.evaluate(() => {
      const label = document.querySelector(".appearance__label") as HTMLElement;
      label.style.display = "block";
      label.style.width = "3ch";
      label.style.overflow = "visible";
      label.style.whiteSpace = "nowrap";
    });
    const flagged = await findClipped(page, [".appearance__label"]);
    expect(flagged.length).toBeGreaterThan(0);
  });
});
