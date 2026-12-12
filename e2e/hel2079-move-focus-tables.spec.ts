import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { expectNotBody, openPickerByKeyboard, tabTo } from "./support/moveFocus";
import { file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2079 -- keyboard focus around the Move to picker on the three overview tables (sources, pipelines, connectors).
// Keyboard only: the opener is focused and activated with Enter; options are focused then activated with Enter. Every
// control is found by role and accessible name. After a pick, Escape or Cancel focus must never be on the page body.
test.describe.configure({ mode: "parallel", timeout: 60_000 });

const AUTH = { prefix: "hel2079t", displayName: "HEL-2079 tables" } as const;
type Kind = "sources" | "pipelines" | "connectors";
const KINDS: readonly { kind: Kind; moving: string }[] = [
  { kind: "sources", moving: "Spare source" },
  { kind: "pipelines", moving: "Ops pipeline" },
  { kind: "connectors", moving: "Github conn" },
];
const FOLDER_KIND = { sources: "source", pipelines: "pipeline", connectors: "connector" } as const;
const SEGMENT = {
  sources: "data-sources",
  pipelines: "pipelines",
  connectors: "connectors",
} as const;

async function seed(page: Page, kind: Kind, moving: string) {
  const api = page.request;
  let filed: string;
  if (kind === "connectors") {
    const make = async (name: string) =>
      (
        await post<{ id: string }>(api, "/api/connectors", {
          name,
          kind: "rest_api",
          baseUrl: `https://${name.split(" ")[0].toLowerCase()}.invalid`,
          credential: "",
          config: { authType: "none" },
        })
      ).id;
    filed = await make("Stripe conn");
    await make(moving);
  } else {
    const source = await seedSource(api, "Orders source");
    if (kind === "sources") {
      filed = source;
      await seedSource(api, moving);
    } else {
      filed = await seedPipeline(api, "Revenue pipeline", source);
      await seedPipeline(api, moving, source);
    }
  }
  const raw = await seedFolder(api, FOLDER_KIND[kind], "Raw");
  await seedFolder(api, FOLDER_KIND[kind], "Finance");
  await seedFolder(api, FOLDER_KIND[kind], "Archive");
  await file(api, SEGMENT[kind], filed, raw);
}

function openerIn(scope: Locator, kind: Kind, moving: string) {
  return kind === "connectors"
    ? scope.getByRole("button", { name: `${moving} actions` })
    : scope.getByRole("button", { name: `Move ${moving}`, exact: true });
}

async function start(
  page: Page,
  request: Parameters<typeof registerAndLogin>[1],
  kind: Kind,
  moving: string,
) {
  await registerAndLogin(page, request, { ...AUTH, label: `mf-${kind}`, isolate: true });
  await seed(page, kind, moving);
  await page.goto(`/${kind}`);
  const main = page.locator("main");
  await expect(main.getByRole("rowgroup", { name: "Folder Raw" })).toBeVisible();
  await openPickerByKeyboard(page, openerIn(main, kind, moving), kind === "connectors");
  const group = main.getByRole("group", { name: `Move ${moving} to folder` });
  await expect(group).toBeVisible();
  return { main, group };
}

async function chooseByKeyboard(page: Page, group: Locator, name: string) {
  // Tab from the picker's auto-focused first option, as a keyboard user does.
  await expect(group.getByRole("button", { name, exact: true })).toBeVisible();
  await tabTo(page, name);
  await page.keyboard.press("Enter");
}

for (const width of [1280, 390] as const) {
  for (const { kind, moving } of KINDS) {
    test.describe(`${kind} table, ${width} px`, () => {
      test.use({ viewport: { width, height: width === 1280 ? 900 : 844 } });

      test("picker takes focus on open; a pick leaves focus on the moved item's opener in its new folder", async ({
        page,
        request,
      }) => {
        const { main, group } = await start(page, request, kind, moving);
        await expect(group.getByRole("button", { name: "Raw", exact: true })).toBeFocused();
        await chooseByKeyboard(page, group, "Finance");
        await expect(group).toHaveCount(0);
        const opener = openerIn(
          main.getByRole("rowgroup", { name: "Folder Finance" }),
          kind,
          moving,
        );
        await expect(opener).toBeFocused();
        await expectNotBody(page);
      });

      test("Escape cancels the picker and returns focus to its opener", async ({
        page,
        request,
      }) => {
        const { main, group } = await start(page, request, kind, moving);
        await page.keyboard.press("Escape");
        await expect(group).toHaveCount(0);
        await expect(openerIn(main, kind, moving)).toBeFocused();
      });

      if (width === 1280) {
        test("Cancel returns focus to the opener", async ({ page, request }) => {
          const { main, group } = await start(page, request, kind, moving);
          await chooseByKeyboard(page, group, "Cancel");
          await expect(group).toHaveCount(0);
          await expect(openerIn(main, kind, moving)).toBeFocused();
        });
      }
    });
  }
}

test.describe("collapsed destination and failed move (1280 px)", () => {
  test.use({ viewport: { width: 1280, height: 900 } });

  test("sources: a pick into a collapsed folder focuses that folder's header toggle", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "mf-collapsed", isolate: true });
    await seed(page, "sources", "Spare source");
    await page.goto("/sources");
    const main = page.locator("main");
    const toggle = main.getByRole("rowgroup", { name: "Folder Archive" }).getByRole("button", {
      name: /^Archive \d+$/,
    });
    await toggle.focus();
    await page.keyboard.press("Enter");
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await openPickerByKeyboard(page, openerIn(main, "sources", "Spare source"), false);
    const group = main.getByRole("group", { name: "Move Spare source to folder" });
    await chooseByKeyboard(page, group, "Archive");
    await expect(toggle).toBeFocused();
  });

  test("pipelines: a failed move puts focus back on the original opener and shows the error", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "mf-failed", isolate: true });
    await seed(page, "pipelines", "Ops pipeline");
    await page.route("**/api/pipelines/*/folder", (route) =>
      route.request().method() === "PUT"
        ? route.fulfill({ status: 500, contentType: "application/json", body: "{}" })
        : route.continue(),
    );
    await page.goto("/pipelines");
    const main = page.locator("main");
    await expect(main.getByRole("rowgroup", { name: "Folder Raw" })).toBeVisible();
    await openPickerByKeyboard(page, openerIn(main, "pipelines", "Ops pipeline"), false);
    const group = main.getByRole("group", { name: "Move Ops pipeline to folder" });
    await chooseByKeyboard(page, group, "Finance");
    await expect(main.getByText("Failed to move item.")).toBeVisible();
    await expect(openerIn(main, "pipelines", "Ops pipeline")).toBeFocused();
    await expect(main.getByRole("rowgroup", { name: "Unfiled" })).toContainText("Ops pipeline");
  });
});
