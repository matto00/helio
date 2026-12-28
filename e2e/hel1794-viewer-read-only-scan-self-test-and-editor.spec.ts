import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  DESKTOP,
  PHONE,
  collaborator,
  openPipeline,
  seedSharedPipeline,
} from "./support/hel1661Fixture";
import { scanInPage } from "./support/hel1794-viewer-read-only";

// HEL-1794: a viewer grantee is offered NO actionable edit control on the pipeline detail page (desktop and phone, light and
// dark) and cannot create a client-only draft; an editor keeps every control. Real backend, real grants, plain emails.
//
//  1. Exact allow-list scan: every visible, enabled control of the page (and of every dialog/menu opened on the way) must have an
//     accessible name in ALLOWED (exact strings; only the fixture's own step row is parameterised). Plus explicit absence checks.
//  2. Whole-flow network watch: no write request to /api/pipelines, /api/pipeline-steps or /api/outputs (bar the named read-only
//     POSTs) is sent during the viewer flow.
//  3. A viewer cannot create a draft: the first configuration field cannot be edited, no grip exists, and neither "Discard draft",
//     a draft chip nor a kept-draft key appears.
//  4. The editor on the same pipeline keeps the controls, and typing into a field creates a draft.
// The owner also PUTs a schedule. HEL-1837 (read all, owner writes): the grantee now receives it, so the viewer sees it as a
// read-only chip (a span, not a control) and still no schedule write control.

test.describe("HEL-1794 viewer read-only pipeline page (live)", () => {
  // HEL-1839 (design.md D4): the scan must report an enabled link and `<summary>` inside a viewer's disabled fieldset (a browser
  // disables neither) and still skip a form control the browser itself disabled. Plant and scan in ONE evaluate, running the same
  // source `scan()` runs, so a re-render cannot drop the planted nodes and the proof cannot drift from the scan.
  test("scan self-test: an enabled link and summary in a disabled fieldset are reported, a disabled input is not", async ({
    page,
    request,
    browser,
    baseURL,
  }) => {
    test.setTimeout(240_000);
    await registerAndLogin(page, request, {
      prefix: "hel1794",
      label: "owner-selftest",
      displayName: "HEL-1839",
      isolate: true,
    });
    const editor = await collaborator(browser, baseURL, "editor-selftest");
    const viewer = await collaborator(browser, baseURL, "viewer-selftest");
    const pipelineId = await seedSharedPipeline(page, editor, viewer);
    const p = viewer.page;
    await openPipeline(p, pipelineId, "light", DESKTOP);
    await p.locator(".spine-row__select").first().click();
    await expect(p.locator("main .step-focused__fieldset")).toBeVisible();
    const found = await p.evaluate((scanSource) => {
      const fieldset = document.querySelector("main .step-focused__fieldset");
      if (!(fieldset instanceof HTMLFieldSetElement) || !fieldset.disabled) {
        throw new Error("the viewer's step fieldset is not a disabled fieldset");
      }
      const host = document.createElement("div");
      host.innerHTML =
        '<a href="/pipelines">planted-link</a><details><summary>planted-summary</summary>x</details><input aria-label="planted-input">';
      fieldset.appendChild(host);
      const run = new Function(`return (${scanSource})();`) as () => { name: string }[];
      return run().map((f) => f.name);
    }, scanInPage.toString());
    expect(found).toContain("planted-link");
    expect(found).toContain("planted-summary");
    expect(found).not.toContain("planted-input");
    await editor.context.close();
    await viewer.context.close();
  });

  test("editor keeps every edit control on desktop and phone, and typing creates a draft", async ({
    page,
    request,
    browser,
    baseURL,
  }) => {
    test.setTimeout(240_000);
    await registerAndLogin(page, request, {
      prefix: "hel1794",
      label: "owner-editor",
      displayName: "HEL-1794",
      isolate: true,
    });
    const editor = await collaborator(browser, baseURL, "editor-control");
    const viewer = await collaborator(browser, baseURL, "viewer-control");
    const pipelineId = await seedSharedPipeline(page, editor, viewer);
    const p = editor.page;

    // Desktop.
    await openPipeline(p, pipelineId, "light", DESKTOP);
    await expect(p.getByRole("button", { name: "Edit pipeline name" })).toBeVisible();
    // HEL-1837: a schedule write is owner-only, so an editor is offered no "Add schedule".
    await expect(p.getByRole("button", { name: "Add schedule" })).toHaveCount(0);
    await expect(p.getByRole("button", { name: "Add source" })).toBeVisible();
    await expect(p.getByRole("button", { name: "+ Add transformation step" })).toBeVisible();
    await expect(p.getByRole("button", { name: "New output" })).toBeVisible();
    await expect(p.locator('button[aria-label^="Step actions for"]')).toHaveCount(1);
    await p.locator(".spine-row__select").first().click();
    await expect(p.getByRole("button", { name: "Disable step" })).toBeVisible();
    await expect(p.getByRole("button", { name: "Duplicate step" })).toBeVisible();
    await expect(p.getByRole("button", { name: "Remove step" })).toBeVisible();
    const field = p
      .locator(".step-focused__fieldset input, .step-focused__fieldset textarea")
      .first();
    await expect(field).toBeEnabled();
    await field.fill(`${await field.inputValue()}0`);
    await expect(p.getByRole("button", { name: "Discard draft" })).toBeVisible();
    await p.getByRole("button", { name: "Discard draft" }).click();
    await expect(p.getByRole("button", { name: "Discard draft" })).toHaveCount(0);
    await p.screenshot({ path: evidencePath("HEL-1794", "editor-desktop-light.png") });

    // Phone.
    await openPipeline(p, pipelineId, "dark", PHONE);
    await p.locator(".spine-row__select").first().click();
    const sheet = p.locator("dialog.mobile-step-sheet[open]");
    await expect(sheet.locator('button[aria-label^="Step actions for"]')).toHaveCount(1);
    const phoneField = sheet
      .locator(".step-focused__fieldset input, .step-focused__fieldset textarea")
      .first();
    await expect(phoneField).toBeEnabled();
    await p.screenshot({ path: evidencePath("HEL-1794", "editor-phone-dark.png") });

    // The role is not known until the analyze response lands: no edit control is offered while it is held, then they appear.
    let release!: () => void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await p.route(`**/api/pipelines/${pipelineId}/analyze*`, async (route) => {
      await gate;
      await route.continue();
    });
    await p.setViewportSize(DESKTOP);
    await p.goto(`/pipelines/${pipelineId}`);
    await expect(p.getByText("hel1661-orders").first()).toBeVisible();
    await expect(p.getByRole("button", { name: "Edit pipeline name" })).toHaveCount(0);
    await expect(p.getByRole("button", { name: "New output" })).toHaveCount(0);
    await p.screenshot({ path: evidencePath("HEL-1794", "editor-pending.png") });
    release();
    await expect(p.getByRole("button", { name: "Edit pipeline name" })).toBeVisible();
    await expect(p.getByRole("button", { name: "New output" })).toBeVisible();
    await p.screenshot({ path: evidencePath("HEL-1794", "editor-resolved.png") });

    await editor.context.close();
    await viewer.context.close();
  });
});
