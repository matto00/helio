import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { THEMES, setTheme } from "./support/hel2034-spacing";

// HEL-1717: the Add and Edit connector modals hold request headers under a collapsed "Advanced" disclosure. Real layout, real
// keyboard, both themes and phone width; the stored `connectors.config` is the ground truth. The base URL is an unresolvable
// https://*.invalid host: the egress guard is not weakened and nothing is sent to any third party. The done-when against a
// Linear-style stub is proved by the backend ConnectorCustomHeadersDoneWhenSpec (the running app has no localhost egress seam).
const AUTH = { prefix: "hel1717", displayName: "HEL-1717", domain: "example.test" } as const;

async function openAddConnector(page: Page): Promise<void> {
  await page.goto("/connectors");
  await page.getByRole("button", { name: "Add connector" }).first().click();
  await page.getByRole("dialog", { name: "Add connector" }).waitFor();
}

async function horizontalOverflow(page: Page): Promise<number> {
  return page.evaluate(() => {
    const dialog = document.querySelector("dialog[open]");
    return Math.max(
      document.documentElement.scrollWidth - document.documentElement.clientWidth,
      dialog ? dialog.scrollWidth - dialog.clientWidth : 0,
    );
  });
}

function storedConfig(id: string, userId: string): Record<string, unknown> {
  expect(id).toMatch(/^[0-9a-f-]{36}$/);
  const lines = psql(`SELECT config::text FROM connectors WHERE id = '${id}'`, {
    label: "hel1717 stored connector",
    anchorUserId: userId,
  });
  expect(lines).toHaveLength(1);
  return JSON.parse(lines[0]) as Record<string, unknown>;
}

async function connectorIdByName(request: APIRequestContext, name: string): Promise<string> {
  const res = await request.get("/api/connectors");
  const items = ((await res.json()) as { items: { id: string; name: string }[] }).items;
  const found = items.find((c) => c.name === name);
  expect(found, `connector ${name}`).toBeTruthy();
  return found!.id;
}

test.describe("HEL-1717 connector Advanced headers", () => {
  test("Advanced is collapsed, opens by keyboard, and sits inside the modal in both themes", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "disclosure", waitForShell: true });
    for (const theme of THEMES) {
      await page.goto("/connectors");
      await setTheme(page, theme);
      await openAddConnector(page);
      const dialog = page.getByRole("dialog", { name: "Add connector" });
      const details = dialog.locator("details", { hasText: "Advanced" });
      await expect(details).not.toHaveAttribute("open", "");
      // The secondary control sits below the dialog title in the type hierarchy (the summary used to inherit the 16px body size).
      const sizes = await dialog.evaluate((d) => ({
        summary: parseFloat(getComputedStyle(d.querySelector("details > summary")!).fontSize),
        heading: parseFloat(getComputedStyle(d.querySelector("h2")!).fontSize),
      }));
      expect(sizes.summary, `${theme} summary vs heading`).toBeLessThan(sizes.heading);
      await expect(dialog.getByLabel("Request headers name")).toHaveCount(0);
      await dialog.getByText("Advanced", { exact: true }).focus();
      await page.keyboard.press("Enter");
      await expect(details).toHaveAttribute("open", "");
      await dialog.getByRole("button", { name: "Add header" }).click();
      await expect(dialog.getByLabel("Request headers name")).toBeVisible();
      await expect(
        dialog.getByText(/Not secret: put credentials in the credential field/),
      ).toBeVisible();
      await dialog.getByLabel("Request headers name").fill("Authorization");
      await dialog.getByLabel("Request headers value").fill("x");
      // A blocking row error is drawn in the error class, not the source forms' warning class.
      await expect(dialog.locator(".key-value-list-field__error")).toContainText(/authorization/i);
      await expect(dialog.getByRole("button", { name: "Create connector" })).toBeDisabled();
      await page.keyboard.press("Escape");
    }
  });

  test("390px: the open Advanced section does not scroll sideways, both themes", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "phone", waitForShell: true });
    await page.setViewportSize({ width: 390, height: 844 });
    for (const theme of THEMES) {
      await page.goto("/connectors");
      await setTheme(page, theme);
      await openAddConnector(page);
      const dialog = page.getByRole("dialog", { name: "Add connector" });
      await dialog.getByText("Advanced", { exact: true }).click();
      await dialog.getByRole("button", { name: "Add header" }).click();
      await dialog.getByLabel("Request headers name").fill("apollo-require-preflight");
      await dialog.getByLabel("Request headers value").fill("true");
      await expect(dialog.getByLabel("Request headers value")).toBeVisible();
      expect(await horizontalOverflow(page), `${theme} 390px`).toBeLessThanOrEqual(0);
      await page.keyboard.press("Escape");
    }
  });

  test("create stores the headers, edit changes them keeping the auth shape, a rename alone leaves them", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "store", waitForShell: true });
    const userId = await currentUserId(request);
    const name = `hel1717-conn-${Date.now()}`;
    let connectorId: string | null = null;
    try {
      await openAddConnector(page);
      const dialog = page.getByRole("dialog", { name: "Add connector" });
      await dialog.getByLabel("Name", { exact: true }).fill(name);
      await dialog.getByLabel("Base URL").fill("https://hel1717-guard.invalid");
      await dialog.getByText("Advanced", { exact: true }).click();
      await dialog.getByRole("button", { name: "Add header" }).click();
      await dialog.getByLabel("Request headers name").fill("Content-Type");
      await dialog.getByLabel("Request headers value").fill("application/json");
      await dialog.getByRole("button", { name: "Create connector" }).click();
      await expect(page.getByRole("dialog", { name: "Add connector" })).toBeHidden();
      connectorId = await connectorIdByName(request, name);
      expect(storedConfig(connectorId, userId)).toMatchObject({
        authType: "none",
        defaultHeaders: { "Content-Type": "application/json" },
      });

      // Edit: the stored header is shown; changing it stores the new list.
      await page.getByRole("button", { name: `${name} actions` }).click();
      await page.getByRole("menuitem", { name: "Edit" }).click();
      const edit = page.getByRole("dialog", { name: `Edit ${name}` });
      await expect(edit.getByText("Advanced — 1 request header")).toBeVisible();
      await edit.getByText(/^Advanced/).click();
      await edit.getByRole("button", { name: "Add header" }).click();
      const names = edit.getByLabel("Request headers name");
      const values = edit.getByLabel("Request headers value");
      await names.nth(1).fill("apollo-require-preflight");
      await values.nth(1).fill("true");
      await edit.getByRole("button", { name: "Save changes" }).click();
      await expect(edit).toBeHidden();
      expect(storedConfig(connectorId, userId)).toMatchObject({
        authType: "none",
        defaultHeaders: { "Content-Type": "application/json", "apollo-require-preflight": "true" },
      });

      // A rename alone sends no config.
      await page.getByRole("button", { name: `${name} actions` }).click();
      await page.getByRole("menuitem", { name: "Edit" }).click();
      const rename = page.getByRole("dialog", { name: `Edit ${name}` });
      await rename.getByLabel("Name", { exact: true }).fill(`${name}-r`);
      const patch = page.waitForRequest(
        (r) => r.method() === "PATCH" && r.url().includes(`/api/connectors/${connectorId}`),
      );
      await rename.getByRole("button", { name: "Save changes" }).click();
      expect((await patch).postDataJSON() as unknown).toStrictEqual({
        name: `${name}-r`,
        baseUrl: "https://hel1717-guard.invalid",
      });
      expect(storedConfig(connectorId, userId)).toMatchObject({
        defaultHeaders: { "Content-Type": "application/json", "apollo-require-preflight": "true" },
      });
    } finally {
      if (connectorId)
        await request.delete(`/api/connectors/${connectorId}`, { headers: { [CSRF_HEADER]: "1" } });
    }
  });
});
