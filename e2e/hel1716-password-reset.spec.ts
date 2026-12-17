import { randomBytes } from "node:crypto";

import { expect, test } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerUser, TEST_PASSWORD } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import {
  NEW_PASSWORD,
  THEMES,
  VIEWPORTS,
  documentNeverScrolls,
  loginStatus,
  seedResetToken,
  useTheme,
} from "./support/hel1716Reset";

// HEL-1716: using a reset link against the real backend (the asking side is in `hel1716-password-reset-request.spec.ts`).
// The confirm flow runs for real with a token seeded as the sha256 row the backend stores. No spec here sends an email.

test.describe("using a reset link (real backend)", () => {
  test("nothing is sent on load; submitting sets the password, ends both sessions and signs nobody in", async ({
    page,
    request,
    playwright,
    baseURL,
  }) => {
    const { email } = await registerUser(request, {
      prefix: "hel1716",
      label: "reset",
      displayName: "HEL-1716",
    });
    const userId = await currentUserId(request);
    // A second, independent session of the same account.
    const second = await playwright.request.newContext({ baseURL: baseURL! });
    expect(
      (await second.post("/api/auth/login", { data: { email, password: TEST_PASSWORD } })).status(),
    ).toBe(200);
    expect((await second.get("/api/auth/me")).status()).toBe(200);
    const raw = seedResetToken(userId, email);

    const confirms: string[] = [];
    page.on("request", (req) => {
      if (req.url().includes("/api/auth/password-reset/confirm")) confirms.push(req.method());
    });

    await page.goto(`/reset-password#token=${raw}`);
    await expect(page.getByRole("button", { name: "Set new password" })).toBeVisible();
    await expect(page).toHaveURL(/\/reset-password$/);
    expect(confirms).toEqual([]);
    expect(
      psql(
        `SELECT consumed_at IS NULL FROM email_link_tokens WHERE user_id = '${userId}'::uuid AND purpose = 'reset_password'`,
        { label: "HEL-1716 link unused", anchorUserId: userId },
      ),
    ).toEqual(["t"]);

    await page.getByLabel("New password").fill(NEW_PASSWORD);
    await page.getByRole("button", { name: "Set new password" }).click();
    await expect(page.getByText("Your password has been changed.")).toBeVisible();
    expect(confirms).toEqual(["POST"]);

    // Both sessions ended; the reset created none.
    expect((await request.get("/api/auth/me")).status()).toBe(401);
    expect((await second.get("/api/auth/me")).status()).toBe(401);
    await second.dispose();
    await expect(page.getByRole("link", { name: "Sign in" })).toBeVisible();

    // The new password works, the old one does not.
    expect((await loginStatus(playwright, baseURL!, email, TEST_PASSWORD)).status).toBe(401);
    expect((await loginStatus(playwright, baseURL!, email, NEW_PASSWORD)).status).toBe(200);

    // The link is single-use.
    const again = await page.context().newPage();
    await again.goto(`/reset-password#token=${raw}`);
    await again.getByLabel("New password").fill("yet-another-password-3");
    await again.getByRole("button", { name: "Set new password" }).click();
    await expect(again.locator(".auth-error")).toContainText("already been used");
    await expect(again.getByRole("link", { name: "Request a new link" })).toBeVisible();
  });

  test("a real access token works before the reset and is refused after it; another user's token still works", async ({
    page,
    request,
    playwright,
    baseURL,
  }) => {
    const { email } = await registerUser(request, {
      prefix: "hel1716",
      label: "tokens",
      displayName: "HEL-1716",
    });
    const userId = await currentUserId(request);
    const mint = async (ctx: import("@playwright/test").APIRequestContext): Promise<string> => {
      const res = await ctx.post("/api/tokens", {
        data: { name: "hel1716-e2e" },
        headers: { [CSRF_HEADER]: "1" },
      });
      expect(res.status()).toBe(201);
      return ((await res.json()) as { token: string }).token;
    };
    const bearerMe = async (token: string): Promise<number> => {
      const ctx = await playwright.request.newContext({ baseURL: baseURL! });
      const res = await ctx.get("/api/auth/me", { headers: { Authorization: `Bearer ${token}` } });
      const status = res.status();
      await ctx.dispose();
      return status;
    };
    const ownToken = await mint(request);
    const otherCtx = await playwright.request.newContext({ baseURL: baseURL! });
    await registerUser(otherCtx, {
      prefix: "hel1716",
      label: "tokens-other",
      displayName: "HEL-1716",
    });
    const otherToken = await mint(otherCtx);
    expect(await bearerMe(ownToken)).toBe(200);
    expect(await bearerMe(otherToken)).toBe(200);

    const raw = seedResetToken(userId, email);
    await page.goto(`/reset-password#token=${raw}`);
    // The page says so before the user commits.
    await expect(
      page.getByText(/also disconnects every access token and connected app/i),
    ).toBeVisible();
    await page.getByLabel("New password").fill(NEW_PASSWORD);
    await page.getByRole("button", { name: "Set new password" }).click();
    await expect(page.getByText("Your password has been changed.")).toBeVisible();
    await expect(
      page.getByText(/every access token and connected app was disconnected/i),
    ).toBeVisible();

    expect(await bearerMe(ownToken)).toBe(401);
    expect(await bearerMe(otherToken)).toBe(200);
    expect(
      psql(`SELECT count(*) FROM api_tokens WHERE user_id = '${userId}'::uuid`, {
        label: "HEL-1716 tokens revoked",
        anchorUserId: userId,
      }),
    ).toEqual(["0"]);
    await otherCtx.dispose();
  });

  test("a user with MFA is still asked for a code and the replay step is untouched", async ({
    page,
    request,
    playwright,
    baseURL,
  }) => {
    const { email } = await registerUser(request, {
      prefix: "hel1716",
      label: "mfa",
      displayName: "HEL-1716",
    });
    const userId = await currentUserId(request);
    psql(
      `INSERT INTO user_mfa (user_id, totp_secret, enabled, last_used_step, verified_at)
       VALUES ('${userId}'::uuid, 'JBSWY3DPEHPK3PXP', true, 7, now())`,
      { label: "HEL-1716 seed mfa", anchorUserId: userId },
    );
    const raw = seedResetToken(userId, email);

    await page.goto(`/reset-password#token=${raw}`);
    await page.getByLabel("New password").fill(NEW_PASSWORD);
    await page.getByRole("button", { name: "Set new password" }).click();
    await expect(page.getByText("Your password has been changed.")).toBeVisible();

    const signIn = await loginStatus(playwright, baseURL!, email, NEW_PASSWORD);
    expect(signIn.status).toBe(200);
    expect(signIn.body["mfaRequired"]).toBe(true);
    expect(
      psql(
        `SELECT enabled || ':' || last_used_step FROM user_mfa WHERE user_id = '${userId}'::uuid`,
        { label: "HEL-1716 mfa untouched", anchorUserId: userId },
      ),
    ).toEqual(["true:7"]);
  });

  for (const viewport of VIEWPORTS) {
    for (const theme of THEMES) {
      test(`ready, expired, used, unknown and missing links each have their own state (${viewport.name}, ${theme})`, async ({
        page,
        request,
      }) => {
        await page.setViewportSize(viewport);
        await useTheme(page, theme);
        const { email } = await registerUser(request, {
          prefix: "hel1716",
          label: `states-${viewport.name}-${theme}`,
          displayName: "HEL-1716",
        });
        const userId = await currentUserId(request);
        const shot = (name: string) =>
          page.screenshot({
            path: evidencePath("HEL-1716", `${name}-${viewport.name}-${theme}.png`),
          });

        await page.goto(`/reset-password#token=${seedResetToken(userId, email)}`);
        await expect(page.getByRole("button", { name: "Set new password" })).toBeVisible();
        await documentNeverScrolls(page);
        await shot("reset-ready");

        const expired = seedResetToken(userId, email, { expires: "-1 hour" });
        await page.goto(`/reset-password#token=${expired}`);
        await page.getByLabel("New password").fill(NEW_PASSWORD);
        await page.getByRole("button", { name: "Set new password" }).click();
        await expect(page.locator(".auth-error")).toContainText("expired");
        await expect(page.getByRole("link", { name: "Request a new link" })).toHaveAttribute(
          "href",
          "/forgot-password",
        );
        await shot("reset-expired");

        const used = seedResetToken(userId, email, { consumed: true });
        await page.goto(`/reset-password#token=${used}`);
        await page.getByLabel("New password").fill(NEW_PASSWORD);
        await page.getByRole("button", { name: "Set new password" }).click();
        await expect(page.locator(".auth-error")).toContainText("already been used");
        await shot("reset-used");

        await page.goto(`/reset-password#token=${randomBytes(32).toString("base64url")}`);
        await page.getByLabel("New password").fill(NEW_PASSWORD);
        await page.getByRole("button", { name: "Set new password" }).click();
        await expect(page.locator(".auth-error")).toContainText("not valid");
        await shot("reset-invalid");

        await page.goto("/reset-password");
        await expect(page.locator(".auth-error")).toContainText("needs the link");
        await expect(page.getByLabel("New password")).toHaveCount(0);
        await documentNeverScrolls(page);
        await shot("reset-missing");
      });
    }
  }

  test("the page and its confirm request carry no referrer, where an ordinary page's request does", async ({
    page,
    request,
  }) => {
    const { email } = await registerUser(request, {
      prefix: "hel1716",
      label: "referrer",
      displayName: "HEL-1716",
    });
    const userId = await currentUserId(request);
    const raw = seedResetToken(userId, email);

    const seen: { url: string; referer: string | undefined }[] = [];
    page.on("request", async (req) => {
      if (req.url().includes("/api/")) {
        seen.push({ url: req.url(), referer: (await req.allHeaders())["referer"] });
      }
    });

    // Control: a request made from an ordinary app page does carry the origin as its referrer.
    await page.goto("/login");
    await page
      .getByRole("button", { name: /sign in/i })
      .first()
      .waitFor();
    await page.evaluate(() => fetch("/api/auth/me", { credentials: "include" }));
    await expect
      .poll(() => seen.some((s) => s.url.endsWith("/api/auth/me") && s.referer))
      .toBe(true);

    const navigation = await page.goto(`/reset-password#token=${raw}`);
    expect(navigation?.headers()["referrer-policy"]).toBe("no-referrer");
    seen.length = 0;
    await page.getByLabel("New password").fill(NEW_PASSWORD);
    await page.getByRole("button", { name: "Set new password" }).click();
    await expect(page.getByText("Your password has been changed.")).toBeVisible();
    const confirm = seen.find((s) => s.url.includes("/password-reset/confirm"));
    expect(confirm).toBeDefined();
    expect(confirm!.referer).toBeUndefined();
  });
});
