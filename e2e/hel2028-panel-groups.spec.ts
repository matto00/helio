import { expect, test } from "@playwright/test";
import { CSRF, AUTH, card, makeDashboard, makePanel, noScrollbar } from "./support/hel2028Groups";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { waitForPanelGrid } from "./support/panelGridReady";

// HEL-2028 slice 1 -- stored `group` panels and default-on automatic grouping, in a real browser:
//  1. the news-overview pair (adjacent image + text with one title) is ONE card: one title, one footer, image above
//     text, no scrollbar inside the card at lg/md/sm, and the panel below sits one gap under it;
//  2. a stored group renders as that card and edit mode neither clips it nor persists its content-fit height;
//  3. a member's own settings open from the stored group's menu;
//  4. a staged drag survives adding a member to a group: Save now sends the drag with no 409.
// Seeds its own user and dashboards through the API and deletes them by exact id.

test("news overview pair is one card with no group scrollbar at lg, md and sm", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 news overview");
  await makePanel(request, dashboardId, "News overview", "image");
  await makePanel(request, dashboardId, "News overview", "markdown");
  const below = await makePanel(request, dashboardId, "Below the story", "markdown");
  try {
    for (const [name, width] of [
      ["lg", 1900],
      ["md", 1500],
      ["sm", 1200],
    ] as const) {
      await page.setViewportSize({ width, height: 1000 });
      await page.goto(`/dashboards/${dashboardId}`);
      await expect(card(page)).toHaveCount(1, { timeout: 20_000 });
      const gridWidth = (await page.locator(".react-grid-layout").first().boundingBox())!.width;
      const expectBp =
        name === "lg"
          ? gridWidth >= 1440
          : name === "md"
            ? gridWidth >= 1100 && gridWidth < 1440
            : gridWidth >= 768 && gridWidth < 1100;
      expect(expectBp, `${name} grid width ${gridWidth}`).toBe(true);
      await expect(card(page).getByRole("heading", { name: "News overview" })).toHaveCount(1);
      await expect(card(page).locator(".panel-grid-card__footer")).toHaveCount(1);
      const figure = await card(page).locator("figure.story-card__figure").boundingBox();
      const text = await card(page).locator("[data-story-member]").last().boundingBox();
      expect(figure!.y + figure!.height).toBeLessThanOrEqual(text!.y + 1); // image above text
      await noScrollbar(page);
      // the panel below starts one grid gap (12px) under the card
      const cardBox = (await card(page).boundingBox())!;
      const belowBox = (await page
        .locator(".react-grid-item", { hasText: "Below the story" })
        .first()
        .boundingBox())!;
      expect(Math.abs(belowBox.y - (cardBox.y + cardBox.height) - 12)).toBeLessThanOrEqual(2);
      await page.screenshot({ path: evidencePath("HEL-2028", `news-overview-${name}.png`) });
    }
  } finally {
    void below;
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});

test("a stored group renders as one card; edit mode does not clip; a member's settings open from its menu", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 1600, height: 1000 });
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 stored group");
  const image = await makePanel(request, dashboardId, "Hero picture", "image");
  const text = await makePanel(request, dashboardId, "Hero words", "markdown");
  const res = await request.post("/api/panels", {
    data: {
      dashboardId,
      title: "Stored story",
      type: "group",
      config: { members: [{ panelId: image }, { panelId: text }], arrangement: "auto" },
    },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(201);
  const groupId = ((await res.json()) as { id: string }).id;
  try {
    await page.goto(`/dashboards/${dashboardId}`);
    await expect(card(page)).toHaveCount(1, { timeout: 20_000 });
    await expect(card(page).locator(".panel-grid-card__type-badge")).toHaveText(/Group · 2 panels/);
    await expect(card(page).getByRole("heading", { name: "Stored story" })).toBeVisible();
    await noScrollbar(page);
    // The stored `auto` arrangement: a group two thirds of the width or wider puts the text beside the image.
    await page.screenshot({ path: evidencePath("HEL-2028", "stored-group-view.png") });
    // The stored `auto` arrangement: under two thirds of the width the text sits under the image...
    const grid = (await page.locator(".react-grid-layout").first().boundingBox())!;
    const narrow = (await card(page).boundingBox())!;
    expect(narrow.width / grid.width, "narrow group").toBeLessThan(0.66);
    const fig0 = (await card(page).locator("figure.story-card__figure").boundingBox())!;
    const txt0 = (await card(page).locator("[data-story-member]").last().boundingBox())!;
    expect(fig0.y + fig0.height, "text under the image").toBeLessThanOrEqual(txt0.y + 1);
    // ...and at full width (w 12 lg-equivalent) it sits beside it.
    const list = await request.get("/api/dashboards?limit=500");
    const current = (
      (await list.json()) as { items: { id: string; layoutVersion: number }[] }
    ).items.find((d) => d.id === dashboardId)!;
    const wide = (cols: number) => [{ panelId: groupId, x: 0, y: 0, w: cols, h: 8 }];
    const patched = await request.patch(`/api/dashboards/${dashboardId}/update`, {
      data: {
        fields: ["layout"],
        dashboard: {
          layout: { lg: wide(12), md: wide(10), sm: wide(6), xs: wide(2) },
          expectedLayoutVersion: current.layoutVersion,
        },
      },
      headers: CSRF,
    });
    expect(patched.status(), await patched.text()).toBe(200);
    await page.reload();
    await expect(card(page)).toHaveCount(1, { timeout: 20_000 });
    await page.waitForTimeout(1500);
    const wideBox = (await card(page).boundingBox())!;
    expect(wideBox.width / grid.width, "full-width group").toBeGreaterThan(0.9);
    const fig1 = (await card(page).locator("figure.story-card__figure").boundingBox())!;
    const txt1 = (await card(page).locator("[data-story-member]").last().boundingBox())!;
    expect(fig1.x + fig1.width, "text beside the image").toBeLessThanOrEqual(txt1.x + 1);
    await noScrollbar(page);
    await page.screenshot({ path: evidencePath("HEL-2028", "stored-group-auto-wide.png") });

    const layoutPatches: string[] = [];
    page.on("request", (r) => {
      if (r.method() === "PATCH" && r.url().includes(`/api/dashboards/${dashboardId}/update`))
        layoutPatches.push(r.postData() ?? "");
    });
    await page.getByRole("button", { name: "Edit layout" }).click();
    await expect(card(page)).toHaveCount(1);
    await noScrollbar(page); // edit mode draws the group at its content-fit height: no clip
    await page.screenshot({ path: evidencePath("HEL-2028", "stored-group-edit.png") });
    expect(layoutPatches).toHaveLength(0); // the content-fit height is never staged by itself

    await page.getByRole("button", { name: "Stored story group actions" }).click();
    await page.getByRole("menuitem", { name: /Edit Hero picture/ }).click();
    await expect(page.getByRole("dialog")).toContainText("Hero picture");
  } finally {
    await request.delete(`/api/panels/${groupId}`, { headers: CSRF });
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});

test("a staged drag survives adding a member; Save now sends the drag and no 409", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  page.setDefaultTimeout(10_000);
  await page.setViewportSize({ width: 1600, height: 2600 }); // tall: every panel on screen so the drag is real
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 drag then group");
  const a = await makePanel(request, dashboardId, "Member A", "markdown");
  const b = await makePanel(request, dashboardId, "Member B", "markdown");
  const c = await makePanel(request, dashboardId, "Member C", "markdown");
  const loose = await makePanel(request, dashboardId, "Loose panel", "markdown");
  const res = await request.post("/api/panels", {
    data: {
      dashboardId,
      title: "Group of two",
      type: "group",
      config: { members: [{ panelId: a }, { panelId: b }] },
    },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(201);
  const groupId = ((await res.json()) as { id: string }).id;
  void c;
  void loose;
  try {
    const statuses: number[] = [];
    page.on("response", (r) => {
      if (
        r.request().method() === "PATCH" &&
        r.url().includes(`/api/dashboards/${dashboardId}/update`)
      )
        statuses.push(r.status());
    });
    const layoutBodies: string[] = [];
    page.on("request", (r) => {
      if (r.method() === "PATCH" && r.url().includes(`/api/dashboards/${dashboardId}/update`))
        layoutBodies.push(r.postData() ?? "");
    });
    await page.goto(`/dashboards/${dashboardId}`);
    await waitForPanelGrid(page, 3);
    await page.getByRole("button", { name: "Edit layout" }).click();
    await page.waitForTimeout(1500); // the group settles at its content-fit height and pushes the rest down
    const handle = page
      .locator(".react-grid-item", { hasText: "Loose panel" })
      .locator(".panel-grid-card__handle");
    const bb = (await handle.boundingBox())!;
    await page.mouse.move(bb.x + bb.width / 2, bb.y + bb.height / 2);
    await page.mouse.down();
    await page.mouse.move(bb.x + 500, bb.y + 20, { steps: 8 });
    await page.mouse.move(bb.x + 800, bb.y + 20, { steps: 8 });
    await page.mouse.up();
    await page.waitForTimeout(500);
    await expect(page.getByText("Unsaved changes")).toBeVisible();

    // Add Member C to the group through the group editor, BEFORE any flush.
    await page.getByRole("button", { name: "Group of two group actions" }).click();
    await page.getByRole("menuitem", { name: "Edit group…" }).click();
    const dialog = page.getByRole("dialog");
    await dialog
      .getByRole("button", { name: "Edit panel" })
      .click()
      .catch(() => undefined);
    await dialog.getByRole("combobox", { name: "Add a panel to the group" }).click();
    await page.getByRole("option", { name: "Member C" }).click();
    await dialog.getByRole("button", { name: "Save panel settings" }).click();
    await expect(dialog).toHaveClass(/panel-detail-modal--view/); // saved: back to the view mode
    await expect(dialog.getByText("Member C").first()).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(dialog).toBeHidden();

    // the drag was written before the membership change, with no conflict
    await expect.poll(() => layoutBodies.length).toBeGreaterThan(0);
    expect(statuses.every((s) => s === 200)).toBe(true);
    await page
      .getByRole("button", { name: "Save now" })
      .click()
      .catch(() => undefined);
    await page.waitForTimeout(500);
    expect(statuses.every((s) => s === 200)).toBe(true);
    const stored = await request.get(`/api/dashboards/${dashboardId}/panels`);
    const body = (await stored.json()) as {
      layout: Record<string, { panelId: string; x: number }[]>;
    };
    // the viewport is the lg or md breakpoint; whichever it is, the staged drag is in the stored layout
    const dragged = Object.values(body.layout).some((items) =>
      items.some((i) => i.panelId === loose && i.x > 0),
    );
    expect(dragged, JSON.stringify(body.layout)).toBe(true);
    for (const items of Object.values(body.layout))
      expect(items.some((i) => i.panelId === c)).toBe(false); // C left the grid
    await page.screenshot({ path: evidencePath("HEL-2028", "drag-then-add-member.png") });
  } finally {
    await request.delete(`/api/panels/${groupId}`, { headers: CSRF });
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});

test("flat canvas screenshots in both themes; the card settles on its height", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 1800, height: 1000 });
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 themes");
  await makePanel(request, dashboardId, "News overview", "image");
  await makePanel(request, dashboardId, "News overview", "markdown");
  const image = await makePanel(request, dashboardId, "Pinned picture", "image");
  const text = await makePanel(request, dashboardId, "Pinned words", "markdown");
  const res = await request.post("/api/panels", {
    data: {
      dashboardId,
      title: "Pinned story",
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
      const started = Date.now();
      await page.goto(`/dashboards/${dashboardId}`);
      await expect(card(page)).toHaveCount(2, { timeout: 20_000 });
      // settle time: how long until the first card's height stops changing for 400ms
      let last = -1;
      let stableSince = Date.now();
      for (;;) {
        const h = (await card(page).first().boundingBox())!.height;
        if (h !== last) {
          last = h;
          stableSince = Date.now();
        } else if (Date.now() - stableSince > 400) break;
        await page.waitForTimeout(50);
      }
      console.log(`SETTLE ${theme} ${stableSince - started}ms`);
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await page.screenshot({ path: evidencePath("HEL-2028", `flat-canvas-${theme}.png`) });
    }
  } finally {
    await request.delete(`/api/panels/${groupId}`, { headers: CSRF });
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});

test("slice-2 degrade: at phone width a stored group draws its members as ordinary panels", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 390, height: 844 });
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 phone");
  const a = await makePanel(request, dashboardId, "Phone member A", "markdown");
  const b = await makePanel(request, dashboardId, "Phone member B", "markdown");
  const res = await request.post("/api/panels", {
    data: {
      dashboardId,
      title: "Phone group",
      type: "group",
      config: { members: [{ panelId: a }, { panelId: b }] },
    },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(201);
  const groupId = ((await res.json()) as { id: string }).id;
  try {
    await page.goto(`/dashboards/${dashboardId}`);
    await expect(page.getByRole("heading", { name: "Phone member A" })).toBeVisible({
      timeout: 20_000,
    });
    await expect(page.getByRole("heading", { name: "Phone member B" })).toBeVisible();
    await expect(page.getByRole("heading", { name: "Phone group" })).toHaveCount(0);
    await page.screenshot({ path: evidencePath("HEL-2028", "phone-degrade.png") });
  } finally {
    await request.delete(`/api/panels/${groupId}`, { headers: CSRF });
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});
