import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { AUTH } from "./support/hel1756-popover-viewport-fit";

// HEL-1756 -- the panel provenance popover keeps all of its content reachable inside the viewport. Before this change
// it was placed from the trigger rect alone (below unless under 320px of room, with no measurement of its own height),
// so in a short window a trigger mid-viewport pushed it past an edge. Each case opens the popover from a real card
// trigger, waits for its content, scrolls the last section into view inside the popover and asserts the popover is
// inside the viewport and that `document.elementFromPoint` at the section's centre returns it. The dashboard appearance editor
// grows after it opens (contrast warning, save error) and is covered the same way; UserMenu was probed and fits (probes.md). The throwaway user
// is recorded by registerUser and deleted by exact id in the run's global teardown.

// ---- Dashboard appearance editor (desktop only: App.css hides it at 768px and narrower) ----

const CSRF = { "X-Helio-Requested-With": "1" };

/** A preset that trips the contrast warning in this theme (the dark-surface presets in light, the pale ones in dark). */
const WARNING_PRESET = { light: "Twilight", dark: "Paper" } as const;

async function openEditor(page: Page, theme: "light" | "dark") {
  const res = await page.request.post("/api/dashboards", {
    data: { name: `HEL-1756 editor ${theme}` },
    headers: CSRF,
  });
  expect(res.status()).toBe(201);
  const { id } = (await res.json()) as { id: string };
  await page.goto(`/dashboards/${id}`);
  const trigger = page
    .getByRole("button", { name: "Customize dashboard appearance" })
    .locator("visible=true");
  await expect(trigger).toHaveCount(1, { timeout: 20_000 });
  await trigger.click();
  const form = page.locator("form.popover__panel");
  await expect(form).toBeVisible();
  // HEL-2029: the editor opens on its kind picker; the colour presets, colour fields and the contrast warning this file
  // exercises belong to the Color kind, which is also its tallest body, so the fit assertions stay the strictest.
  await form.getByRole("radio", { name: "Color" }).click();
  await expect(form.getByRole("radio", { name: "Color" })).toHaveAttribute("aria-checked", "true");
  return form;
}

/** Whether the element's centre is hit-testable right now and the form sits inside the viewport. */
function probeInEditor(page: Page, selector: string) {
  return page.evaluate((sel) => {
    const form = document.querySelector("form.popover__panel") as HTMLElement;
    const el = form.querySelector(sel) as HTMLElement;
    const f = form.getBoundingClientRect();
    const r = el.getBoundingClientRect();
    const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    return {
      innerHeight: window.innerHeight,
      formTop: f.top,
      formBottom: f.bottom,
      formLeft: f.left,
      top: r.top,
      bottom: r.bottom,
      hit: hit === el || (hit !== null && el.contains(hit)),
    };
  }, selector);
}

for (const theme of ["light", "dark"] as const) {
  for (const height of [400, 320]) {
    test(`appearance editor: Save and a save error stay reachable after the contrast warning (1280x${height}, ${theme})`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await page.setViewportSize({ width: 1280, height: 900 });
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `editor-${height}-${theme}`,
        isolate: true,
      });
      await page.setViewportSize({ width: 1280, height });
      const form = await openEditor(page, theme);
      await page
        .getByRole("group", { name: "Dashboard appearance presets" })
        .getByRole("button", { name: WARNING_PRESET[theme], exact: true })
        .click();
      await expect(form.getByRole("alert").filter({ hasText: "Low contrast" })).toBeVisible();

      const save = form.getByRole("button", { name: "Save dashboard style" });
      await save.scrollIntoViewIfNeeded();
      await expect
        .poll(
          async () => {
            const p = await probeInEditor(page, ".dashboard-appearance-editor__save");
            return (
              p.formTop >= 0 && p.formBottom <= p.innerHeight && p.formLeft >= 8 - 0.5 && p.hit
            );
          },
          { message: "form inside the viewport and Save hit-testable", timeout: 4_000 },
        )
        .toBe(true);

      // A failed save adds an inline error under Save: it must be reachable too.
      await page.route("**/api/dashboards/*", (route) =>
        route.request().method() === "PATCH"
          ? route.fulfill({ status: 500, body: "{}" })
          : route.continue(),
      );
      await save.click();
      const error = form.locator(".inline-error");
      await expect(error).toContainText("Failed to save dashboard appearance.");
      await error.scrollIntoViewIfNeeded();
      await expect
        .poll(
          async () => {
            const p = await probeInEditor(page, ".inline-error");
            return p.formBottom <= p.innerHeight && p.bottom <= p.innerHeight && p.hit;
          },
          { message: "the save error inside the viewport and hit-testable", timeout: 4_000 },
        )
        .toBe(true);
    });
  }
}

test("appearance editor: tabbing between controls and clicking the colour input keep it open", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 1280, height: 900 });
  await registerAndLogin(page, request, { ...AUTH, label: "editor-focus", isolate: true });
  const form = await openEditor(page, "dark");
  const first = form
    .getByRole("group", { name: "Dashboard appearance presets" })
    .getByRole("button")
    .first();
  await first.focus();
  await page.keyboard.press("Tab");
  await page.keyboard.press("Tab");
  await expect(form).toBeVisible();
  await form.getByLabel("Dashboard background color").click();
  await expect(form).toBeVisible();
  await form.getByLabel("Dashboard grid background color").focus();
  await expect(form).toBeVisible();
});

for (const theme of ["light", "dark"] as const) {
  test(`appearance editor: a save error alone (no contrast warning) stays reachable (1280x320, ${theme})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, {
      ...AUTH,
      label: `editor-error-${theme}`,
      isolate: true,
    });
    await page.setViewportSize({ width: 1280, height: 320 });
    const form = await openEditor(page, theme);
    await page.route("**/api/dashboards/*", (route) =>
      route.request().method() === "PATCH"
        ? route.fulfill({ status: 500, body: "{}" })
        : route.continue(),
    );
    await form.getByRole("button", { name: "Save dashboard style" }).click();
    const error = form.locator(".inline-error");
    await expect(error).toContainText("Failed to save dashboard appearance.");
    await error.scrollIntoViewIfNeeded();
    await expect
      .poll(
        async () => {
          const p = await probeInEditor(page, ".inline-error");
          return p.formBottom <= p.innerHeight && p.bottom <= p.innerHeight && p.hit;
        },
        { message: "the save error inside the viewport and hit-testable", timeout: 4_000 },
      )
      .toBe(true);
  });
}

// A keyboard user opens the editor with Enter on its trigger: focus must land inside the form (it is portalled to the end of
// <body>), and a real Tab must keep it open with focus inside it (the hook closes a popover whose focus leaves trigger+panel).
for (const theme of ["light", "dark"] as const) {
  test(`appearance editor: a keyboard open puts focus in the form and Tab keeps it open (${theme})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: `editor-kbd-${theme}`, isolate: true });
    const res = await page.request.post("/api/dashboards", {
      data: { name: `HEL-1756 kbd ${theme}` },
      headers: CSRF,
    });
    const { id } = (await res.json()) as { id: string };
    await page.goto(`/dashboards/${id}`);
    const trigger = page
      .getByRole("button", { name: "Customize dashboard appearance" })
      .locator("visible=true");
    await expect(trigger).toHaveCount(1, { timeout: 20_000 });
    await trigger.focus();
    await page.keyboard.press("Enter");
    const form = page.locator("form.popover__panel");
    await expect(form).toBeVisible();
    const focusInForm = () =>
      page.evaluate(
        () => document.querySelector("form")?.contains(document.activeElement) ?? false,
      );
    await expect.poll(focusInForm).toBe(true);
    await page.keyboard.press("Tab");
    await expect(form).toBeVisible();
    expect(await focusInForm()).toBe(true);
  });
}
