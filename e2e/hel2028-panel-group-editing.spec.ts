import { expect, test } from "@playwright/test";
import { CSRF, AUTH, card, makeDashboard, makePanel, noScrollbar } from "./support/hel2028Groups";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-2028 evaluation-1: edit mode content-fit for automatic and just-created groups, and the group editor / create step
// styled in both themes. Seeds its own user and dashboards through the API and deletes them by exact id.

test("edit mode: an automatic group and a group created while editing are content-fit and not clipped", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  await page.setViewportSize({ width: 1600, height: 1400 });
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 edit mode fit");
  const img = await makePanel(request, dashboardId, "Auto pair", "image");
  const words = await makePanel(request, dashboardId, "Auto pair", "markdown");
  const first = await makePanel(request, dashboardId, "First loose", "markdown");
  const second = await makePanel(request, dashboardId, "Second loose", "markdown");
  // Store the pair's box far shorter (2 rows) than its content, so a clipped edit-mode block would show.
  const list = await request.get("/api/dashboards?limit=500");
  const current = (
    (await list.json()) as { items: { id: string; layoutVersion: number }[] }
  ).items.find((d) => d.id === dashboardId)!;
  const at = (cols: number) => [
    { panelId: img, x: 0, y: 0, w: cols / 2, h: 2 },
    { panelId: words, x: cols / 2, y: 0, w: cols / 2, h: 2 },
    { panelId: first, x: 0, y: 2, w: cols / 2, h: 4 },
    { panelId: second, x: cols / 2, y: 2, w: cols / 2, h: 4 },
  ];
  const patched = await request.patch(`/api/dashboards/${dashboardId}/update`, {
    data: {
      fields: ["layout"],
      dashboard: {
        layout: { lg: at(12), md: at(10), sm: at(6), xs: at(2) },
        expectedLayoutVersion: current.layoutVersion,
      },
    },
    headers: CSRF,
  });
  expect(patched.status(), await patched.text()).toBe(200);
  try {
    await page.goto(`/dashboards/${dashboardId}`);
    await expect(card(page)).toHaveCount(1, { timeout: 20_000 });
    await page.getByRole("button", { name: "Edit layout" }).click();
    await expect(card(page).first()).toHaveAttribute("data-editing", "");
    await noScrollbar(page); // the automatic group draws its content in edit mode, never clipped
    const autoItem = page.locator(".react-grid-item", { has: card(page) }).first();
    await expect(autoItem).toHaveClass(/react-resizable-hide/); // movable, not resizable
    await page.screenshot({ path: evidencePath("HEL-2028", "edit-auto-group.png") });

    // Create a stored group from the two loose panels without leaving edit mode.
    await page
      .getByRole("group", { name: "Dashboard actions" })
      .getByRole("button", { name: "Add panel" })
      .click();
    await page.getByRole("option", { name: /Group/ }).click();
    const dialog = page.getByRole("dialog", { name: "Create a group" });
    await dialog.getByRole("textbox", { name: "Group title" }).fill("Created while editing");
    await dialog.getByRole("checkbox", { name: /First loose/ }).check();
    await dialog.getByRole("checkbox", { name: /Second loose/ }).check();
    await dialog.getByRole("button", { name: /Create group/ }).click();
    await expect(dialog).toBeHidden();
    await expect(card(page)).toHaveCount(2, { timeout: 15_000 });
    await page.waitForTimeout(1500);
    const created = card(page).filter({ hasText: "Created while editing" });
    const overflow = await created.evaluate((el) => {
      const content = el.querySelector(".story-card__content") as HTMLElement;
      return content.scrollHeight - content.clientHeight;
    });
    expect(overflow).toBeLessThanOrEqual(1);
    await page.screenshot({ path: evidencePath("HEL-2028", "edit-created-group.png") });
  } finally {
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});

test("group editor and create-a-group step are styled in both themes", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  page.setDefaultTimeout(10_000);
  await page.setViewportSize({ width: 1600, height: 1100 });
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 group ui");
  const image = await makePanel(request, dashboardId, "Same title", "image");
  const text = await makePanel(request, dashboardId, "Same title", "markdown");
  await makePanel(request, dashboardId, "Spare one", "markdown");
  await makePanel(request, dashboardId, "Spare two", "markdown");
  const res = await request.post("/api/panels", {
    data: {
      dashboardId,
      title: "Styled group",
      type: "group",
      config: { members: [{ panelId: image }, { panelId: text }], arrangement: "auto" },
    },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(201);
  const groupId = ((await res.json()) as { id: string }).id;
  try {
    for (const theme of ["light", "dark"] as const) {
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await page.goto(`/dashboards/${dashboardId}`);
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await expect(card(page)).toHaveCount(1, { timeout: 20_000 });
      await page.getByRole("button", { name: "Edit layout" }).click();
      await page.getByRole("button", { name: "Styled group group actions" }).click();
      await page.getByRole("menuitem", { name: "Edit group…" }).click();
      const dialog = page.getByRole("dialog");
      await dialog
        .getByRole("button", { name: "Edit panel" })
        .click()
        .catch(() => undefined);
      const members = dialog.getByRole("list", { name: "Group members" });
      await expect(members).toBeVisible();
      // no browser bullets, and the kind tells the two same-title members apart
      expect(await members.evaluate((el) => getComputedStyle(el).listStyleType)).toBe("none");
      await expect(members.getByText("Image")).toHaveCount(1);
      await expect(members.getByText("Markdown")).toHaveCount(1);
      await page.waitForTimeout(500); // the modal finishes its entrance
      await page.screenshot({ path: evidencePath("HEL-2028", `group-editor-${theme}.png`) });
      await page.keyboard.press("Escape"); // leaves the editor, back to the view mode
      // The member list in the view mode is inset from the dialog edge (evaluation-2: it touched it).
      const viewList = dialog.getByRole("list", { name: "Styled group members" });
      await expect(viewList).toBeVisible();
      const edge = await viewList.evaluate((el) => {
        const text = el.querySelector("li") as HTMLElement;
        const modal = el.closest("dialog, [role=dialog], .panel-detail-modal") as HTMLElement;
        return text.getBoundingClientRect().left - modal.getBoundingClientRect().left;
      });
      expect(edge).toBeGreaterThanOrEqual(16);
      await page.screenshot({ path: evidencePath("HEL-2028", `group-detail-view-${theme}.png`) });
      if (await dialog.isVisible()) await page.keyboard.press("Escape"); // then closes the modal
      await expect(dialog).toBeHidden();

      await page
        .getByRole("group", { name: "Dashboard actions" })
        .getByRole("button", { name: "Add panel" })
        .click();
      await page.getByRole("option", { name: /Group/ }).click();
      const step = page.getByRole("dialog", { name: "Create a group" });
      const list = step.getByRole("list", { name: "Panels to group" });
      await expect(list).toBeVisible();
      expect(await list.evaluate((el) => getComputedStyle(el).listStyleType)).toBe("none");
      await page.waitForTimeout(500);
      await page.screenshot({ path: evidencePath("HEL-2028", `group-step-${theme}.png`) });
      await page.keyboard.press("Escape");
      await expect(step).toBeHidden();
    }
  } finally {
    await request.delete(`/api/panels/${groupId}`, { headers: CSRF });
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});
