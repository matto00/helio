import { expect, type Locator, type Page } from "@playwright/test";

import { CSRF, file, post, seedFolder, seedPipeline, seedSource } from "./resourceFolders";

// HEL-2097: seeding and gestures shared by the hel2097-* specs (the Move to picker as a sheet at 390 px, its desktop
// placement, its hit areas). Controls are found by role and accessible name.

export const AUTH = { prefix: "hel2097", displayName: "HEL-2097" } as const;
export type TableKind = "sources" | "pipelines" | "connectors";
export type ListKind = "dashboards" | "sources" | "pipelines";

export const TABLES: readonly { kind: TableKind; moving: string }[] = [
  { kind: "sources", moving: "Spare source" },
  { kind: "pipelines", moving: "Ops pipeline" },
  { kind: "connectors", moving: "Github conn" },
];
export const LIST_MOVING: Record<ListKind, string> = {
  dashboards: "Spare board",
  sources: "Spare source",
  pipelines: "Ops pipeline",
};
const FOLDER_KIND = { sources: "source", pipelines: "pipeline", connectors: "connector" } as const;
const SEGMENT = {
  sources: "data-sources",
  pipelines: "pipelines",
  connectors: "connectors",
} as const;

/** Seeds one filed item and the moving (unfiled) one, and the folders Raw, Finance, Q1 and Archive. */
export async function seedTable(page: Page, kind: TableKind, moving: string) {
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
  await seedFolder(api, FOLDER_KIND[kind], "Q1");
  await seedFolder(api, FOLDER_KIND[kind], "Archive");
  await file(api, SEGMENT[kind], filed, raw);
}

/** The dashboards list and the sources and pipelines side lists (desktop-only surfaces). */
export async function seedList(page: Page, kind: ListKind) {
  const api = page.request;
  if (kind === "dashboards") {
    const filed = await post<{ id: string }>(api, "/api/dashboards", { name: "Filed board" });
    await post(api, "/api/dashboards", { name: LIST_MOVING.dashboards });
    const raw = await post<{ id: string }>(api, "/api/dashboard-folders", { name: "Raw" });
    await post(api, "/api/dashboard-folders", { name: "Finance" });
    const res = await api.put(`/api/dashboards/${filed.id}/folder`, {
      data: { folderId: raw.id },
      headers: CSRF,
    });
    expect(res.status()).toBe(204);
    return;
  }
  const source = await seedSource(api, "Orders source");
  let filed = source;
  if (kind === "sources") await seedSource(api, LIST_MOVING.sources);
  else {
    filed = await seedPipeline(api, "Revenue pipeline", source);
    await seedPipeline(api, LIST_MOVING.pipelines, source);
  }
  const raw = await seedFolder(api, FOLDER_KIND[kind], "Raw");
  await seedFolder(api, FOLDER_KIND[kind], "Finance");
  await file(api, kind === "sources" ? "data-sources" : "pipelines", filed, raw);
}

/** The control that opens the picker of `moving` in an overview table. */
export function tableOpener(page: Page, kind: TableKind, moving: string): Locator {
  const main = page.locator("main");
  return kind === "connectors"
    ? main.getByRole("button", { name: `${moving} actions` })
    : main.getByRole("button", { name: `Move ${moving}`, exact: true });
}

export async function openTablePicker(page: Page, kind: TableKind, moving: string) {
  await tableOpener(page, kind, moving).click();
  if (kind === "connectors") await page.getByRole("menuitem", { name: "Move to…" }).click();
}

/** The sheet that names the item (phone width). */
export function moveSheet(page: Page, moving: string): Locator {
  return page.getByRole("dialog", { name: `Move ${moving} to` });
}

/** Waits for the sheet's entrance animation, so geometry and gestures are read at rest. */
export async function atRest(sheet: Locator) {
  await expect(sheet).toBeVisible();
  await sheet.evaluate((el) =>
    Promise.all(el.getAnimations().map((a) => a.finished.catch(() => undefined))),
  );
}

/**
 * Waits until `locator` has really entered (or left) the hover state, then until its transitions have finished, so a
 * computed colour is read settled, not mid-transition. The `:hover` poll comes first: before the state flips there are
 * no animations to await.
 */
export async function settled(locator: Locator, hovered: boolean) {
  await expect
    .poll(() => locator.evaluate((el) => el.matches(":hover")), { message: "hover state" })
    .toBe(hovered);
  await locator.evaluate((el) =>
    Promise.all(el.getAnimations().map((a) => a.finished.catch(() => undefined))),
  );
}

/** A real CDP touch drag down the sheet's header, as a phone user swipes it away. */
export async function swipeDown(page: Page, header: Locator) {
  const box = (await header.boundingBox())!;
  const x = box.x + box.width / 2;
  const y = box.y + 14;
  const client = await page.context().newCDPSession(page);
  await client.send("Input.dispatchTouchEvent", { type: "touchStart", touchPoints: [{ x, y }] });
  for (let i = 1; i <= 12; i++) {
    await client.send("Input.dispatchTouchEvent", {
      type: "touchMove",
      touchPoints: [{ x, y: y + (300 * i) / 12 }],
    });
    await page.waitForTimeout(16);
  }
  await client.send("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] });
  await client.detach();
}
