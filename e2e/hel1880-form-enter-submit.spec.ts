import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";

// HEL-1880 — live-browser proof that an Enter submit in a form panel never shows a field error next to
// "The row was added.", that an Enter on an invalid form adds no row, and that two quick Enters add one
// row. Row counts come from the API. jsdom cannot prove the focus order, so this is the browser proof.

const CSRF_HEADER = "X-Helio-Requested-With";
const AUTH = { prefix: "hel1880", displayName: "HEL-1880", isolate: true } as const;

interface Created {
  id: string;
}

async function seed(request: APIRequestContext): Promise<{ source: Created; dashboard: Created }> {
  const sourceRes = await request.post("/api/data-sources", {
    data: {
      name: "HEL-1880 e2e Source",
      type: "static",
      columns: [
        { name: "note", type: "string" },
        { name: "quantity", type: "integer" },
      ],
      rows: [],
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(sourceRes.status()).toBe(201);
  const source = (await sourceRes.json()) as Created;
  const dashRes = await request.post("/api/dashboards", {
    data: { name: "HEL-1880 e2e Dashboard" },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(dashRes.status()).toBe(201);
  const dashboard = (await dashRes.json()) as Created;
  const panelRes = await request.post("/api/panels", {
    data: {
      dashboardId: dashboard.id,
      title: "HEL-1880 Form",
      type: "form",
      config: {
        dataSourceId: source.id,
        fields: [
          { sourceField: "note", control: "text", label: "Note", required: true },
          { sourceField: "quantity", control: "number", label: "Quantity" },
        ],
        submit: { writeMode: "append" },
      },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(panelRes.status()).toBe(201);
  const panel = (await panelRes.json()) as Created;
  const layoutRes = await request.post(`/api/dashboards/${dashboard.id}/auto-layout`, {
    data: { items: [{ panelId: panel.id, w: 2, h: 2 }] },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(layoutRes.status()).toBe(200);
  return { source, dashboard };
}

async function rowCount(request: APIRequestContext, sourceId: string): Promise<number> {
  const res = await request.get(`/api/data-sources/${sourceId}/rows`);
  expect(res.status()).toBe(200);
  return ((await res.json()) as { total: number }).total;
}

async function cleanup(
  request: APIRequestContext,
  seeded: { source: Created; dashboard: Created } | undefined,
): Promise<void> {
  if (!seeded) return;
  await request.delete(`/api/dashboards/${seeded.dashboard.id}`, {
    headers: { [CSRF_HEADER]: "1" },
  });
  await request.delete(`/api/data-sources/${seeded.source.id}`, {
    headers: { [CSRF_HEADER]: "1" },
  });
}

async function openForm(page: Page, theme: "light" | "dark") {
  await page.goto("/dashboards");
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto("/dashboards");
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  const form = page.getByRole("form", { name: "HEL-1880 Form" });
  await expect(form).toBeVisible();
  return form;
}

const CELLS = [
  { name: "390x844 light", width: 390, height: 844, theme: "light" as const },
  { name: "390x844 dark", width: 390, height: 844, theme: "dark" as const },
  { name: "1280x800 light", width: 1280, height: 800, theme: "light" as const },
];

for (const cell of CELLS) {
  test.describe(`HEL-1880 Enter submit (${cell.name})`, () => {
    test.setTimeout(90_000);
    test.use({ viewport: { width: cell.width, height: cell.height } });

    test("valid Enter adds one row and shows no field error", async ({ page, request }) => {
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `valid-${cell.width}-${cell.theme}`,
      });
      let seeded: Awaited<ReturnType<typeof seed>> | undefined;
      try {
        seeded = await seed(request);
        const form = await openForm(page, cell.theme);
        const note = form.getByRole("textbox", { name: "Note" });
        await note.fill("hello");
        await note.press("Enter");

        await expect(form.getByRole("status")).toHaveText("The row was added.");
        await expect(form.getByRole("button", { name: "Submit" })).toBeFocused();
        await expect(form.getByText("Note is required")).toHaveCount(0);
        await expect(note).not.toHaveAttribute("aria-invalid", "true");
        expect(await rowCount(request, seeded.source.id)).toBe(1);
      } finally {
        await cleanup(request, seeded);
      }
    });

    test("Enter on an empty required field adds no row and shows no success", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `empty-${cell.width}-${cell.theme}`,
      });
      let seeded: Awaited<ReturnType<typeof seed>> | undefined;
      try {
        seeded = await seed(request);
        const form = await openForm(page, cell.theme);
        const note = form.getByRole("textbox", { name: "Note" });
        await note.click();
        await note.press("Enter");

        await expect(form.locator(".form-panel-view__alert")).toContainText(/Note is required/);
        await expect(form.getByRole("status")).not.toHaveText("The row was added.");
        expect(await rowCount(request, seeded.source.id)).toBe(0);
      } finally {
        await cleanup(request, seeded);
      }
    });
  });
}

test.describe("HEL-1880 two quick Enters (1280x800 light)", () => {
  test.setTimeout(90_000);
  test.use({ viewport: { width: 1280, height: 800 } });

  test("exactly one row while the first request is pending", async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "double" });
    let seeded: Awaited<ReturnType<typeof seed>> | undefined;
    try {
      seeded = await seed(request);
      let submits = 0;
      await page.route("**/api/panels/*/submit", async (route) => {
        submits += 1;
        await new Promise((r) => setTimeout(r, 1500));
        await route.continue();
      });
      const form = await openForm(page, "light");
      const note = form.getByRole("textbox", { name: "Note" });
      await note.fill("hello");
      await note.press("Enter");
      await note.press("Enter");

      await expect(form.getByRole("status")).toHaveText("The row was added.", { timeout: 15_000 });
      expect(submits).toBe(1);
      expect(await rowCount(request, seeded.source.id)).toBe(1);
    } finally {
      await cleanup(request, seeded);
    }
  });
});
