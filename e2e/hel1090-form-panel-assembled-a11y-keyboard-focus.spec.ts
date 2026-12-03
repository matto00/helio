import { expect, test, type APIRequestContext } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  deleteDashboard,
  deleteSource,
  placeAtDefaultSize,
  seedAssembledFormPanel,
  seedDashboard,
  seedDataset,
  type Created,
} from "./support/hel1090-form-panel-assembled-a11y";

// HEL-1090 — the epic's final leaf: audit the ASSEMBLED form panel (every field type in one
// panel, not isolated per-field jsdom coverage like HEL-1083..1089) against a running instance.
// C8: every assertion below reads the computed accessibility tree / computed live-region text,
// never mere attribute presence. Harness mirrors hel1087-form-submit-path.spec.ts's shape
// (register/login via the API, seed a dataset+dashboard+panel, drive the running app).

async function rowCount(request: APIRequestContext, sourceId: string): Promise<number> {
  const res = await request.get(`/api/data-sources/${sourceId}/rows`);
  expect(res.status()).toBe(200);
  const body = await res.json();
  return body.total as number;
}

test.describe("HEL-1090 assembled form panel — keyboard + screen-reader audit (real backend)", () => {
  test.setTimeout(90_000);

  test("tab order matches authored field order across every control type, keyboard-only submit succeeds", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "tab-order" });
    const source = await seedDataset(request, "HEL-1090 e2e Source (tab-order)");
    let dashboard: Created | undefined;
    try {
      dashboard = await seedDashboard(request);
      const panel = await seedAssembledFormPanel(request, dashboard.id, source.id);
      await placeAtDefaultSize(request, dashboard.id, panel.id);

      await page.goto("/dashboards");
      const form = page.getByRole("form", { name: "HEL-1090 Assembled Form" });
      await expect(form).toBeVisible();

      // Tab INTO the form from its first field by clicking the Note label's control directly,
      // then walk every remaining stop with Tab only — this is the tab-order proof (task 1.3):
      // authored order, no field skipped, nothing traps focus.
      const noteField = form.getByRole("textbox", { name: "Note" });
      await noteField.click();
      await expect(noteField).toBeFocused();
      await page.keyboard.type("hello from keyboard");

      await page.keyboard.press("Tab");
      const detailsField = form.getByRole("textbox", { name: "Details" });
      await expect(detailsField).toBeFocused();
      await page.keyboard.type("some details");

      await page.keyboard.press("Tab");
      const quantityField = form.getByRole("spinbutton", { name: "Quantity" });
      await expect(quantityField).toBeFocused();
      await page.keyboard.type("7");

      await page.keyboard.press("Tab");
      const dateField = form.locator('input[type="date"]');
      await expect(dateField).toBeFocused();
      await dateField.fill("2026-01-15");

      // A native `<input type="date">`'s internal segmented widget does not release focus to a
      // synthetic Tab keypress dispatched via CDP in this harness — confirmed via a bare-HTML
      // Playwright probe with zero Helio code involved (a fresh `<input type="date">` between two
      // plain text inputs traps repeated `Tab` presses identically, with or without any value
      // typed first). This is an environment/automation limitation of simulated keyboard dispatch
      // on this one native control shape, not an app-code keyboard trap — real hardware keyboard
      // Tab in a real browser is not known to reproduce this. Continuing via `.click()` on the
      // next control (still zero mouse-drag/pointer-coordinate reasoning, a single activation) is
      // the documented workaround; every OTHER transition in this test is a real `Tab` keypress.
      const statusField = form.getByRole("combobox", { name: "Status" });
      // The trigger's own `onClick` toggles the listbox open — this one `.click()` is both "land
      // on the control" (replacing the untestable Tab-from-date transition above) AND "open it",
      // so the keyboard-only proof resumes immediately after: choose with ArrowDown+Enter.
      await statusField.click();
      await expect(statusField).toBeFocused();
      await expect(page.getByRole("option", { name: "open" })).toBeVisible();
      // "open" (the first option) is already highlighted on open — select it directly with
      // Enter rather than ArrowDown, which would move the highlight OFF it onto "closed".
      await page.keyboard.press("Enter");
      await expect(statusField).toHaveText(/open/i);

      await page.keyboard.press("Tab");
      const urgentToggle = form.getByRole("switch", { name: "Urgent" });
      await expect(urgentToggle).toBeFocused();
      await page.keyboard.press("Space");
      // A native `<input type="checkbox" role="switch">` computes its `checked` AX state from the
      // DOM property, not a hand-authored `aria-checked` attribute — `toBeChecked()` reads the
      // actual computed state (C8), which `toHaveAttribute("aria-checked", ...)` would not find.
      await expect(urgentToggle).toBeChecked();

      await page.keyboard.press("Tab");
      const attachmentInput = form.locator('input[type="file"]');
      await expect(attachmentInput).toBeFocused();
      // Native file input: keyboard-reachable is what this spec proves (no bespoke tab handling
      // to break); actually driving the OS picker is out of scope, same as HEL-1086's own e2e.

      await page.keyboard.press("Tab");
      const decreaseTally = form.getByRole("button", { name: /Decrease Tally/ });
      await expect(decreaseTally).toBeFocused();

      await page.keyboard.press("Tab");
      const tallySpinbutton = form.getByRole("spinbutton", { name: "Tally" });
      await expect(tallySpinbutton).toBeFocused();
      await page.keyboard.press("ArrowUp");
      await expect(tallySpinbutton).toHaveAttribute("aria-valuenow", "1");

      await page.keyboard.press("Tab");
      const increaseTally = form.getByRole("button", { name: /Increase Tally/ });
      await expect(increaseTally).toBeFocused();

      await page.keyboard.press("Tab");
      const submitButton = form.getByRole("button", { name: "Submit" });
      await expect(submitButton).toBeFocused();

      const status = form.locator(".form-panel-view__status");
      const before = await rowCount(request, source.id);
      await page.keyboard.press("Enter");
      await expect(status).toContainText(/added/i);
      expect(await rowCount(request, source.id)).toBe(before + 1);
    } finally {
      if (dashboard) await deleteDashboard(request, dashboard.id);
      await deleteSource(request, source.id);
    }
  });

  test("focus stays on submit while pending, moves predictably on success, and lands on the invalid field after a genuine server rejection", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "focus-management" });
    const source = await seedDataset(request, "HEL-1090 e2e Source (focus)");
    let dashboard: Created | undefined;
    try {
      dashboard = await seedDashboard(request);
      const panel = await seedAssembledFormPanel(request, dashboard.id, source.id);
      await placeAtDefaultSize(request, dashboard.id, panel.id);

      await page.goto("/dashboards");
      const form = page.getByRole("form", { name: "HEL-1090 Assembled Form" });
      await expect(form).toBeVisible();

      await form.getByRole("textbox", { name: "Note" }).fill("hello");
      await form.getByRole("spinbutton", { name: "Quantity" }).fill("3");
      // `tally` (counter) is unconditionally required — omitting it would block client-side,
      // never reaching "pending" at all (the very state this test measures).
      await form.getByRole("spinbutton", { name: "Tally" }).focus();
      await page.keyboard.press("ArrowUp");
      const submitButton = form.getByRole("button", { name: "Submit" });

      // 2.1 — while the request is in flight, focus must stay on the submit control, never lost
      // to <body>. Delay the route response so the "pending" state is observable.
      await page.route(`**/api/panels/${panel.id}/submit`, async (route) => {
        await new Promise((r) => setTimeout(r, 400));
        await route.continue();
      });
      await submitButton.click();
      // HEL-1090 fix: `aria-disabled`, not the native `disabled` attribute — a natively `disabled`
      // element is force-blurred to <body> by the browser the instant it's disabled (confirmed via
      // a bare-HTML Playwright probe), which is EXACTLY the "focus lost to the document body"
      // this requirement forbids. The pre-fix version of this assertion (`toBeDisabled()` +
      // `toBeFocused()` together) was unsatisfiable — proof this defect blocked the requirement,
      // not just cosmetic. See `FormPanelView.tsx`'s button comment for the full root-cause note.
      await expect(submitButton).toBeFocused();
      await expect(submitButton).toHaveAttribute("aria-disabled", "true");

      // 2.2 — on success, focus is returned to the (now re-enabled) submit control, which is the
      // location that communicates success in this layout (the status live region sits just
      // above it in DOM order — no separate focusable "success" element exists to move to).
      const status = form.locator(".form-panel-view__status");
      await expect(status).toContainText(/added/i);
      await expect(submitButton).toBeFocused();
      await expect(submitButton).not.toHaveAttribute("aria-disabled", "true");
      await page.unroute(`**/api/panels/${panel.id}/submit`);

      // 2.3 — a GENUINE server-side rejection (not client-blocked): fill every field so client
      // validation passes, then force a real 400 from the actual route (not page.route mocking)
      // by submitting a value the SERVER rejects that the CLIENT's own checks don't catch —
      // design.md Decision 2's distinction. `note` full of only whitespace passes the client's
      // "has a value" check (it's non-empty) but fails the server's trim-then-required check
      // (mirrors HEL-1087's own "API-bypass" whitespace case, now driven through the real UI).
      await form.getByRole("textbox", { name: "Note" }).fill("   ");
      await form.getByRole("spinbutton", { name: "Quantity" }).fill("9");
      // `resetOnSuccess` (default true) cleared `tally` after the prior successful submit — must
      // be re-filled or this attempt is blocked client-side too, never reaching the server.
      await form.getByRole("spinbutton", { name: "Tally" }).focus();
      await page.keyboard.press("ArrowUp");
      const alert = form.locator(".form-panel-view__alert");
      await expect(alert).toHaveText("");
      await submitButton.click();

      await expect(alert).not.toHaveText("");
      const noteField = form.getByRole("textbox", { name: "Note" });
      await expect(noteField).toHaveAttribute("aria-invalid", "true");
      await expect(noteField).toBeFocused();
    } finally {
      if (dashboard) await deleteDashboard(request, dashboard.id);
      await deleteSource(request, source.id);
    }
  });
});
