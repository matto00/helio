import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";

// HEL-595: a user creates a client-credentials connector, sees the sign-in error of a connection test, and changes the sign-in settings.
// The hosts are unresolvable *.invalid names: the egress guard is not weakened and nothing is sent to any provider. The token exchange
// itself is proved by the backend specs against a loopback fake, which the running app cannot reach.
const AUTH = { prefix: "hel595", displayName: "HEL-595", domain: "example.test" } as const;

test("create, sign-in error and change of sign-in settings", async ({ page, request }) => {
  test.setTimeout(90_000);
  await registerAndLogin(page, request, { ...AUTH, waitForShell: true });

  await page.goto("/connectors");
  await page.getByRole("button", { name: "Add connector" }).first().click();
  const create = page.getByRole("dialog", { name: "Add connector" });
  await create.getByLabel("Name").fill("Billing API");
  await create.getByLabel("Base URL").fill("https://api.hel595.invalid/v1");
  await create.getByRole("combobox", { name: "Authentication type" }).click();
  await page.getByRole("option", { name: "OAuth 2.0 client credentials" }).click();
  await create.getByLabel("Token URL").fill("https://auth.hel595.invalid/token");
  await create.getByLabel("Client ID", { exact: true }).fill("billing-reader");
  await create.getByLabel("Client secret").fill("dummy-should-never-be-shown");
  await create.getByRole("button", { name: "Create connector" }).click();
  await expect(create).toBeHidden();

  const row = page.getByRole("row", { name: /Billing API/ });
  await expect(row).toContainText("OAuth client credentials");
  await row.getByRole("button", { name: "Test connection" }).click();
  await expect(row).toContainText("The token URL is unavailable right now");

  await row.getByRole("button", { name: "Billing API actions" }).click();
  await page.getByRole("menuitem", { name: "Edit" }).click();
  const edit = page.getByRole("dialog", { name: "Edit Billing API" });
  await expect(edit.getByLabel("Token URL")).toHaveValue("https://auth.hel595.invalid/token");
  await edit.getByRole("button", { name: "Change sign-in settings" }).click();
  const change = page.getByRole("dialog", { name: "Change sign-in settings for Billing API" });
  await change.getByLabel("Token URL").fill("https://auth2.hel595.invalid/token");
  const save = change.getByRole("button", { name: "Save sign-in settings" });
  await expect(save).toBeDisabled();
  await change.getByLabel("Client secret").fill("dummy-should-never-be-shown-2");
  await save.click();
  await expect(edit.getByLabel("Token URL")).toHaveValue("https://auth2.hel595.invalid/token");
});
