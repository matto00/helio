import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  file,
  newFolder,
  post,
  moveViaPicker,
  saved,
  seedFolder,
  seedPipeline,
  seedSource,
} from "./support/resourceFolders";

// HEL-2035 -- per-user folders for pipelines, sources and connectors, in the real app. jsdom has no layout, no drag and
// no reload, so the grouped tables, the drag gesture, the persistence across a reload and the side-list move are
// observed here, at 1280 and 390 px, in both themes. A grantee's view of shared pipelines is `hel2077-shared-pipeline-lists`.
test.describe.configure({ mode: "parallel" });

const AUTH = { prefix: "hel2035", displayName: "HEL-2035" } as const;
const WIDTHS = [
  { name: "desktop", width: 1280, height: 900 },
  { name: "phone", width: 390, height: 844 },
] as const;

for (const viewport of WIDTHS) {
  test.describe(`${viewport.name} ${viewport.width}px`, () => {
    test.use({ viewport: { width: viewport.width, height: viewport.height } });

    test("pipelines: create a folder, move by picker, reload, delete the folder unfiles", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `pl${viewport.width}`,
        isolate: true,
      });
      const source = await seedSource(page.request, "HEL-2035 Source");
      await seedPipeline(page.request, "Alpha pipe", source);
      await seedPipeline(page.request, "Bravo pipe", source);
      await page.goto("/pipelines");
      const main = page.locator("main");
      await expect(main.getByRole("link", { name: "Alpha pipe" })).toBeVisible();

      await newFolder(page, "Finance");
      await moveViaPicker(page, "Alpha pipe", "Finance");
      const group = main.getByRole("rowgroup", { name: "Folder Finance" });
      await expect(group.getByRole("link", { name: "Alpha pipe" })).toBeVisible();
      await expect(
        main.getByRole("rowgroup", { name: "Unfiled" }).getByRole("link", { name: "Bravo pipe" }),
      ).toBeVisible();

      await page.reload();
      await expect(
        main
          .getByRole("rowgroup", { name: "Folder Finance" })
          .getByRole("link", { name: "Alpha pipe" }),
      ).toBeVisible();

      await main.getByRole("button", { name: "Finance folder actions" }).click();
      await page.getByRole("menuitem", { name: "Delete folder" }).click();
      await saved(page, "DELETE", "/api/pipeline-folders/", () =>
        main.getByRole("button", { name: "Confirm", exact: true }).click(),
      );
      await expect(main.getByRole("rowgroup", { name: "Folder Finance" })).toHaveCount(0);
      await page.reload();
      await expect(main.getByRole("link", { name: "Alpha pipe" })).toBeVisible();
      await expect(main.getByRole("rowgroup", { name: "Folder Finance" })).toHaveCount(0);
    });

    test("sources: create a folder, move by picker, collapse survives a reload", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `sr${viewport.width}`,
        isolate: true,
      });
      await seedSource(page.request, "Orders source");
      await seedSource(page.request, "Users source");
      await page.goto("/sources");
      const main = page.locator("main");
      await expect(main.getByRole("link", { name: "Orders source" })).toBeVisible();
      await newFolder(page, "Raw");
      await moveViaPicker(page, "Orders source", "Raw");
      await page.reload();
      const group = main.getByRole("rowgroup", { name: "Folder Raw" });
      await expect(group.getByRole("link", { name: "Orders source" })).toBeVisible();
      await saved(page, "PATCH", "/api/source-folders/", () =>
        group.getByRole("button", { name: /^Raw\s*1$/ }).click(),
      );
      await expect(group.getByRole("link", { name: "Orders source" })).toHaveCount(0);
      await page.reload();
      await expect(
        main.getByRole("rowgroup", { name: "Folder Raw" }).getByRole("link"),
      ).toHaveCount(0);
      await expect(
        main
          .getByRole("rowgroup", { name: "Folder Raw" })
          .getByRole("button", { expanded: false, name: /^Raw\s*1$/ }),
      ).toBeVisible();
    });

    test("connectors: create a folder, Move to from the actions menu, reload keeps it", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `cn${viewport.width}`,
        isolate: true,
      });
      for (const name of ["Stripe conn", "Github conn"]) {
        await post(page.request, "/api/connectors", {
          name,
          kind: "rest_api",
          baseUrl: `https://${name.split(" ")[0].toLowerCase()}.invalid`,
          credential: "",
          config: { authType: "none" },
        });
      }
      await page.goto("/connectors");
      const main = page.locator("main");
      await expect(main.getByText("Stripe conn")).toBeVisible();
      await newFolder(page, "Payments");
      await main.getByRole("button", { name: "Stripe conn actions" }).click();
      await page.getByRole("menuitem", { name: "Move to…" }).click();
      await saved(page, "PUT", "/folder", () =>
        main
          .getByRole("group", { name: "Move Stripe conn to folder" })
          .getByRole("button", { name: "Payments" })
          .click(),
      );
      await expect(
        main.getByRole("rowgroup", { name: "Folder Payments" }).getByText("Stripe conn"),
      ).toBeVisible();
      await page.reload();
      await expect(
        main.getByRole("rowgroup", { name: "Folder Payments" }).getByText("Stripe conn"),
      ).toBeVisible();
      await expect(
        main.getByRole("rowgroup", { name: "Unfiled" }).getByText("Github conn"),
      ).toBeVisible();
    });
  });
}

test("pipelines: a row dragged onto a folder is filed, and the move survives a reload", async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await registerAndLogin(page, request, { ...AUTH, label: "drag", isolate: true });
  const source = await seedSource(page.request, "Drag source");
  await seedPipeline(page.request, "Alpha drag", source);
  await seedPipeline(page.request, "Bravo drag", source);
  const folder = await seedFolder(page.request, "pipeline", "Finance");
  await page.goto("/pipelines");
  const main = page.locator("main");
  const row = main.getByRole("link", { name: "Bravo drag" }).locator("xpath=ancestor::tr");
  const header = main.getByRole("rowgroup", { name: "Folder Finance" }).locator("tr").first();
  await saved(page, "PUT", "/folder", () => row.dragTo(header));
  await expect(
    main
      .getByRole("rowgroup", { name: "Folder Finance" })
      .getByRole("link", { name: "Bravo drag" }),
  ).toBeVisible();
  await page.reload();
  await expect(
    main
      .getByRole("rowgroup", { name: "Folder Finance" })
      .getByRole("link", { name: "Bravo drag" }),
  ).toBeVisible();
  expect(folder).toBeTruthy();
});

test("pipelines: one move from the side list", async ({ page, request }) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await registerAndLogin(page, request, { ...AUTH, label: "side", isolate: true });
  const source = await seedSource(page.request, "Side source");
  const pipelineId = await seedPipeline(page.request, "Shared pipe", source);
  await seedPipeline(page.request, "Other pipe", source);
  const folderId = await seedFolder(page.request, "pipeline", "Finance");
  await file(page.request, "pipelines", pipelineId, folderId);
  await seedFolder(page.request, "pipeline", "Ops");

  await page.goto("/pipelines");
  const list = page.getByRole("complementary", { name: "Data Pipelines list" });
  await expect(
    list.getByRole("region", { name: "Folder Finance" }).getByRole("link", { name: "Shared pipe" }),
  ).toBeVisible();
  // The row's menu shows on hover or focus, exactly as the dashboards list's does.
  await list.getByRole("link", { name: "Other pipe" }).hover();
  await list.getByRole("button", { name: "Other pipe actions" }).click();
  await page.getByRole("menuitem", { name: "Move to…" }).click();
  await saved(page, "PUT", "/folder", () =>
    list
      .getByRole("group", { name: "Move Other pipe to folder" })
      .getByRole("button", { name: "Ops" })
      .click(),
  );
  await expect(
    list.getByRole("region", { name: "Folder Ops" }).getByRole("link", { name: "Other pipe" }),
  ).toBeVisible();
  // The overview page shows the same filing, from the same server state.
  await page.reload();
  await expect(
    page
      .locator("main")
      .getByRole("rowgroup", { name: "Folder Ops" })
      .getByRole("link", { name: "Other pipe" }),
  ).toBeVisible();
});

for (const theme of ["light", "dark"] as const) {
  for (const viewport of WIDTHS) {
    test(`evidence screenshots: ${theme} ${viewport.width}px`, async ({ page, request }) => {
      await page.setViewportSize({ width: viewport.width, height: viewport.height });
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `shot${theme}${viewport.width}`,
        isolate: true,
      });
      const source = await seedSource(page.request, "Orders");
      await seedSource(page.request, "Users");
      const alpha = await seedPipeline(page.request, "Alpha", source);
      await seedPipeline(page.request, "Bravo", source);
      const finance = await seedFolder(page.request, "pipeline", "Finance");
      await seedFolder(page.request, "pipeline", "Ops");
      await file(page.request, "pipelines", alpha, finance);
      const raw = await seedFolder(page.request, "source", "Raw");
      await file(page.request, "data-sources", source, raw);
      const conn = await post<{ id: string }>(page.request, "/api/connectors", {
        name: "Stripe",
        kind: "rest_api",
        baseUrl: "https://stripe.invalid",
        credential: "",
        config: { authType: "none" },
      });
      const payments = await seedFolder(page.request, "connector", "Payments");
      await file(page.request, "connectors", conn.id, payments);
      for (const section of ["pipelines", "sources", "connectors"]) {
        await page.goto(`/${section}`);
        await expect(page.locator("main").getByRole("rowgroup").nth(1)).toBeVisible();
        await page.screenshot({
          path: evidencePath("HEL-2035", `${section}-${theme}-${viewport.width}.png`),
          fullPage: true,
        });
      }
    });
  }
}
