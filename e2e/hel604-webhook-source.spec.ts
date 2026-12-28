import { expect, test, type Locator, type Page, type PlaywrightWorkerArgs } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setUserTierForTest } from "./support/historySeed";

// HEL-604: the incoming webhook source, behind the `webhookSource` flag, in a real browser against the real backend. The e2e backend
// (scripts/e2e-backend.sh) starts with HELIO_FEATURE_FLAGS=...;webhookSource=owner, so the flag is on for the owner tier only.
// Deliveries are sent as an outside system sends them: plain HTTP with no session cookie, to the URL the page shows.
// To run it in a lane, start the backend with scripts/e2e-backend.sh lane-start (it applies the override; start-servers.sh does not).

const AUTH = { prefix: "hel604", displayName: "HEL-604", domain: "example.test" } as const;
const CSRF = { [CSRF_HEADER]: "1" };

type Playwright = PlaywrightWorkerArgs["playwright"];

/** One delivery from outside: a fresh request context, so no cookie and no CSRF header can help it. Answers the status. */
async function deliver(playwright: Playwright, url: string, token: string, body: unknown) {
  const outside = await playwright.request.newContext();
  try {
    const res = await outside.post(url, {
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      data: JSON.stringify(body),
    });
    return { status: res.status(), body: (await res.json()) as { rowCount?: number } };
  } finally {
    await outside.dispose();
  }
}

const section = (page: Page) => page.getByRole("region", { name: "Incoming webhook" });
const tokenField = (page: Page) => page.getByRole("textbox", { name: "New ingest token" });

test.describe("HEL-604 incoming webhook source", () => {
  test("a free user sees no tile and cannot create one", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "wh-free", isolate: true });
    const me = (await (await request.get("/api/auth/me")).json()) as {
      features: Record<string, boolean>;
    };
    expect(me.features.webhookSource).toBe(false);

    await page.goto("/sources");
    await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
    const tiles = page.getByRole("radiogroup", { name: "Source type" });
    await expect(tiles.getByRole("radio", { name: "CSV File" })).toBeVisible();
    await expect(tiles.getByRole("radio", { name: "Incoming webhook" })).toHaveCount(0);

    const direct = await request.post("/api/sources", {
      headers: CSRF,
      data: { name: "HEL-604 refused", type: "webhook", config: {} },
    });
    expect(direct.status()).toBe(403);
  });

  test("create, token, delivery without a session, preview, rotate and revoke", async ({
    page,
    request,
    context,
    playwright,
  }) => {
    test.setTimeout(150_000);
    await context.grantPermissions(["clipboard-read", "clipboard-write"]);
    await registerAndLogin(page, request, { ...AUTH, label: "wh-owner", isolate: true });
    setUserTierForTest(await currentUserId(request), "owner");

    await page.goto("/sources");
    await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
    const dialog = page.getByRole("dialog");
    await dialog.getByRole("radio", { name: "Incoming webhook" }).click();
    await dialog.getByLabel("Source name").fill("HEL-604 orders");
    await dialog.getByLabel("Row path (optional)").fill("data.items");
    await dialog.getByRole("button", { name: "Create source" }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await page
      .locator("#app-main-content")
      .getByRole("link", { name: "HEL-604 orders", exact: true })
      .click();

    await expect(section(page).getByText("No active token")).toBeVisible();
    await expect(section(page).getByText("No deliveries yet.")).toBeVisible();
    await expect(page.getByRole("button", { name: /refresh source/i })).toHaveCount(0);
    const url = (await page.getByTestId("webhook-url").textContent())!;
    expect(url).toMatch(/\/api\/ingest\/webhook\/[0-9a-f-]{36}$/);

    await page.getByRole("button", { name: "Create token" }).click();
    await expect(tokenField(page)).toBeFocused();
    const first = await tokenField(page).inputValue();
    expect(first).toMatch(/^helio_whk_[A-Za-z0-9_-]{43}$/);
    await page.getByRole("button", { name: "Copy token" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Token copied" })).toBeVisible();
    expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(first);
    expect(await page.evaluate(() => JSON.stringify({ ...localStorage }))).not.toContain(first);
    expect(page.url()).not.toContain(first);

    const sent = await deliver(playwright, url, first, {
      data: {
        items: [
          { sku: "A-1", qty: 2 },
          { sku: "B-2", qty: 1 },
        ],
      },
    });
    expect(sent.status).toBe(200);
    expect(sent.body.rowCount).toBe(2);

    // Left and reopened: only the state, never the token.
    await page.reload();
    await expect(section(page).getByText("Active token")).toBeVisible();
    await expect(section(page).getByText(/2 rows/)).toBeVisible();
    await expect(tokenField(page)).toHaveCount(0);
    expect(await page.content()).not.toContain(first);
    await page.getByRole("button", { name: "Preview" }).click();
    await expect(page.getByRole("cell", { name: "B-2" })).toBeVisible();

    await page.getByRole("button", { name: "Replace token" }).click();
    await expect(page.getByRole("button", { name: "Cancel replace token" })).toBeFocused();
    await page.getByRole("button", { name: "Confirm replace token" }).click();
    await expect(tokenField(page)).toBeFocused();
    const second = await tokenField(page).inputValue();
    expect(second).not.toBe(first);
    const one = { data: { items: [{ sku: "C-3", qty: 5 }] } };
    expect((await deliver(playwright, url, first, one)).status).toBe(401);
    expect((await deliver(playwright, url, second, one)).status).toBe(200);

    await page.getByRole("button", { name: "Revoke token" }).click();
    await page.getByRole("button", { name: "Confirm revoke token" }).click();
    await expect(section(page).getByText("No active token")).toBeVisible();
    await expect(page.getByRole("button", { name: "Create token" })).toBeFocused();
    await expect(tokenField(page)).toHaveCount(0);
    expect((await deliver(playwright, url, second, one)).status).toBe(401);
  });

  test("the section fits a desktop and a phone in both themes", async ({
    page,
    request,
    playwright,
  }) => {
    test.setTimeout(150_000);
    await registerAndLogin(page, request, { ...AUTH, label: "wh-layout" });
    setUserTierForTest(await currentUserId(request), "owner");
    const created = await request.post("/api/sources", {
      headers: CSRF,
      data: { name: "HEL-604 layout", type: "webhook", config: {} },
    });
    expect(created.status()).toBe(201);
    const id = ((await created.json()) as { source: { id: string } }).source.id;
    const minted = await request.post(`/api/data-sources/${id}/ingest-token`, { headers: CSRF });
    expect(minted.status()).toBe(201);
    const { token } = (await minted.json()) as { token: string };
    const base = new URL(minted.url()).origin;
    const sent = await deliver(playwright, `${base}/api/ingest/webhook/${id}`, token, [
      { sku: "A-1", qty: 2 },
    ]);
    expect(sent.status).toBe(200);

    for (const theme of ["light", "dark"] as const) {
      for (const [width, height] of [
        [1280, 900],
        [390, 844],
      ]) {
        const tag = `${theme}-${width}`;
        await page.setViewportSize({ width, height });
        await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
        await page.goto(`/sources/${id}`);
        await expect(section(page).getByText("Active token")).toBeVisible();
        await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
        await shot(section(page), `active-${tag}`);
        await shot(page, `page-${tag}`);

        await page.getByRole("button", { name: "Replace token" }).click();
        await shot(section(page), `confirm-${tag}`);
        await page.getByRole("button", { name: "Confirm replace token" }).click();
        await expect(tokenField(page)).toBeFocused();
        await shot(section(page), `token-${tag}`);
        await expectNoSidewaysScroll(page, width, tag);

        await page.getByRole("button", { name: "Revoke token" }).click();
        await page.getByRole("button", { name: "Confirm revoke token" }).click();
        await expect(section(page).getByText("No active token")).toBeVisible();
        await shot(section(page), `none-${tag}`);
        await expectNoSidewaysScroll(page, width, tag);
        const again = await request.post(`/api/data-sources/${id}/ingest-token`, { headers: CSRF });
        expect(again.status()).toBe(201);
      }

      // The add-source form, in this theme on the phone.
      await page.goto("/sources");
      await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
      const dialog = page.getByRole("dialog");
      await dialog.getByRole("radio", { name: "Incoming webhook" }).click();
      await expect(dialog.getByLabel("Row path (optional)")).toBeVisible();
      await shot(page, `form-${theme}-390`);
      await page.keyboard.press("Escape");
    }
  });
});

// The detail header is shared by every kind, and "Incoming webhook" is the longest kind label: on a phone the chip moves below the
// name instead of squeezing it. A dataset source is the second kind, with a short label and no header button.
test.describe("HEL-604 source detail header", () => {
  test("keeps the whole name at phone widths in both themes, and one line on a desktop", async ({
    page,
    request,
  }) => {
    test.setTimeout(150_000);
    await registerAndLogin(page, request, { ...AUTH, label: "wh-header" });
    setUserTierForTest(await currentUserId(request), "owner");
    const name = "Warehouse order events";
    const webhook = await request.post("/api/sources", {
      headers: CSRF,
      data: { name, type: "webhook", config: {} },
    });
    expect(webhook.status()).toBe(201);
    const dataset = await request.post("/api/data-sources", {
      headers: CSRF,
      data: { name, type: "static", columns: [{ name: "a", type: "string" }], rows: [["x"]] },
    });
    expect(dataset.status()).toBe(201);
    const ids = [
      ((await webhook.json()) as { source: { id: string } }).source.id,
      ((await dataset.json()) as { id: string }).id,
    ];

    const heading = page.getByRole("heading", { name, level: 3 });
    for (const theme of ["light", "dark"] as const) {
      await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
      for (const id of ids) {
        // One load, then resized: a load per width would run one user into the request budget.
        await page.setViewportSize({ width: 1280, height: 844 });
        await page.goto(`/sources/${id}`);
        // Attached, not visible: a name squeezed to nothing is measured below rather than ending the run here.
        await expect(heading).toBeAttached();
        await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
        for (const width of [1280, 520, 431, 390, 360, 320]) {
          const tag = `${theme}-${width}-${id === ids[0] ? "webhook" : "dataset"}`;
          await page.setViewportSize({ width, height: 844 });
          await shot(page, `header-${tag}`);
          const cut = await heading.evaluate((el) => el.scrollWidth - el.clientWidth);
          expect.soft(cut, `name pixels cut off at ${tag}`).toBeLessThanOrEqual(0);
          // Polled: straight after a resize across a breakpoint the shell can report a few stale pixels for one frame.
          await expect
            .configure({ soft: true })
            .poll(() => page.evaluate(() => document.documentElement.scrollWidth), {
              message: `document width at ${tag}`,
            })
            .toBeLessThanOrEqual(width);
          // Nothing inside the header may pass the panel's own right edge, which the document width alone would not show.
          const past = await page.locator(".source-detail-panel").evaluate((panel) => {
            const edge = panel.getBoundingClientRect().right;
            return [...panel.querySelectorAll(".source-detail-panel__header *")]
              .filter((el) => el.getBoundingClientRect().right > edge + 0.5)
              .map((el) => el.getAttribute("class"));
          });
          expect.soft(past, `header elements past the panel at ${tag}`).toEqual([]);
          if (width === 1280) {
            const nameBox = (await heading.boundingBox())!;
            const chip = (await page.locator(".source-detail-panel__type").first().boundingBox())!;
            expect
              .soft(chip.y, `chip beside the name at ${tag}`)
              .toBeLessThan(nameBox.y + nameBox.height);
          }
        }
      }
    }
  });
});

/** Evidence screenshot under the gitignored e2e-evidence/HEL-604. Opt-in (HEL604_SHOT), so CI does not pay for it. */
async function shot(target: Page | Locator, name: string) {
  if (!process.env.HEL604_SHOT) return;
  await target.screenshot({ path: evidencePath("HEL-604", `${name}.png`) });
}

/** Nothing in the section is wider than the viewport: the long URL and the example wrap instead. */
async function expectNoSidewaysScroll(page: Page, width: number, tag: string) {
  const wide = await section(page).evaluate((root) =>
    [root, ...root.querySelectorAll("*")]
      .filter((el) => el.tagName !== "INPUT")
      .filter((el) => el.getBoundingClientRect().right > window.innerWidth + 0.5)
      .map((el) => el.className.toString()),
  );
  expect(wide, `elements past the right edge at ${tag}`).toEqual([]);
  const doc = await page.evaluate(() => document.documentElement.scrollWidth);
  expect(doc, `document width at ${tag}`).toBeLessThanOrEqual(width);
}
