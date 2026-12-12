import { expect, type APIRequestContext, type Page } from "@playwright/test";

// The seeding and folder-gesture helpers the resource-folder specs share (hel2035-resource-folders,
// hel2077-shared-pipeline-lists): moved out of the HEL-2035 spec unchanged.

export const CSRF = { "X-Helio-Requested-With": "1" } as const;

export async function post<T>(request: APIRequestContext, path: string, data: object): Promise<T> {
  const res = await request.post(path, { data, headers: CSRF });
  expect(res.status(), await res.text()).toBeLessThan(300);
  return (await res.json()) as T;
}

export async function seedSource(request: APIRequestContext, name: string): Promise<string> {
  const body = { name, type: "static", columns: [{ name: "a", type: "integer" }], rows: [[1]] };
  return (await post<{ id: string }>(request, "/api/data-sources", body)).id;
}

export async function seedPipeline(
  request: APIRequestContext,
  name: string,
  sourceId: string,
): Promise<string> {
  return (await post<{ id: string }>(request, "/api/pipelines", { name, roots: [{ sourceId }] }))
    .id;
}

export async function seedFolder(
  request: APIRequestContext,
  kind: "source" | "pipeline" | "connector",
  name: string,
): Promise<string> {
  return (await post<{ id: string }>(request, `/api/${kind}-folders`, { name })).id;
}

export async function file(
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
export async function saved(
  page: Page,
  method: string,
  urlPart: string,
  action: () => Promise<unknown>,
) {
  const response = page.waitForResponse(
    (r) => r.request().method() === method && r.url().includes(urlPart),
  );
  await action();
  expect((await response).status()).toBeLessThan(300);
}

export async function newFolder(page: Page, name: string) {
  const main = page.locator("main");
  await main.getByRole("button", { name: "New folder" }).click();
  await main.getByRole("textbox", { name: "Folder name" }).fill(name);
  await main.getByRole("button", { name: "Create folder" }).click();
  await expect(main.getByRole("rowgroup", { name: `Folder ${name}` })).toBeVisible();
}

export async function moveViaPicker(page: Page, item: string, folder: string) {
  const main = page.locator("main");
  await main.getByRole("button", { name: `Move ${item}`, exact: true }).click();
  await saved(page, "PUT", "/folder", () =>
    main
      .getByRole("group", { name: `Move ${item} to folder` })
      .getByRole("button", { name: folder, exact: true })
      .click(),
  );
}
