import { expect, test } from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { recordViolations, settle } from "./support/cspViolations";
import { NEW_PASSWORD, seedResetToken } from "./support/hel1716Reset";

// HEL-1716 + HEL-1859: the reset pages under the content policy of the production build (`vite preview` sends the headers
// firebase.json configures). Every state a visitor reaches raises no `securitypolicyviolation`: the forgot page, the reset
// page before and after the submit (real backend, token seeded as the sha256 row the backend stores).

for (const scheme of ["light", "dark"] as const) {
  test(
    `the forgot and reset pages raise no policy violation, before and after submitting (${scheme})`,
    { tag: "@prod-build" },
    async ({ page, request }) => {
      test.setTimeout(90_000);
      await page.emulateMedia({ colorScheme: scheme });
      const rec = await recordViolations(page);
      const { email } = await registerUser(request, {
        prefix: "hel1716",
        label: `csp-${scheme}`,
        displayName: "HEL-1716",
      });
      const userId = await currentUserId(request);
      const raw = seedResetToken(userId, email);

      await page.goto("/forgot-password");
      await settle(page);
      rec.expectNone(`/forgot-password (${scheme})`);

      await page.goto(`/reset-password#token=${raw}`);
      await settle(page);
      await expect(page.getByRole("button", { name: "Set new password" })).toBeVisible();
      rec.expectNone(`/reset-password ready (${scheme})`);

      await page.getByLabel("New password").fill(NEW_PASSWORD);
      await page.getByRole("button", { name: "Set new password" }).click();
      await expect(page.getByText("Your password has been changed.")).toBeVisible();
      await settle(page);
      rec.expectNone(`/reset-password done (${scheme})`);

      await page.goto("/reset-password#token=not-a-real-token");
      await page.getByLabel("New password").fill(NEW_PASSWORD);
      await page.getByRole("button", { name: "Set new password" }).click();
      await expect(page.locator(".auth-error")).toBeVisible();
      await settle(page);
      rec.expectNone(`/reset-password refused (${scheme})`);
    },
  );
}
