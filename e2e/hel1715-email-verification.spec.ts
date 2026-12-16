import { createHash, randomBytes } from "node:crypto";

import { expect, test, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { markEmailVerified } from "./support/emailVerified";
import { isolateLivePage } from "./support/isolateLivePage";

// HEL-1715: email-verification UI against the real backend. The e2e backend blanks HELIO_APP_URL, so it can never send
// mail and every unverified user reads `unavailable` there; the `link_pending` / `no_link` banner states and the send
// outcomes are therefore driven by routing the two API answers (the wire shapes are pinned by EmailVerificationSeamSpec
// and the jest seam tests), while the confirm page, the beta gate and the layout run for real. Tokens are seeded as
// sha256 rows, exactly what the backend stores; no mail is ever sent.

const CSRF = { "X-Helio-Requested-With": "1" };
const VIEWPORTS = [
  { name: "phone", width: 390, height: 844 },
  { name: "desktop", width: 1280, height: 800 },
] as const;
const THEMES = ["light", "dark"] as const;

async function useTheme(page: Page, theme: (typeof THEMES)[number]): Promise<void> {
  await page.addInitScript((value) => window.localStorage.setItem("helio-theme", value), theme);
}

function seedToken(
  userId: string,
  email: string,
  options: { expires?: string; consumed?: boolean } = {},
): string {
  const raw = randomBytes(32).toString("base64url");
  const hash = createHash("sha256").update(raw).digest("hex");
  psql(
    `INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, expires_at, consumed_at)
     VALUES ('${hash}', '${userId}'::uuid, 'verify_email', '${email}', now() + interval '${options.expires ?? "24 hours"}',
             ${options.consumed ? "now()" : "NULL"})`,
    { label: "HEL-1715 seed token", anchorUserId: userId },
  );
  return raw;
}

/** Serves the signed-in user with the given verification state (the real `/me` body, one field replaced). */
async function pretendState(page: Page, state: string): Promise<void> {
  await page.route("**/api/auth/me", async (route) => {
    const response = await route.fetch();
    const body = (await response.json()) as Record<string, unknown>;
    await route.fulfill({ response, json: { ...body, emailVerification: state } });
  });
}

async function documentNeverScrolls(page: Page): Promise<void> {
  const overflow = await page.evaluate(
    () => document.documentElement.scrollHeight - document.documentElement.clientHeight,
  );
  expect(overflow).toBeLessThanOrEqual(0);
}

test.describe("the verify-your-email banner", () => {
  for (const viewport of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`unavailable state is a shell row under the command bar (${viewport.name}, ${theme})`, async ({
        page,
        request,
      }) => {
        await page.setViewportSize(viewport);
        await useTheme(page, theme);
        await registerAndLogin(page, request, {
          prefix: "hel1715",
          label: "banner",
          displayName: "HEL-1715",
          unverified: true,
        });
        await page.goto("/home");
        const banner = page.getByRole("region", { name: "Email verification" });
        await expect(banner).toBeVisible();
        await expect(banner).toContainText("cannot send email");
        await expect(banner.getByRole("button", { name: /send/i })).toHaveCount(0);

        const bar = await page.locator(".app-command-bar").boundingBox();
        const bannerBox = await banner.boundingBox();
        const main = await page.locator("#app-main-content").boundingBox();
        expect(bar && bannerBox && main).toBeTruthy();
        expect(bannerBox!.y).toBeGreaterThanOrEqual(bar!.y + bar!.height - 1);
        expect(main!.y).toBeGreaterThanOrEqual(bannerBox!.y + bannerBox!.height - 1);
        await documentNeverScrolls(page);
        await page.screenshot({
          path: evidencePath("HEL-1715", `banner-unavailable-${viewport.name}-${theme}.png`),
        });

        await banner.getByRole("button", { name: "Dismiss" }).click();
        await expect(banner).toHaveCount(0);
        await documentNeverScrolls(page);
      });
    }
  }

  test("no_link and link_pending offer a send, and each outcome is reported honestly", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await registerAndLogin(page, request, {
      prefix: "hel1715",
      label: "send",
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
    await expect(banner).toContainText("to unlock Beta access");

    await banner.getByRole("button", { name: "Send link" }).click();
    await expect(banner.getByRole("status")).toContainText("Link requested");
    await expect(banner).not.toContainText(/was sent|has been sent|we sent/i);
    await page.screenshot({ path: evidencePath("HEL-1715", "banner-no-link-requested-phone.png") });

    answer = {
      status: 429,
      headers: { "retry-after": "45" },
      body: {
        message: "A verification link was sent recently. Try again in 45 seconds.",
        code: "VERIFICATION_RATE_LIMITED",
      },
    };
    await banner.getByRole("button", { name: "Send link" }).click();
    await expect(banner.getByRole("alert")).toContainText("Try again in 45 seconds");

    answer = {
      status: 502,
      body: {
        message:
          "The email provider did not answer in time. The email may still arrive; check your inbox before asking again.",
        code: "EMAIL_SEND_UNKNOWN",
      },
    };
    await banner.getByRole("button", { name: "Send link" }).click();
    await expect(banner.getByRole("alert")).toContainText("may still arrive");
    await page.screenshot({ path: evidencePath("HEL-1715", "banner-send-unknown-phone.png") });
  });

  test("link_pending says a link was requested and offers a new one (desktop, dark)", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 800 });
    await useTheme(page, "dark");
    await registerAndLogin(page, request, {
      prefix: "hel1715",
      label: "pending",
      displayName: "HEL-1715",
      unverified: true,
    });
    await isolateLivePage(page);
    await pretendState(page, "link_pending");
    await page.goto("/home");
    const banner = page.getByRole("region", { name: "Email verification" });
    await expect(banner).toContainText("We requested a link");
    await expect(banner.getByRole("button", { name: "Send a new link" })).toBeVisible();
    await documentNeverScrolls(page);
    await page.screenshot({
      path: evidencePath("HEL-1715", "banner-link-pending-desktop-dark.png"),
    });
  });

  test("a verified user sees no banner", async ({ page, request }) => {
    await registerAndLogin(page, request, {
      prefix: "hel1715",
      label: "verified",
      displayName: "HEL-1715",
    });
    await page.goto("/home");
    await expect(page.locator("#app-main-content")).toBeVisible();
    await expect(page.getByRole("region", { name: "Email verification" })).toHaveCount(0);
  });
});

test.describe("the verification page", () => {
  test("sends nothing on load, confirms on the button, then the link is used up", async ({
    page,
    request,
  }) => {
    const { email } = await registerUser(request, {
      prefix: "hel1715",
      label: "confirm",
      displayName: "HEL-1715",
      unverified: true,
    });
    const userId = await currentUserId(request);
    const raw = seedToken(userId, email);

    const confirms: string[] = [];
    page.on("request", (req) => {
      if (req.url().includes("/api/auth/email-verification/confirm")) confirms.push(req.method());
    });

    await page.goto(`/verify-email#token=${raw}`);
    const verify = page.getByRole("button", { name: "Verify my email" });
    await expect(verify).toBeVisible();
    await expect(page).toHaveURL(/\/verify-email$/);
    expect(confirms).toEqual([]);
    expect(
      psql(`SELECT email_verified_at IS NULL FROM users WHERE id = '${userId}'::uuid`, {
        label: "HEL-1715 not yet verified",
        anchorUserId: userId,
      }),
    ).toEqual(["t"]);

    await verify.click();
    await expect(page.getByText("Your email address is verified.")).toBeVisible();
    expect(confirms).toEqual(["POST"]);
    expect(
      psql(`SELECT email_verified_at IS NOT NULL FROM users WHERE id = '${userId}'::uuid`, {
        label: "HEL-1715 now verified",
        anchorUserId: userId,
      }),
    ).toEqual(["t"]);

    // The same link again, opened in a fresh tab (a new page load): the single-use token is used up.
    const again = await page.context().newPage();
    await again.goto(`/verify-email#token=${raw}`);
    await again.getByRole("button", { name: "Verify my email" }).click();
    await expect(again.locator(".auth-error")).toContainText("already been used");
  });

  for (const viewport of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`expired, unknown and missing links each have their own state (${viewport.name}, ${theme})`, async ({
        page,
        request,
      }) => {
        await page.setViewportSize(viewport);
        await useTheme(page, theme);
        const { email } = await registerUser(request, {
          prefix: "hel1715",
          label: `states-${viewport.name}-${theme}`,
          displayName: "HEL-1715",
          unverified: true,
        });
        const userId = await currentUserId(request);
        const expired = seedToken(userId, email, { expires: "-1 hour" });

        await page.goto(`/verify-email#token=${expired}`);
        await page.getByRole("button", { name: "Verify my email" }).click();
        await expect(page.locator(".auth-error")).toContainText("expired");
        await page.screenshot({
          path: evidencePath("HEL-1715", `page-expired-${viewport.name}-${theme}.png`),
        });

        await page.goto(`/verify-email#token=${randomBytes(32).toString("base64url")}`);
        await page.getByRole("button", { name: "Verify my email" }).click();
        await expect(page.locator(".auth-error")).toContainText("not valid");

        await page.goto("/verify-email");
        await expect(page.locator(".auth-error")).toContainText("needs the link");
        await expect(page.getByRole("button", { name: "Verify my email" })).toHaveCount(0);
        await page.screenshot({
          path: evidencePath("HEL-1715", `page-missing-${viewport.name}-${theme}.png`),
        });
      });
    }
  }

  test("the page and its confirm request carry no referrer, where an ordinary page's request does", async ({
    page,
    request,
  }) => {
    const { email } = await registerUser(request, {
      prefix: "hel1715",
      label: "referrer",
      displayName: "HEL-1715",
      unverified: true,
    });
    const userId = await currentUserId(request);
    const raw = seedToken(userId, email);

    const seen: { url: string; referer: string | undefined }[] = [];
    page.on("request", async (req) => {
      if (req.url().includes("/api/")) {
        seen.push({ url: req.url(), referer: (await req.allHeaders())["referer"] });
      }
    });

    // Control: a request made from an ordinary app page does carry the origin as its referrer, so the absence below
    // is the policy working and not a browser or harness that never sends one.
    await page.goto("/login");
    await page
      .getByRole("button", { name: /sign in/i })
      .first()
      .waitFor();
    await page.evaluate(() => fetch("/api/auth/me", { credentials: "include" }));
    await expect
      .poll(() => seen.some((s) => s.url.endsWith("/api/auth/me") && s.referer))
      .toBe(true);

    const navigation = await page.goto(`/verify-email#token=${raw}`);
    expect(navigation?.headers()["referrer-policy"]).toBe("no-referrer");
    seen.length = 0;
    await page.getByRole("button", { name: "Verify my email" }).click();
    await expect(page.getByText("Your email address is verified.")).toBeVisible();
    const confirm = seen.find((s) => s.url.includes("/email-verification/confirm"));
    expect(confirm).toBeDefined();
    expect(confirm!.referer).toBeUndefined();
  });
});

test.describe("beta access before and after verification", () => {
  test("an unverified user is refused with EMAIL_UNVERIFIED and Settings says why", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await registerAndLogin(page, request, {
      prefix: "hel1715",
      label: "beta",
      displayName: "HEL-1715",
      unverified: true,
    });

    const refused = await request.post("/api/beta-access/request", { headers: CSRF });
    expect(refused.status()).toBe(403);
    expect(((await refused.json()) as { code: string }).code).toBe("EMAIL_UNVERIFIED");
    const redeem = await request.post("/api/beta-access/redeem", {
      headers: CSRF,
      data: { code: "anything" },
    });
    expect(redeem.status()).toBe(403);

    await page.goto("/settings#beta-access");
    await expect(page.getByText(/Verify your email address to request Beta access/)).toBeVisible();
    await expect(page.getByRole("button", { name: "Request Beta access" })).toHaveCount(0);
    await documentNeverScrolls(page);
    await page.screenshot({ path: evidencePath("HEL-1715", "settings-beta-unverified-phone.png") });
  });

  test("a verified user is no longer refused for it", async ({ request }) => {
    await registerUser(request, {
      prefix: "hel1715",
      label: "beta-ok",
      displayName: "HEL-1715",
      unverified: true,
    });
    const userId = await currentUserId(request);
    markEmailVerified(userId);
    const res = await request.post("/api/beta-access/request", { headers: CSRF });
    // No Resend configuration in the e2e backend, so a verified request reaches the unavailable answer (503), not 403.
    expect(res.status()).toBe(503);
  });
});
