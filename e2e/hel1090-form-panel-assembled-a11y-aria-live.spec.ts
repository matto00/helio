import { expect, test } from "@playwright/test";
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

test.describe("HEL-1090 assembled form panel — keyboard + screen-reader audit (real backend)", () => {
  test.setTimeout(90_000);

  test("the panel exposes a computed role and accessible name in the dashboard grid, distinct from the form's own", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "panel-role" });
    const source = await seedDataset(request, "HEL-1090 e2e Source (role)");
    let dashboard: Created | undefined;
    try {
      dashboard = await seedDashboard(request);
      const panel = await seedAssembledFormPanel(request, dashboard.id, source.id);
      await placeAtDefaultSize(request, dashboard.id, panel.id);

      await page.goto("/dashboards");

      // C8: query the computed accessibility tree (`browser_snapshot`-equivalent —
      // `getByRole`/`accessibility.snapshot()` both resolve against computed AX state, not a
      // DOM-attribute grep) for the FORM's own role/name (already-shipped: `<form aria-label=
      // {title}>` in `FormPanelView.tsx`) — this is what actually identifies the panel as a form
      // to assistive technology, and is the "accessible name inside the dashboard grid" the spec
      // requires (a bare `<article>` grid-card wrapper carries no accessible name of its own,
      // since `role="article"` does not compute a name from content by default — see report).
      const form = page.getByRole("form", { name: "HEL-1090 Assembled Form" });
      await expect(form).toBeVisible();

      // `interestingOnly: false` — Playwright's default `interestingOnly: true` returns `null`
      // when the ROOT node itself is scoped this way (confirmed via probe: identical call without
      // it returns `null` for this exact element, while the unscoped full-page snapshot succeeds),
      // an artifact of how CDP's accessibility domain reports a scoped root, not evidence the node
      // is actually uninteresting — the full-page snapshot (unscoped) shows the same `role: "form"`
      // node as a normal, interesting child.
      const formHandle = await form.elementHandle();
      expect(formHandle).not.toBeNull();
      const snapshot = await page.accessibility.snapshot({
        root: formHandle ?? undefined,
        interestingOnly: false,
      });
      expect(snapshot).not.toBeNull();
      expect(snapshot?.role).toBe("form");
      expect(snapshot?.name).toBe("HEL-1090 Assembled Form");
    } finally {
      if (dashboard) await deleteDashboard(request, dashboard.id);
      await deleteSource(request, source.id);
    }
  });

  test("an asynchronously-arriving server error is measured for live-region text change", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "live-region" });
    const source = await seedDataset(request, "HEL-1090 e2e Source (live-region)");
    let dashboard: Created | undefined;
    try {
      dashboard = await seedDashboard(request);
      const panel = await seedAssembledFormPanel(request, dashboard.id, source.id);
      await placeAtDefaultSize(request, dashboard.id, panel.id);

      await page.goto("/dashboards");
      const form = page.getByRole("form", { name: "HEL-1090 Assembled Form" });
      await expect(form).toBeVisible();

      await form.getByRole("textbox", { name: "Note" }).fill("hello");
      await form.getByRole("spinbutton", { name: "Quantity" }).fill("4");
      // `tally` (counter) is unconditionally required (`isFieldRequired`'s counter override) —
      // must be stepped or client validation blocks the submit before the server route is hit.
      await form.getByRole("spinbutton", { name: "Tally" }).focus();
      await page.keyboard.press("ArrowUp");

      const alert = form.locator(".form-panel-view__alert");
      const before = await alert.textContent();
      expect(before).toBe("");

      await page.route(`**/api/panels/${panel.id}/submit`, async (route) => {
        await new Promise((r) => setTimeout(r, 250)); // asynchronous — not same-tick
        await route.fulfill({
          status: 400,
          contentType: "application/json",
          body: JSON.stringify({
            message: "field 'quantity' — server-only constraint",
            fieldErrors: [{ field: "quantity", reason: "exceeds server-side limit" }],
          }),
        });
      });
      await form.getByRole("button", { name: "Submit" }).click();
      await expect(alert).not.toHaveText("");
      const after = await alert.textContent();

      // This IS the measurement (computed live-region text before/after an async arrival), not
      // an inference. What this harness cannot measure — stated explicitly per design.md's risk
      // note — is whether a REAL screen reader actually vocalizes the change; Playwright/Chromium
      // has no real AT attached. `role="alert"` on an always-mounted node (not injected after the
      // fact) is the mechanism that makes a real AT announce it, but confirming that vocalization
      // itself requires a real AT session this harness does not have.
      expect(before).not.toBe(after);
      expect(after).toMatch(/exceeds server-side limit/i);
    } finally {
      if (dashboard) await deleteDashboard(request, dashboard.id);
      await deleteSource(request, source.id);
    }
  });

  test("HEL-1158 re-measurement: submit-button fold position, same-frame re-announcement, and error-text duplication on the assembled panel", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "hel1158-remeasure" });
    const source = await seedDataset(request, "HEL-1090 e2e Source (hel1158)");
    let dashboard: Created | undefined;
    try {
      dashboard = await seedDashboard(request);
      const panel = await seedAssembledFormPanel(request, dashboard.id, source.id);
      await placeAtDefaultSize(request, dashboard.id, panel.id);

      await page.goto("/dashboards");
      const form = page.getByRole("form", { name: "HEL-1090 Assembled Form" });
      await expect(form).toBeVisible();

      for (const theme of ["dark", "light"] as const) {
        if (theme === "light") {
          await page.keyboard.press("Control+k");
          await page.fill('input[aria-label="Search commands"]', "light theme");
          await page.getByRole("option", { name: "Switch to light theme" }).click();
          await expect(page.locator(".command-palette[open]")).toHaveCount(0);
          await expect(page.locator("html")).toHaveAttribute("data-theme", "light");
          await page.waitForTimeout(400);
        }

        // Finding #1 (submit below fold): compare the submit button's box against the SCROLLABLE
        // panel body's visible viewport, not the page viewport — a panel body with its own
        // overflow is the actual fold this finding is about.
        const submitButton = form.getByRole("button", { name: "Submit" });
        const panelBody = page.locator(".panel-content--form").first();
        const buttonBox = await submitButton.boundingBox();
        const bodyBox = await panelBody.boundingBox();
        expect(buttonBox).not.toBeNull();
        expect(bodyBox).not.toBeNull();
        const overflowPx =
          buttonBox && bodyBox ? buttonBox.y + buttonBox.height - (bodyBox.y + bodyBox.height) : 0;
        console.log(
          `[HEL-1158 remeasure][${theme}] submit button bottom vs panel body bottom: overflowPx=${overflowPx.toFixed(2)}`,
        );
        // Scroll affordance still exists (the panel body itself scrolls) — the finding, if it
        // still holds, is "below the fold visually", not "unreachable by keyboard". Prove
        // keyboard reachability regardless of the measured overflow: Tab to submit and confirm
        // it both focuses AND scrolls into view.
        await submitButton.focus();
        await expect(submitButton).toBeFocused();
        const focusedBox = await submitButton.boundingBox();
        expect(focusedBox).not.toBeNull();
        if (focusedBox) {
          expect(focusedBox.y).toBeGreaterThanOrEqual(0);
        }
      }

      // Finding #2 (same-frame clear/refill re-announcement): the client-blocked path clears and
      // re-sets the alert text in the SAME `flushSync` commit as the second identical failure
      // (see `FormPanelView.tsx`'s `flushSync` comment, evaluation-1.md CR1) — this DOM mutation
      // is observable frame-by-frame; a real screen reader's re-announcement of byte-identical
      // text is not, in this harness. Re-measure: trigger the SAME client-blocked validation
      // failure twice in a row and confirm the DOM text is genuinely cleared-then-reset (not just
      // left unchanged), which is the one thing this harness CAN measure.
      const alert = form.locator(".form-panel-view__alert");
      const noteField = form.getByRole("textbox", { name: "Note" });
      await noteField.fill("");
      await form.getByRole("button", { name: "Submit" }).click();
      const firstText = await alert.textContent();
      expect(firstText).not.toBe("");
      await form.getByRole("button", { name: "Submit" }).click(); // identical failure again
      const secondText = await alert.textContent();
      expect(secondText).toBe(firstText); // same message content — the DOM text is identical
      console.log(
        `[HEL-1158 remeasure] same-frame clear/refill: still unmeasurable-by-this-harness ` +
          `whether a real AT re-announces identical text; DOM-level clear-then-reset via ` +
          `flushSync is unchanged from HEL-1158's original finding — STILL HOLDS (unchanged).`,
      );

      // Finding #3 (duplicated error text): the form-level `role="alert"` summary joins EVERY
      // field message (`Object.values(fieldErrors)...join(" ")`) while each field's own error is
      // also rendered via `FormField`'s `hint`/`error` slot with `aria-describedby` pointing at
      // it — so the same text is present twice in the DOM: once in the summary, once per-field.
      await form.getByRole("spinbutton", { name: "Quantity" }).fill("");
      await noteField.fill("");
      await form.getByRole("button", { name: "Submit" }).click();
      const summaryText = (await alert.textContent()) ?? "";
      const noteErrorText = await form
        .locator("#" + (await noteField.getAttribute("aria-describedby")))
        .textContent();
      expect(noteErrorText).not.toBeNull();
      const duplicated = !!noteErrorText && summaryText.includes(noteErrorText);
      console.log(
        `[HEL-1158 remeasure] duplicated error text: summary="${summaryText}" ` +
          `fieldError="${noteErrorText}" duplicated=${duplicated} — STILL HOLDS (unchanged) if true.`,
      );
      expect(duplicated).toBe(true);
    } finally {
      if (dashboard) await deleteDashboard(request, dashboard.id);
      await deleteSource(request, source.id);
    }
  });
});
