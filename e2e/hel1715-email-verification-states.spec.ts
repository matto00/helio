import { createHash, randomBytes } from "node:crypto";

import { expect, test, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { isolateLivePage } from "./support/isolateLivePage";

// HEL-1715: the rest of the UI state matrix, each cell with its own user (the general API limit is 120 requests per
// 60 s per user). The banner's resend outcomes are driven by routing the two API answers, as in
// hel1715-email-verification.spec.ts (the e2e backend blanks HELIO_APP_URL and so can never send); the wire shapes are
// pinned by EmailVerificationSeamSpec. No mail is sent.

const VIEWPORTS = [
  { name: "phone", width: 390, height: 844 },
  { name: "desktop", width: 1280, height: 800 },
] as const;
const THEMES = ["light", "dark"] as const;
const LONG_LABEL = "a-very-long-address-label-that-cannot-break-on-a-phone";

async function useTheme(page: Page, theme: (typeof THEMES)[number]): Promise<void> {
  await page.addInitScript((value) => window.localStorage.setItem("helio-theme", value), theme);
}

async function pretendState(page: Page, state: string): Promise<void> {
  await page.route("**/api/auth/me", async (route) => {
    const response = await route.fetch();
    const body = (await response.json()) as Record<string, unknown>;
    await route.fulfill({ response, json: { ...body, emailVerification: state } });
  });
}

async function noHorizontalOverflow(page: Page): Promise<void> {
  const over = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(over).toBeLessThanOrEqual(0);
}

/** Each banner button's real hit region reaches 4px past its painted box (the 44px expander of a 32px control), and the
 *  point is answered by that button, not a neighbour: region-vs-region, so it is bisected with elementFromPoint. */
async function expectBannerTapRegions(page: Page): Promise<void> {
  const result = await page.evaluate(() => {
    const out: { name: string; above: boolean; below: boolean }[] = [];
    for (const button of document.querySelectorAll<HTMLElement>(
      ".email-verification-banner button",
    )) {
      const r = button.getBoundingClientRect();
      const x = r.left + r.width / 2;
      const hit = (y: number) => document.elementFromPoint(x, y)?.closest("button") === button;
      out.push({
        name: button.textContent ?? "",
        above: hit(r.top - 4),
        below: hit(r.bottom + 4),
      });
    }
    return out;
  });
  expect(result.length).toBeGreaterThan(0);
  for (const cell of result) {
    expect(cell, `${cell.name} reaches the 44px floor`).toEqual({
      name: cell.name,
      above: true,
      below: true,
    });
  }
}

test.describe("the banner names the address and its resend outcomes (own user per cell)", () => {
  for (const viewport of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`no_link: names a long address, resend requested then refused (${viewport.name}, ${theme})`, async ({
        page,
        request,
      }) => {
        await page.setViewportSize(viewport);
        await useTheme(page, theme);
        const { email } = await registerAndLogin(page, request, {
          prefix: "hel1715",
          label: LONG_LABEL,
          displayName: "HEL-1715",
          unverified: true,
        });
        await isolateLivePage(page);
        await pretendState(page, "no_link");
        let answer: { status: number; body?: unknown; headers?: Record<string, string> } = {
          status: 204,
        };
        await page.route("**/api/auth/email-verification/send", (route) =>
          route.fulfill({
            status: answer.status,
            headers: answer.headers,
            ...(answer.body === undefined ? {} : { json: answer.body }),
          }),
        );
        await page.goto("/home");
        const banner = page.getByRole("region", { name: "Email verification" });
        await expect(banner).toContainText(email);
        await noHorizontalOverflow(page);
        const fits = await banner.evaluate((el) => el.scrollWidth <= el.clientWidth);
        expect(fits).toBe(true);
        if (viewport.name === "phone") await expectBannerTapRegions(page);

        await banner.getByRole("button", { name: "Send link" }).click();
        await expect(banner.getByRole("status")).toContainText("Link requested");
        await page.screenshot({
          path: evidencePath("HEL-1715", `banner-requested-${viewport.name}-${theme}.png`),
        });

        answer = {
          status: 429,
          headers: { "retry-after": "80000" },
          body: {
            message:
              "You have requested the most verification links allowed for now. Try again in 23 hours.",
            code: "VERIFICATION_RATE_LIMITED",
          },
        };
        await banner.getByRole("button", { name: "Send link" }).click();
        await expect(banner.getByRole("alert")).toContainText("Try again in 23 hours");
        await expect(banner).not.toContainText("sent recently");
        await noHorizontalOverflow(page);
        await page.screenshot({
          path: evidencePath("HEL-1715", `banner-refused-${viewport.name}-${theme}.png`),
        });
      });
    }
  }

  for (const state of ["link_pending", "unavailable"] as const) {
    test(`${state} names the address (phone, dark)`, async ({ page, request }) => {
      await page.setViewportSize({ width: 390, height: 844 });
      await useTheme(page, "dark");
      const { email } = await registerAndLogin(page, request, {
        prefix: "hel1715",
        label: `${LONG_LABEL}-${state}`,
        displayName: "HEL-1715",
        unverified: true,
      });
      await isolateLivePage(page);
      await pretendState(page, state);
      await page.goto("/home");
      const banner = page.getByRole("region", { name: "Email verification" });
      await expect(banner).toContainText(email);
      await noHorizontalOverflow(page);
      await expectBannerTapRegions(page);
    });
  }
});

test.describe("the verification page for a verified, signed-in user (own user per cell)", () => {
  for (const viewport of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`no link: already verified, Open Helio, no resend; used link: same (${viewport.name}, ${theme})`, async ({
        page,
        request,
      }) => {
        await page.setViewportSize(viewport);
        await useTheme(page, theme);
        const { email } = await registerAndLogin(page, request, {
          prefix: "hel1715",
          label: `verified-${viewport.name}-${theme}`,
          displayName: "HEL-1715",
        });
        const userId = await currentUserId(request);

        await page.goto("/verify-email");
        await expect(
          page.getByRole("status").filter({ hasText: "already verified" }),
        ).toBeVisible();
        await expect(page.getByRole("link", { name: "Open Helio" })).toBeVisible();
        await expect(page.getByRole("button", { name: /send/i })).toHaveCount(0);
        await noHorizontalOverflow(page);
        await page.screenshot({
          path: evidencePath("HEL-1715", `page-verified-${viewport.name}-${theme}.png`),
        });

        const raw = randomBytes(32).toString("base64url");
        const hash = createHash("sha256").update(raw).digest("hex");
        psql(
          `INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, expires_at, consumed_at)
           VALUES ('${hash}', '${userId}'::uuid, 'verify_email', '${email}', now() + interval '24 hours', now())`,
          { label: "HEL-1715 seed used token", anchorUserId: userId },
        );
        await page.goto(`/verify-email#token=${raw}`);
        await page.getByRole("button", { name: "Verify my email" }).click();
        await expect(page.locator(".auth-error")).toContainText("already been used");
        await expect(page.getByRole("link", { name: "Open Helio" })).toBeVisible();
        await expect(page.getByRole("button", { name: /send/i })).toHaveCount(0);
        await page.screenshot({
          path: evidencePath("HEL-1715", `page-used-${viewport.name}-${theme}.png`),
        });
      });
    }
  }
});
