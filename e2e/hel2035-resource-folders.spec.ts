import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-2035 -- per-user folders for pipelines, sources and connectors, in the real app. jsdom has no layout, no drag and
// no reload, so the grouped tables, the drag gesture, the persistence across a reload, a grantee's own (empty) view and
// the side-list move are observed here, at 1280 and 390 px, in both themes.
test.describe.configure({ mode: "parallel" });

const CSRF = { "X-Helio-Requested-With": "1" } as const;
const AUTH = { prefix: "hel2035", displayName: "HEL-2035" } as const;
const WIDTHS = [
  { name: "desktop", width: 1280, height: 900 },
  { name: "phone", width: 390, height: 844 },
] as const;

async function post<T>(request: APIRequestContext, path: string, data: object): Promise<T> {
  const res = await request.post(path, { data, headers: CSRF });
  expect(res.status(), await res.text()).toBeLessThan(300);
  return (await res.json()) as T;
}

async function seedSource(request: APIRequestContext, name: string): Promise<string> {
  const body = { name, type: "static", columns: [{ name: "a", type: "integer" }], rows: [[1]] };
  return (await post<{ id: string }>(request, "/api/data-sources", body)).id;
}

async function seedPipeline(
  request: APIRequestContext,
  name: string,
  sourceId: string,
): Promise<string> {
  return (await post<{ id: string }>(request, "/api/pipelines", { name, roots: [{ sourceId }] }))
    .id;
}

async function seedFolder(
  request: APIRequestContext,
  kind: "source" | "pipeline" | "connector",
  name: string,
): Promise<string> {
  return (await post<{ id: string }>(request, `/api/${kind}-folders`, { name })).id;
}

async function file(
  request: APIRequestContext,
  segment: "data-sources" | "pipelines" | "connectors",
  id: string,
  folderId: string | null,
) {
  const res = await request.put(`/api/${segment}/${id}/folder`, {
    data: { folderId },
    headers: CSRF,
  });
  expect(res.status()).toBe(204);
}

/** Runs `action` and waits for the save it triggers. The lists update optimistically, so the page alone does not show
 *  whether a save finished, and a reload straight after would cancel it. */
async function saved(page: Page, method: string, urlPart: string, action: () => Promise<unknown>) {
  const response = page.waitForResponse(
    (r) => r.request().method() === method && r.url().includes(urlPart),
  );
  await action();
  expect((await response).status()).toBeLessThan(300);
}

async function newFolder(page: Page, name: string) {
  const main = page.locator("main");
  await main.getByRole("button", { name: "New folder" }).click();
  await main.getByRole("textbox", { name: "Folder name" }).fill(name);
  await main.getByRole("button", { name: "Create folder" }).click();
  await expect(main.getByRole("rowgroup", { name: `Folder ${name}` })).toBeVisible();
}

async function moveViaPicker(page: Page, item: string, folder: string) {
  const main = page.locator("main");
  await main.getByRole("button", { name: `Move ${item}`, exact: true }).click();
  await saved(page, "PUT", "/folder", () =>
    main
      .getByRole("group", { name: `Move ${item} to folder` })
      .getByRole("button", { name: folder, exact: true })
      .click(),
  );
}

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

test("pipelines: one move from the side list, and a grantee sees the shared pipeline unfiled", async ({
  page,
  request,
  browser,
}) => {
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

  // A grantee never sees the owner's folders: the shared pipeline is unfiled for them.
  const other = await browser.newContext({
    baseURL: `http://localhost:${process.env.DEV_PORT}`,
    viewport: { width: 1280, height: 900 },
  });
  const granteePage = await other.newPage();
  // Registering sets the session cookie on the shared context, so the page is signed in without a UI login.
  await registerUser(other.request, { ...AUTH, label: "grantee" });
  const granteeId = await currentUserId(other.request);
  await post(page.request, `/api/pipelines/${pipelineId}/permissions`, {
    granteeId,
    role: "viewer",
  });
  // The overview lists only the caller's own pipelines (a grantee reaches a shared one by its link), so the
  // grantee's view of the folders is read from the API: none of the owner's folders or filings show.
  await granteePage.goto("/pipelines");
  await expect(granteePage.getByRole("rowgroup", { name: /^Folder / })).toHaveCount(0);
  const folders = await other.request.get("/api/pipeline-folders");
  expect(await folders.json()).toEqual({ folders: [], assignments: [] });
  // The grantee can file the shared pipe in a folder of their own; the owner's filing is untouched.
  const mine = await seedFolder(other.request, "pipeline", "Mine");
  await file(other.request, "pipelines", pipelineId, mine);
  const granteeView = (await (await other.request.get("/api/pipeline-folders")).json()) as {
    assignments: { itemId: string; folderId: string }[];
  };
  expect(granteeView.assignments).toEqual([{ itemId: pipelineId, folderId: mine }]);
  const ownerView = (await (await page.request.get("/api/pipeline-folders")).json()) as {
    assignments: { itemId: string; folderId: string }[];
  };
  expect(ownerView.assignments).toContainEqual({ itemId: pipelineId, folderId });
  await other.close();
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
