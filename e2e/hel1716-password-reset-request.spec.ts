import { createHash, randomBytes } from "node:crypto";

import { expect, test } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerUser } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { VIEWPORTS, THEMES, documentNeverScrolls, fixture, useTheme } from "./support/hel1716Reset";

// HEL-1716: asking for a reset link, and the verify-email offer, against the real backend. The request outcomes
// (sent, 429) are driven by routing the answers, built from the shared fixtures `PasswordResetSeamSpec` asserts the
// server writes. No spec here sends an email.

test.describe("asking for a reset link", () => {
  test("this backend cannot send email, so sign-in and the form say so, honestly", async ({
    page,
  }) => {
    await page.goto("/login");
    await expect(page.getByText("Password reset is unavailable on this server.")).toBeVisible();
    await expect(page.getByRole("link", { name: "Forgot password?" })).toHaveCount(0);
    await page.goto("/forgot-password");
    await expect(page.locator(".auth-card").getByRole("status")).toContainText(
      "unavailable on this server",
    );
    await expect(page.getByLabel("Email")).toHaveCount(0);
  });

  for (const viewport of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`link, form, sent, rate-limited and unavailable states (${viewport.name}, ${theme})`, async ({
        page,
      }) => {
        await page.setViewportSize(viewport);
        await useTheme(page, theme);
        const shot = (name: string) =>
          page.screenshot({
            path: evidencePath("HEL-1716", `${name}-${viewport.name}-${theme}.png`),
          });

        await page.route("**/api/auth/password-reset/availability", (route) =>
          route.fulfill({ json: fixture("availability-true.json").body }),
        );
        let answer: { status: number; body: unknown; headers?: Record<string, string> } =
          fixture("request-accepted.json");
        const posted: unknown[] = [];
        await page.route("**/api/auth/password-reset/request", (route) => {
          posted.push(route.request().postDataJSON());
          return route.fulfill({
            status: answer.status,
            headers: answer.headers,
            json: answer.body,
          });
        });

        await page.goto("/login");
        const link = page.getByRole("link", { name: "Forgot password?" });
        await expect(link).toBeVisible();
        await documentNeverScrolls(page);
        await shot("login-forgot-link");
        await link.click();
        await expect(page).toHaveURL(/\/forgot-password$/);
        await expect(page.getByLabel("Email")).toBeVisible();
        expect(posted).toEqual([]);
        await shot("forgot-form");

        await page.getByLabel("Email").fill("nobody@example.test");
        await page.getByRole("button", { name: "Send reset link" }).click();
        await expect(page.locator(".auth-card").getByRole("status")).toContainText(
          "If that address has a Helio account, a message is on its way.",
        );
        expect(posted).toEqual([{ email: "nobody@example.test" }]);
        await documentNeverScrolls(page);
        await shot("forgot-sent");

        answer = {
          status: 429,
          headers: { "retry-after": "40" },
          body: {
            message: "Too many password reset requests from your network. Try again in 40 seconds.",
          },
        };
        await page.getByRole("button", { name: "Try another address" }).click();
        await page.getByLabel("Email").fill("nobody@example.test");
        await page.getByRole("button", { name: "Send reset link" }).click();
        await expect(page.locator(".auth-card").getByRole("alert")).toContainText(
          "Try again in 40 seconds",
        );
        await shot("forgot-429");

        answer = fixture("request-unavailable.json");
        await page.getByRole("button", { name: "Send reset link" }).click();
        await expect(page.locator(".auth-card").getByRole("alert")).toContainText(
          "cannot send email",
        );
        await shot("forgot-503");
      });
    }
  }
});

test.describe("after verifying, signed out", () => {
  test("/verify-email offers both signing in and resetting the password", async ({
    page,
    request,
  }) => {
    const { email } = await registerUser(request, {
      prefix: "hel1716",
      label: "verify",
      displayName: "HEL-1716",
      unverified: true,
    });
    const userId = await currentUserId(request);
    const raw = randomBytes(32).toString("base64url");
    const hash = createHash("sha256").update(raw).digest("hex");
    psql(
      `INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, expires_at)
       VALUES ('${hash}', '${userId}'::uuid, 'verify_email', '${email}', now() + interval '24 hours')`,
      { label: "HEL-1716 seed verify token", anchorUserId: userId },
    );
    // Signed out: drop the session the registration put on the browser context's shared cookie jar.
    await request.post("/api/auth/logout", { headers: { [CSRF_HEADER]: "1" } });
    await page.context().clearCookies();

    await page.goto(`/verify-email#token=${raw}`);
    await page.getByRole("button", { name: "Verify my email" }).click();
    await expect(page.getByText("Your email address is verified.")).toBeVisible();
    await expect(page.getByRole("link", { name: "Sign in" })).toBeVisible();
    await expect(page.getByRole("link", { name: "Reset your password" })).toHaveAttribute(
      "href",
      "/forgot-password",
    );
    await page.screenshot({ path: evidencePath("HEL-1716", "verify-signed-out-verified.png") });
  });
});
