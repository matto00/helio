import { createHmac, randomBytes } from "node:crypto";

import { expect, test, type Locator, type Page, type PlaywrightWorkerArgs } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { contrast, parseCssColor } from "./support/hel2029-backgrounds";
import { setUserTierForTest } from "./support/historySeed";

// HEL-2271: a webhook source whose sender signs its deliveries (GitHub, Stripe), in a real browser against the real
// backend. The e2e backend turns `webhookSource` on for the owner tier only. GitHub and Stripe are never called: the
// spec signs the bodies itself and sends them as they would, by plain HTTP with no cookie, to the URL the page shows.
// The secrets are made up here and joined from parts.

const AUTH = { prefix: "hel2271", displayName: "HEL-2271", domain: "example.test" } as const;
const CSRF = { [CSRF_HEADER]: "1" };

type Playwright = PlaywrightWorkerArgs["playwright"];

const hex = (secret: string, text: string) =>
  createHmac("sha256", secret).update(text).digest("hex");

const githubHeaders = (secret: string, body: string, event: string) => ({
  "X-Hub-Signature-256": `sha256=${hex(secret, body)}`,
  "X-GitHub-Event": event,
});

function stripeHeaders(secret: string, body: string, t = Math.floor(Date.now() / 1000)) {
  return { "Stripe-Signature": `t=${t},v1=${hex(secret, `${t}.${body}`)},v0=${"0".repeat(64)}` };
}

/** One delivery from outside: a fresh request context, so no cookie and no CSRF header can help it. */
async function deliver(
  playwright: Playwright,
  url: string,
  headers: Record<string, string>,
  body: string,
) {
  const outside = await playwright.request.newContext();
  try {
    const res = await outside.post(url, {
      headers: { ...headers, "Content-Type": "application/json" },
      data: body,
    });
    return { status: res.status(), body: (await res.json()) as { rowCount?: number } };
  } finally {
    await outside.dispose();
  }
}

const section = (page: Page) => page.getByRole("region", { name: "Incoming webhook" });

const storedRows = (page: Page) => page.getByRole("group", { name: "Stored rows" });

/** Creates a source through the add-source form and opens its page; answers its delivery URL. */
async function createInTheForm(
  page: Page,
  service: "GitHub" | "Stripe",
  name: string,
  mode: "Replace all rows" | "Add to the existing rows" = "Replace all rows",
) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("radio", { name: "Incoming webhook" }).click();
  await dialog.getByRole("radio", { name: service }).click();
  await expect(dialog.getByText(/so only the newest is kept/)).toBeVisible();
  await dialog.getByRole("radio", { name: mode }).click();
  await dialog.getByLabel("Source name").fill(name);
  await dialog.getByRole("button", { name: "Create source" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await page.locator("#app-main-content").getByRole("link", { name, exact: true }).click();
  await expect(section(page).getByRole("group", { name: `Set up in ${service}` })).toBeVisible();
  return (await page.getByTestId("webhook-url").textContent())!;
}

test.describe("HEL-2271 signed webhook deliveries", () => {
  test("GitHub: set up, ping, a signed delivery and a wrong signature", async ({
    page,
    request,
    context,
    playwright,
  }) => {
    test.setTimeout(150_000);
    await context.grantPermissions(["clipboard-read", "clipboard-write"]);
    await registerAndLogin(page, request, { ...AUTH, label: "github", isolate: true });
    setUserTierForTest(await currentUserId(request), "owner");
    const url = await createInTheForm(page, "GitHub", "HEL-2271 pushes");

    await expect(section(page).getByText("No signing secret")).toBeVisible();
    await expect(section(page).getByText("No verified delivery yet.")).toBeVisible();
    await expect(page.getByRole("button", { name: /token/i })).toHaveCount(0);
    await page.getByRole("button", { name: "Create secret" }).click();
    const shown = page.getByRole("textbox", { name: "New signing secret" });
    await expect(shown).toBeFocused();
    const secret = await shown.inputValue();
    expect(secret).toMatch(/^helio_whs_[A-Za-z0-9_-]{43}$/);
    await page.getByRole("button", { name: "Copy secret" }).click();
    expect(await page.evaluate(() => navigator.clipboard.readText())).toBe(secret);

    const ping = JSON.stringify({ zen: "Design for failure.", hook_id: 1 });
    const pinged = await deliver(playwright, url, githubHeaders(secret, ping, "ping"), ping);
    expect(pinged).toEqual({ status: 200, body: expect.objectContaining({ rowCount: 0 }) });
    await page.reload();
    await expect(section(page).getByText(/Setup check \(ping\) received/)).toBeVisible();
    await expect(section(page).getByText("Nothing stored yet.")).toBeVisible();
    await expect(shown).toHaveCount(0);
    expect(await page.content()).not.toContain(secret);

    const push = JSON.stringify([{ sku: "A-1" }, { sku: "B-2" }]);
    const stored = await deliver(playwright, url, githubHeaders(secret, push, "push"), push);
    expect(stored.status).toBe(200);
    expect(stored.body.rowCount).toBe(2);
    const wrong = githubHeaders(`${secret}x`, push, "push");
    expect((await deliver(playwright, url, wrong, push)).status).toBe(401);
    await page.reload();
    await expect(section(page).getByText(/^Stored, /)).toBeVisible();
    await expect(section(page).getByText(/Last stored delivery: 2 rows/)).toBeVisible();
    await page.getByRole("button", { name: "Preview" }).click();
    await expect(page.getByRole("cell", { name: "B-2" })).toBeVisible();

    await page.getByRole("button", { name: "Remove secret" }).click();
    await page.getByRole("button", { name: "Confirm remove secret" }).click();
    await expect(page.getByRole("button", { name: "Create secret" })).toBeFocused();
    expect((await deliver(playwright, url, githubHeaders(secret, push, "push"), push)).status).toBe(
      401,
    );
  });

  test("Stripe: paste the secret, a signed delivery, an old one, and the flag turned off", async ({
    page,
    request,
    playwright,
  }) => {
    test.setTimeout(150_000);
    await registerAndLogin(page, request, { ...AUTH, label: "stripe", isolate: true });
    const userId = await currentUserId(request);
    setUserTierForTest(userId, "owner");
    const url = await createInTheForm(
      page,
      "Stripe",
      "HEL-2271 payments",
      "Add to the existing rows",
    );
    await expect(storedRows(page)).toContainText("Adds to the existing rows · Rows stored: 0");
    await expect(storedRows(page)).toContainText("If Stripe retries an event");
    await expect(section(page)).not.toContainText("only the newest event is kept");

    const secret = ["whsec", randomBytes(24).toString("hex")].join("_");
    const field = page.getByLabel("Stripe signing secret");
    await field.fill(secret);
    await page.getByRole("button", { name: "Save secret" }).click();
    await expect(section(page).getByText("Secret stored")).toBeVisible();
    await expect(field).toHaveCount(0);
    expect(await page.content()).not.toContain(secret);
    expect(
      await page.evaluate(() => JSON.stringify([{ ...localStorage }, { ...sessionStorage }])),
    ).not.toContain(secret);

    const event = JSON.stringify({ id: "evt_1", object: "event", data: { object: { a: 1 } } });
    const sent = await deliver(playwright, url, stripeHeaders(secret, event), event);
    expect(sent.status).toBe(200);
    expect(sent.body.rowCount).toBe(1);
    const old = stripeHeaders(secret, event, Math.floor(Date.now() / 1000) - 600);
    expect((await deliver(playwright, url, old, event)).status).toBe(401);
    const next = JSON.stringify({ id: "evt_2", object: "event", data: { object: { a: 2 } } });
    expect((await deliver(playwright, url, stripeHeaders(secret, next), next)).status).toBe(200);
    await page.reload();
    await expect(section(page).getByText(/^Stored, /)).toBeVisible();
    await expect(storedRows(page)).toContainText("Rows stored: 2");

    // The flag is on for the owner tier only.
    setUserTierForTest(userId, "beta");
    await page.reload();
    await expect(section(page).getByText("Secret not accepted")).toBeVisible();
    await expect(section(page).getByText(/turned off for this account/)).toBeVisible();
    await expect(page.getByRole("button", { name: "Replace secret" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Remove secret" })).toBeVisible();
    expect((await deliver(playwright, url, stripeHeaders(secret, event), event)).status).toBe(401);
  });

  test("the form and the signed section fit a desktop and a phone in both themes", async ({
    page,
    request,
    playwright,
  }) => {
    test.setTimeout(150_000);
    await registerAndLogin(page, request, { ...AUTH, label: "layout" });
    setUserTierForTest(await currentUserId(request), "owner");
    const ids: Record<string, string> = {};
    for (const service of ["github", "stripe"]) {
      const created = await request.post("/api/sources", {
        headers: CSRF,
        data: {
          name: `HEL-2271 ${service}`,
          type: "webhook",
          config: { service, ...(service === "stripe" ? { syncMode: "incremental" } : {}) },
        },
      });
      expect(created.status()).toBe(201);
      ids[service] = ((await created.json()) as { source: { id: string } }).source.id;
    }
    const made = await request.post(`/api/data-sources/${ids.github}/signing-secret`, {
      headers: CSRF,
    });
    expect(made.status()).toBe(201);
    const { secret } = (await made.json()) as { secret: string };
    const base = new URL(made.url()).origin;
    const body = JSON.stringify([{ a: 1 }]);
    const sent = await deliver(
      playwright,
      `${base}/api/ingest/webhook/${ids.github}`,
      githubHeaders(secret, body, "push"),
      body,
    );
    expect(sent.status).toBe(200);

    for (const theme of ["light", "dark"] as const) {
      // Each page is loaded once per theme and resized: a load per width would pass the API's rate limit.
      const atEveryWidth = async (name: string) => {
        for (const width of [1280, 390, 375, 360]) {
          await page.setViewportSize({ width, height: 900 });
          // A resize starts CSS transitions; a width read while they run can be a few pixels off.
          await atRest(page);
          await shot(section(page), `${name}-${theme}-${width}`);
          await expectNoSidewaysScroll(page, width, `${name} ${theme}-${width}`);
        }
      };
      await page.setViewportSize({ width: 1280, height: 900 });
      await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);

      await page.goto(`/sources/${ids.github}`);
      await expect(section(page).getByText("Secret stored")).toBeVisible();
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await atEveryWidth("github");
      await page.getByRole("button", { name: "Replace secret" }).click();
      await atEveryWidth("github-confirm");
      await page.getByRole("button", { name: "Confirm replace secret" }).click();
      await expect(page.getByRole("textbox", { name: "New signing secret" })).toBeFocused();
      await atEveryWidth("github-reveal");

      await page.goto(`/sources/${ids.stripe}`);
      await expect(page.getByLabel("Stripe signing secret")).toBeVisible();
      await expect(storedRows(page)).toContainText("If Stripe retries an event");
      await atEveryWidth("stripe");

      await page.setViewportSize({ width: 1280, height: 900 });
      await page.goto("/sources");
      await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
      const dialog = page.getByRole("dialog");
      await dialog.getByRole("radio", { name: "Incoming webhook" }).click();
      await dialog.getByRole("radio", { name: "Stripe" }).click();
      // Colour, so both themes: the pressed option of each choice has a fill that stands out from the dialog.
      for (const name of [SENDERS, "Each delivery"]) {
        const ratio = await selectedFillContrast(dialog.getByRole("radiogroup", { name }));
        expect.soft(ratio, `${name}: pressed option, ${theme}`).toBeGreaterThanOrEqual(1.1);
      }
      for (const mode of ["Replace all rows", "Add to the existing rows"]) {
        await dialog.getByRole("radio", { name: mode }).click();
        for (const width of [1280, 390, 375, 360]) {
          await page.setViewportSize({ width, height: 900 });
          const tag = `${theme}-${width}-${mode.split(" ")[0]}`;
          // Each choice's highlight slides to the pressed option: shoot and measure it at rest.
          await atRest(page);
          await shot(page, `form-${tag}`);
          for (const name of [SENDERS, "Each delivery"]) {
            await expectOptionsInside(dialog.getByRole("radiogroup", { name }), tag);
          }
          const past = await dialog.evaluate((root) =>
            [...root.querySelectorAll("*")]
              .filter((el) => el.getBoundingClientRect().right > window.innerWidth + 0.5)
              .map((el) => el.getAttribute("class")),
          );
          expect(past, `form elements past the right edge at ${tag}`).toEqual([]);
        }
      }
      await page.keyboard.press("Escape");
    }
  });
});

/** Evidence screenshot under the gitignored e2e-evidence/HEL-2271. Opt-in (HEL2271_SHOT), so CI does not pay for it. */
async function shot(target: Page | Locator, name: string) {
  if (!process.env.HEL2271_SHOT) return;
  await target.screenshot({ path: evidencePath("HEL-2271", `${name}.png`) });
}

/** No CSS transition or animation is running. */
async function atRest(page: Page) {
  await expect
    .poll(() => page.evaluate(() => document.getAnimations().length), { timeout: 5_000 })
    .toBe(0);
}

const SENDERS = "Who sends the data?";

/** The pressed option's fill against the first painted surface behind the choice. */
async function selectedFillContrast(group: Locator) {
  const colors = await group.evaluate((el) => {
    const paint = (e: Element) => getComputedStyle(e).backgroundColor;
    const clear = (v: string) => v === "rgba(0, 0, 0, 0)" || v === "transparent";
    let behind: Element | null = el;
    while (behind !== null && clear(paint(behind))) behind = behind.parentElement;
    const fill = el.querySelector(".ui-segmented__indicator")!;
    return { fill: paint(fill), behind: behind === null ? "none" : paint(behind) };
  });
  return contrast(parseCssColor(colors.fill), parseCssColor(colors.behind));
}

/** Every sender lies inside the choice's own box, with its label uncut: the page's edge alone would not show it. */
async function expectOptionsInside(group: Locator, tag: string) {
  const outside = await group.evaluate((root) => {
    const box = root.getBoundingClientRect();
    return [...root.querySelectorAll("[role=radio]")]
      .filter((el) => {
        const r = el.getBoundingClientRect();
        return (
          r.left < box.left - 0.5 || r.right > box.right + 0.5 || el.scrollWidth > el.clientWidth
        );
      })
      .map((el) => el.textContent);
  });
  expect(outside, `senders past the control at ${tag}`).toEqual([]);
}

/** Nothing in the section is wider than the viewport: the long URL, the steps and the fields wrap instead. */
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
