import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { expectNotBody, openPickerByKeyboard, tabTo } from "./support/moveFocus";
import { CSRF, file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2079 -- keyboard focus around the Move to picker in the three context lists at 1280 px: the dashboards list and
// the sources and pipelines side lists. Keyboard only, controls by role and accessible name. The picker is opened from
// the row's actions menu, so focus is on the page body when it mounts unless the picker takes it.
test.describe.configure({ mode: "parallel", timeout: 60_000 });
test.use({ viewport: { width: 1280, height: 900 } });

const AUTH = { prefix: "hel2079l", displayName: "HEL-2079 lists" } as const;
type ListKind = "dashboards" | "sources" | "pipelines";
const MOVING = { dashboards: "Spare board", sources: "Spare source", pipelines: "Ops pipeline" };
const FOLDER_KIND = { sources: "source", pipelines: "pipeline" } as const;

async function seedList(page: Page, kind: ListKind) {
  const api = page.request;
  if (kind === "dashboards") {
    const filed = await post<{ id: string }>(api, "/api/dashboards", { name: "Filed board" });
    await post(api, "/api/dashboards", { name: MOVING.dashboards });
    const raw = await post<{ id: string }>(api, "/api/dashboard-folders", { name: "Raw" });
    await post(api, "/api/dashboard-folders", { name: "Finance" });
    await post(api, "/api/dashboard-folders", { name: "Archive" });
    const res = await api.put(`/api/dashboards/${filed.id}/folder`, {
      data: { folderId: raw.id },
      headers: CSRF,
    });
    expect(res.status()).toBe(204);
    return;
  }
  const source = await seedSource(api, "Orders source");
  let filed = source;
  if (kind === "sources") await seedSource(api, MOVING.sources);
  else {
    filed = await seedPipeline(api, "Revenue pipeline", source);
    await seedPipeline(api, MOVING.pipelines, source);
  }
  const raw = await seedFolder(api, FOLDER_KIND[kind], "Raw");
  await seedFolder(api, FOLDER_KIND[kind], "Finance");
  await seedFolder(api, FOLDER_KIND[kind], "Archive");
  await file(api, kind === "sources" ? "data-sources" : "pipelines", filed, raw);
}

function listOf(page: Page, kind: ListKind): Locator {
  return page.getByRole("region", { name: kind, exact: true });
}

function rowOpener(scope: Locator, kind: ListKind) {
  return scope.getByRole("button", { name: `${MOVING[kind]} actions` });
}

/** The dashboards picker is the generic "Move to" group (naming it is HEL-2097); the side lists name the item. */
function pickerGroup(list: Locator, kind: ListKind) {
  return list.getByRole("group", {
    name: kind === "dashboards" ? "Move to" : `Move ${MOVING[kind]} to folder`,
  });
}

async function start(
  page: Page,
  request: Parameters<typeof registerAndLogin>[1],
  kind: ListKind,
  label: string,
) {
  await registerAndLogin(page, request, { ...AUTH, label: `${label}-${kind}`, isolate: true });
  await seedList(page, kind);
  await page.goto(`/${kind}`);
  const list = listOf(page, kind);
  await expect(list.getByRole("region", { name: "Folder Raw" })).toBeVisible();
  return list;
}

async function openPicker(page: Page, list: Locator, kind: ListKind) {
  await openPickerByKeyboard(page, rowOpener(list, kind), true);
  const group = pickerGroup(list, kind);
  await expect(group).toBeVisible();
  return group;
}

async function chooseByKeyboard(page: Page, group: Locator, name: string) {
  // Tab from the picker's auto-focused first option, as a keyboard user does.
  await expect(group.getByRole("button", { name, exact: true })).toBeVisible();
  await tabTo(page, name);
  await page.keyboard.press("Enter");
}

for (const kind of ["dashboards", "sources", "pipelines"] as const) {
  test.describe(`${kind} list`, () => {
    test("the picker takes focus when it opens from the actions menu", async ({
      page,
      request,
    }) => {
      const list = await start(page, request, kind, "open");
      const group = await openPicker(page, list, kind);
      await expect(group.getByRole("button", { name: "Raw", exact: true })).toBeFocused();
    });

    test("a pick leaves focus on the moved item's opener in its new folder", async ({
      page,
      request,
    }) => {
      const list = await start(page, request, kind, "pick");
      const group = await openPicker(page, list, kind);
      await chooseByKeyboard(page, group, "Finance");
      await expect(group).toHaveCount(0);
      await expect(
        rowOpener(list.getByRole("region", { name: "Folder Finance" }), kind),
      ).toBeFocused();
      await expectNotBody(page);
    });

    test("Escape cancels and returns focus to the opener", async ({ page, request }) => {
      const list = await start(page, request, kind, "esc");
      const group = await openPicker(page, list, kind);
      await page.keyboard.press("Escape");
      await expect(group).toHaveCount(0);
      await expect(rowOpener(list, kind)).toBeFocused();
    });

    test("Cancel returns focus to the opener", async ({ page, request }) => {
      const list = await start(page, request, kind, "cancel");
      const group = await openPicker(page, list, kind);
      await chooseByKeyboard(page, group, "Cancel");
      await expect(group).toHaveCount(0);
      await expect(rowOpener(list, kind)).toBeFocused();
    });
  });
}

for (const kind of ["dashboards", "sources"] as const) {
  test(`${kind} list: a pick into a collapsed folder focuses that folder's header toggle`, async ({
    page,
    request,
  }) => {
    const list = await start(page, request, kind, "collapsed");
    const toggle = list.getByRole("region", { name: "Folder Archive" }).getByRole("button", {
      name: /^Archive \d+$/,
    });
    await toggle.focus();
    await page.keyboard.press("Enter");
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    if (kind === "dashboards") {
      // Moving the OPEN dashboard into a collapsed folder reveals that folder (useFolderReveal), which would show the
      // opener instead of the header. Open the other board so the moved one is not the active item.
      const other = list.getByRole("button", { name: "Filed board", exact: true });
      await other.focus();
      await page.keyboard.press("Enter");
      await expect(other).toHaveAttribute("aria-pressed", "true");
    }
    const group = await openPicker(page, list, kind);
    await chooseByKeyboard(page, group, "Archive");
    await expect(toggle).toBeFocused();
  });
}

test("sources list: a failed move puts focus back on the original opener and shows the error", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "failed-sources", isolate: true });
  await seedList(page, "sources");
  await page.route("**/api/data-sources/*/folder", (route) =>
    route.request().method() === "PUT"
      ? route.fulfill({ status: 500, contentType: "application/json", body: "{}" })
      : route.continue(),
  );
  await page.goto("/sources");
  const list = listOf(page, "sources");
  await expect(list.getByRole("region", { name: "Folder Raw" })).toBeVisible();
  const group = await openPicker(page, list, "sources");
  await chooseByKeyboard(page, group, "Finance");
  await expect(list.getByText("Failed to move item.")).toBeVisible();
  await expect(rowOpener(list.getByRole("region", { name: "Unfiled" }), "sources")).toBeFocused();
});
