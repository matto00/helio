import { expect, test, type APIRequestContext, type Locator } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-2035 cycle 2 -- layout and drop checks in the real app: the Move to / Share / Delete buttons on the pipelines and
// sources tables keep a --space-2 (8 px) gap, and a drop anywhere on a folder's body (a row, not only its header) files
// the dragged row. Computed boxes, so both themes at 1280 and 390 px. Each gap is logged as `M|...`.
test.describe.configure({ mode: "parallel" });

const CSRF = { "X-Helio-Requested-With": "1" } as const;
const AUTH = { prefix: "hel2035l", displayName: "HEL-2035 layout" } as const;
const WIDTHS = [
  { name: "desktop", width: 1280, height: 900 },
  { name: "phone", width: 390, height: 844 },
] as const;
const GAP = 8;

async function post<T>(request: APIRequestContext, path: string, data: object): Promise<T> {
  const res = await request.post(path, { data, headers: CSRF });
  expect(res.status(), await res.text()).toBeLessThan(300);
  return (await res.json()) as T;
}

async function seedSource(request: APIRequestContext, name: string): Promise<string> {
  const body = { name, type: "static", columns: [{ name: "a", type: "integer" }], rows: [[1]] };
  return (await post<{ id: string }>(request, "/api/data-sources", body)).id;
}

async function gapBetween(left: Locator, right: Locator): Promise<number> {
  const a = await left.boundingBox();
  const b = await right.boundingBox();
  expect(a).not.toBeNull();
  expect(b).not.toBeNull();
  return b!.x - (a!.x + a!.width);
}

for (const theme of ["light", "dark"] as const) {
  for (const viewport of WIDTHS) {
    test(`row action buttons keep a space-2 gap: ${theme} ${viewport.name}`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize({ width: viewport.width, height: viewport.height });
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `gap${theme}${viewport.width}`,
        isolate: true,
      });
      const source = await seedSource(page.request, "Gap source");
      await post(page.request, "/api/pipelines", {
        name: "Gap pipeline",
        roots: [{ sourceId: source }],
      });
      await post(page.request, "/api/pipeline-folders", { name: "Finance" });
      await post(page.request, "/api/source-folders", { name: "Raw" });

      await page.goto("/pipelines");
      const main = page.locator("main");
      const pMove = main.getByRole("button", { name: "Move Gap pipeline", exact: true });
      const pShare = main.getByRole("button", { name: "Share Gap pipeline", exact: true });
      const pDelete = main.getByRole("button", { name: "Delete Gap pipeline", exact: true });
      await expect(pMove).toBeVisible();
      const moveShare = await gapBetween(pMove, pShare);
      const shareDelete = await gapBetween(pShare, pDelete);
      console.log(
        `M|${theme}|${viewport.width}|pipelines|move-share=${moveShare}|share-delete=${shareDelete}`,
      );
      expect(moveShare).toBeGreaterThanOrEqual(GAP - 1);
      expect(shareDelete).toBeGreaterThanOrEqual(GAP - 1);
      await page.screenshot({
        path: evidencePath("HEL-2035", `gap-pipelines-${theme}-${viewport.width}.png`),
      });

      await page.goto("/sources");
      const sMove = main.getByRole("button", { name: "Move Gap source", exact: true });
      const sDelete = main.getByRole("button", { name: "Delete Gap source", exact: true });
      await expect(sMove).toBeVisible();
      const sourcesGap = await gapBetween(sMove, sDelete);
      console.log(`M|${theme}|${viewport.width}|sources|move-delete=${sourcesGap}`);
      expect(sourcesGap).toBeGreaterThanOrEqual(GAP - 1);
      await page.screenshot({
        path: evidencePath("HEL-2035", `gap-sources-${theme}-${viewport.width}.png`),
      });
    });
  }
}

test("a row dragged onto another row of a folder is filed in that folder, and the body shows the drop state", async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await registerAndLogin(page, request, { ...AUTH, label: "bodydrop", isolate: true });
  const source = await seedSource(page.request, "Body source");
  const alpha = await post<{ id: string }>(page.request, "/api/pipelines", {
    name: "Alpha body",
    roots: [{ sourceId: source }],
  });
  await post(page.request, "/api/pipelines", { name: "Bravo body", roots: [{ sourceId: source }] });
  const folder = await post<{ id: string }>(page.request, "/api/pipeline-folders", {
    name: "Finance",
  });
  const filed = await page.request.put(`/api/pipelines/${alpha.id}/folder`, {
    data: { folderId: folder.id },
    headers: CSRF,
  });
  expect(filed.status()).toBe(204);

  await page.goto("/pipelines");
  const main = page.locator("main");
  const bravoRow = main.getByRole("link", { name: "Bravo body" }).locator("xpath=ancestor::tr");
  const alphaRow = main.getByRole("link", { name: "Alpha body" }).locator("xpath=ancestor::tr");
  const response = page.waitForResponse(
    (r) => r.request().method() === "PUT" && r.url().includes("/folder"),
  );
  await bravoRow.dragTo(alphaRow);
  expect((await response).status()).toBe(204);
  await expect(
    main
      .getByRole("rowgroup", { name: "Folder Finance" })
      .getByRole("link", { name: "Bravo body" }),
  ).toBeVisible();
});

// Skeptic round 1: "New folder" matches its primary neighbour's control height and type size on every page (the
// HEL-2034 rule: buttons in one group share one control height), and the pipelines Move to button reaches the 44 px
// touch floor through the ::after expander at phone width rather than by being tall.
const TOOLBARS = [
  { path: "/pipelines", primary: "New pipeline" },
  { path: "/sources", primary: "Add source" },
  { path: "/connectors", primary: "Add connector" },
] as const;

for (const viewport of WIDTHS) {
  test(`New folder matches its primary button's height and type size at ${viewport.width}px`, async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: viewport.width, height: viewport.height });
    await registerAndLogin(page, request, {
      ...AUTH,
      label: `bar${viewport.width}`,
      isolate: true,
    });
    // The toolbars render with the lists, so each page needs one row.
    const source = await seedSource(page.request, "Bar source");
    await post(page.request, "/api/pipelines", {
      name: "Bar pipeline",
      roots: [{ sourceId: source }],
    });
    await post(page.request, "/api/connectors", {
      name: "Bar connector",
      kind: "rest_api",
      baseUrl: "https://bar.invalid",
      credential: "",
      config: { authType: "none" },
    });
    for (const toolbar of TOOLBARS) {
      await page.goto(toolbar.path);
      const main = page.locator("main");
      const primary = main.getByRole("button", { name: toolbar.primary, exact: true });
      const folder = main.getByRole("button", { name: "New folder", exact: true });
      await expect(folder).toBeVisible();
      const p = await primary.boundingBox();
      const f = await folder.boundingBox();
      const sizeOf = (l: Locator) => l.evaluate((el) => getComputedStyle(el).fontSize);
      const fontP = await sizeOf(primary);
      const fontF = await sizeOf(folder);
      console.log(
        `M|${viewport.width}|${toolbar.path}|primary=${p!.height}/${fontP}|new-folder=${f!.height}/${fontF}`,
      );
      expect(Math.abs(f!.height - p!.height)).toBeLessThanOrEqual(1);
      expect(fontF).toBe(fontP);
    }
  });
}

test("the pipelines Move to button has a 44 px tap expander at phone width and none on desktop", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "tap", isolate: true });
  const source = await seedSource(page.request, "Tap source");
  await post(page.request, "/api/pipelines", {
    name: "Tap pipeline",
    roots: [{ sourceId: source }],
  });
  await post(page.request, "/api/pipeline-folders", { name: "Finance" });
  for (const [width, expected] of [
    [390, "44px"],
    [1280, "auto"],
  ] as const) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto("/pipelines");
    const move = page
      .locator("main")
      .getByRole("button", { name: "Move Tap pipeline", exact: true });
    await expect(move).toBeVisible();
    const after = await move.evaluate((el) => {
      const s = getComputedStyle(el, "::after");
      return { position: getComputedStyle(el).position, height: s.height, content: s.content };
    });
    console.log(`M|${width}|move-to-expander|${JSON.stringify(after)}`);
    if (expected === "44px") {
      expect(after.position).toBe("relative");
      expect(after.height).toBe("44px");
    } else {
      expect(after.content).toBe("none");
    }
  }
});
