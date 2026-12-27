import { expect, test, type APIRequestContext, type Locator } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { THEMES, setTheme } from "./support/hel2034-spacing";

// HEL-2274: the Edit connector modal asks for the credential again when the base URL moves to another origin, and saves both
// together. The hosts are unresolvable https://*.invalid names, so nothing is sent anywhere; the stored row is the ground truth.
const AUTH = { prefix: "hel2274", displayName: "HEL-2274", domain: "example.test" } as const;
const WIDTHS = [
  { width: 1280, height: 800 },
  { width: 390, height: 844 },
] as const;
// A host far wider than the dialog with no break opportunity of its own (no hyphen): it has to wrap, not scroll the dialog.
const LONG_HOST = `${["a", "b", "c"].map((c) => c.repeat(50)).join(".")}.invalid`;

/** The text is inside the dialog and neither it nor the dialog's scrolling body scrolls sideways. Soft, so every state is read. */
async function expectWrapped(dialog: Locator, selector: string, what: string): Promise<void> {
  const text = dialog.locator(selector);
  await expect(text).toContainText(LONG_HOST);
  const sideways = (el: Element) => el.scrollWidth - el.clientWidth;
  const past =
    (await text.evaluate((el) => el.getBoundingClientRect().right)) -
    (await dialog.evaluate((el) => el.getBoundingClientRect().right));
  expect
    .soft(await dialog.locator(".ui-modal__body").evaluate(sideways), `${what}: dialog body`)
    .toBeLessThanOrEqual(0);
  expect.soft(await text.evaluate(sideways), `${what}: ${selector}`).toBeLessThanOrEqual(0);
  expect.soft(past, `${what}: ${selector} past the dialog's edge`).toBeLessThanOrEqual(0);
}

/** The places where a line of the element's text ends inside a word (not after a space, hyphen or slash). */
function midWordBreaks(el: Element): string[] {
  const found: string[] = [];
  const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
  const range = document.createRange();
  let previous = { top: -Infinity, text: " " };
  for (let node = walker.nextNode(); node !== null; node = walker.nextNode()) {
    const content = node.textContent ?? "";
    for (let i = 0; i < content.length; i += 1) {
      range.setStart(node, i);
      range.setEnd(node, i + 1);
      const rect = range.getBoundingClientRect();
      // A space collapsed at the end of a line has no box, and is exactly where a line may end.
      if (/\s/.test(content[i])) previous.text += content[i];
      if (/\s/.test(content[i]) || rect.width === 0) continue;
      if (rect.top > previous.top + 2 && !/[\s\-/]$/.test(previous.text)) {
        found.push(`${previous.text}|${content.slice(i, i + 12)}`);
      }
      previous = { top: rect.top, text: content.slice(Math.max(0, i - 11), i + 1) };
    }
  }
  return found;
}

function storedCredentialId(id: string, userId: string): string {
  expect(id).toMatch(/^[0-9a-f-]{36}$/);
  const lines = psql(`SELECT credential_id::text FROM connectors WHERE id = '${id}'`, {
    label: "hel2274 stored credential",
    anchorUserId: userId,
  });
  expect(lines).toHaveLength(1);
  return lines[0];
}

async function baseUrlOf(request: APIRequestContext, id: string): Promise<string> {
  const res = await request.get(`/api/connectors/${id}`);
  expect(res.status()).toBe(200);
  return ((await res.json()) as { baseUrl: string }).baseUrl;
}

for (const size of WIDTHS) {
  test(`HEL-2274: a move asks for the credential and saves both (${size.width}px, both themes)`, async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, {
      ...AUTH,
      label: `w${size.width}`,
      waitForShell: true,
    });
    const userId = await currentUserId(request);
    const name = `hel2274-conn-${Date.now()}`;
    const created = await request.post("/api/connectors", {
      data: {
        name,
        kind: "rest_api",
        baseUrl: "https://hel2274-a.invalid/v1",
        config: { authType: "bearer" },
        credential: "made-up-first-value",
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(created.status()).toBe(201);
    const id = ((await created.json()) as { id: string }).id;
    try {
      await page.setViewportSize(size);
      for (const [index, theme] of THEMES.entries()) {
        const target = `https://hel2274-${index === 0 ? "b" : "c"}.invalid/v1`;
        const before = storedCredentialId(id, userId);
        const seen = await baseUrlOf(request, id);
        await page.goto("/connectors");
        await setTheme(page, theme);
        await page.reload();
        await page.getByRole("button", { name: `${name} actions` }).click();
        await page.getByRole("menuitem", { name: "Edit" }).click();
        const edit = page.getByRole("dialog", { name: `Edit ${name}` });
        await edit.getByLabel("Base URL").fill(`https://${LONG_HOST}/v1`);
        await expectWrapped(
          edit,
          "#edit-connector-credential-hint",
          `${size.width}px ${theme} hint`,
        );
        await edit.getByLabel("Base URL").fill(target);
        const credential = edit.locator("#edit-connector-credential");
        await expect(credential).toBeVisible();
        const hint = edit.locator("#edit-connector-credential-hint");
        expect(await hint.evaluate(midWordBreaks), `${size.width}px ${theme} hint words`).toEqual(
          [],
        );
        await expect(
          edit.getByText(`It will be sent to https://${new URL(target).host}.`),
        ).toBeVisible();
        await expect(edit.getByRole("button", { name: "Replace credential" })).toHaveCount(0);
        await expect(edit.getByRole("button", { name: "Save changes" })).toBeDisabled();
        await page.screenshot({
          path: evidencePath("HEL-2274", `asks-${size.width}-${theme}.png`),
          animations: "disabled",
        });
        const overflow = await edit
          .locator(".ui-modal__body")
          .evaluate((d) => d.scrollWidth - d.clientWidth);
        expect(overflow, `${size.width}px ${theme} sideways scroll`).toBeLessThanOrEqual(0);

        await credential.fill("made-up-next-value");
        const put = page.waitForRequest(
          (r) => r.method() === "PUT" && r.url().endsWith(`/api/connectors/${id}/credential`),
        );
        await edit.getByRole("button", { name: "Save changes" }).click();
        expect((await put).postDataJSON() as unknown).toStrictEqual({
          credential: "made-up-next-value",
          baseUrl: target,
          expectedBaseUrl: seen,
        });
        await expect(edit).toBeHidden();
        expect(await baseUrlOf(request, id)).toBe(target);
        expect(storedCredentialId(id, userId)).not.toBe(before);
      }
    } finally {
      await request.delete(`/api/connectors/${id}`, { headers: { [CSRF_HEADER]: "1" } });
    }
  });

  // A refusal the form did not foresee: the message names the stored origin, and "Replace credential" names the typed address. The
  // refusal is answered here, because the browser and the server agree on every address this spec can type.
  test(`HEL-2274: a long address wraps in the server message and in Replace credential (${size.width}px, both themes)`, async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, {
      ...AUTH,
      label: `long${size.width}`,
      waitForShell: true,
    });
    const name = `hel2274-long-${Date.now()}`;
    const created = await request.post("/api/connectors", {
      data: {
        name,
        kind: "rest_api",
        baseUrl: `https://${LONG_HOST}/v1`,
        config: { authType: "bearer" },
        credential: "made-up-first-value",
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(created.status()).toBe(201);
    const id = ((await created.json()) as { id: string }).id;
    try {
      await page.setViewportSize(size);
      await page.route(`**/api/connectors/${id}`, (route) =>
        route.request().method() === "PATCH"
          ? route.fulfill({
              status: 400,
              json: {
                message: `This connector's credential was entered for https://${LONG_HOST}. To move it to another address, enter the credential again.`,
              },
            })
          : route.continue(),
      );
      for (const theme of THEMES) {
        await page.goto("/connectors");
        await setTheme(page, theme);
        await page.reload();
        await page.getByRole("button", { name: `${name} actions` }).click();
        await page.getByRole("menuitem", { name: "Edit" }).click();
        const edit = page.getByRole("dialog", { name: `Edit ${name}` });
        await edit.getByLabel("Base URL").fill(`https://${LONG_HOST}/v2`);
        await edit.getByRole("button", { name: "Save changes" }).click();
        await expectWrapped(edit, ".inline-error", `${size.width}px ${theme} server message`);

        await edit.getByRole("button", { name: "Replace credential" }).click();
        const replace = page.getByRole("dialog", { name: `Replace credential for ${name}` });
        await expectWrapped(
          replace,
          ".ui-modal__description",
          `${size.width}px ${theme} description`,
        );
        await page.screenshot({
          path: evidencePath("HEL-2274", `replace-${size.width}-${theme}.png`),
          animations: "disabled",
        });
      }
    } finally {
      await request.delete(`/api/connectors/${id}`, { headers: { [CSRF_HEADER]: "1" } });
    }
  });
}
