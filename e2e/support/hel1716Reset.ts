import { createHash, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { expect, type APIRequestContext, type Page } from "@playwright/test";

import { psql } from "./db.cjs";

// HEL-1716: helpers shared by the reset specs (`hel1716-password-reset*.spec.ts`). The e2e backend blanks HELIO_APP_URL, so
// it can never send mail: the confirm flow runs with a token seeded as the sha256 row the backend stores, exactly what a
// mailed link would hold.

export const VIEWPORTS = [
  { name: "phone", width: 375, height: 800 },
  { name: "desktop", width: 1280, height: 800 },
] as const;
export const THEMES = ["light", "dark"] as const;
export const NEW_PASSWORD = "an-entirely-new-password-2";

export function fixture(file: string): { status: number; body: unknown } {
  return JSON.parse(
    readFileSync(resolve(__dirname, "../../shared-test-fixtures/password-reset", file), "utf8"),
  ) as { status: number; body: unknown };
}

export async function useTheme(page: Page, theme: (typeof THEMES)[number]): Promise<void> {
  await page.addInitScript((value) => window.localStorage.setItem("helio-theme", value), theme);
}

export function seedResetToken(
  userId: string,
  email: string,
  options: { expires?: string; consumed?: boolean } = {},
): string {
  const raw = randomBytes(32).toString("base64url");
  const hash = createHash("sha256").update(raw).digest("hex");
  psql(
    `INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, expires_at, consumed_at)
     VALUES ('${hash}', '${userId}'::uuid, 'reset_password', '${email}', now() + interval '${options.expires ?? "1 hour"}',
             ${options.consumed ? "now()" : "NULL"})`,
    { label: "HEL-1716 seed reset token", anchorUserId: userId },
  );
  return raw;
}

export async function documentNeverScrolls(page: Page): Promise<void> {
  const overflow = await page.evaluate(
    () => document.documentElement.scrollHeight - document.documentElement.clientHeight,
  );
  expect(overflow).toBeLessThanOrEqual(0);
}

/** `POST /api/auth/login` from a context that holds no session (the answer of the real backend). */
export async function loginStatus(
  playwright: {
    request: {
      newContext: (o: { baseURL: string }) => Promise<APIRequestContext>;
    };
  },
  baseURL: string,
  email: string,
  password: string,
): Promise<{ status: number; body: Record<string, unknown> }> {
  const ctx = await playwright.request.newContext({ baseURL });
  const res = await ctx.post("/api/auth/login", { data: { email, password } });
  const out = { status: res.status(), body: (await res.json()) as Record<string, unknown> };
  await ctx.dispose();
  return out;
}
