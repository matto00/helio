import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { cells } from "./support/nightly";

// HEL-2010: the source detail panel's paging warning and SQL TLS warning keep a `--space-3` (12 px) gap from the open
// settings form's Save/Cancel row; the TLS warning has even 16/16 px around it inside the SQL settings form, and 8/8 px
// in the add-source modal's SQL tab. Computed boxes are measured in the real app (jsdom has no layout) at 1280 px
// (light) and 390 px (dark); spacing does not depend on the theme. Each measurement is logged as `M|...` so the committed run output doubles as the measurement record.
const CSRF_HEADER = "X-Helio-Requested-With";
const AUTH = { prefix: "hel2010", displayName: "HEL-2010", isolate: true } as const;
const WIDTHS = [
  { name: "desktop", width: 1280, height: 900 },
  { name: "phone", width: 390, height: 844 },
] as const;
type Theme = "light" | "dark";
const TOLERANCE = 1;

/** `userId` is the backend-registered user (`currentUserId`), the anchor db.cjs checks against the connected database. */
async function createRestSource(
  request: APIRequestContext,
  userId: string,
): Promise<{ id: string; connectorId: string }> {
  const conn = await request.post("/api/connectors", {
    data: {
      name: `hel2010-conn-${Date.now()}`,
      kind: "rest_api",
      baseUrl: "https://hel2010-guard.invalid",
      credential: "",
      config: { authType: "none" },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(conn.status(), await conn.text()).toBe(201);
  const connectorId = ((await conn.json()) as { id: string }).id;
  const res = await request.post("/api/sources", {
    data: {
      name: `hel2010-rest-${Date.now()}`,
      type: "rest_api",
      config: { connectorId, endpoint: "/v1/items", pagination: { style: "link" } },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status(), await res.text()).toBe(201);
  const id = ((await res.json()) as { source: { id: string } }).source.id;
  expect(id).toMatch(/^[0-9a-f-]{36}$/);
  psql(
    `UPDATE data_sources SET paging_warning = '{"reason":"next_path_missing","rowsRead":10,"path":"$.next"}'::jsonb, paging_observed_at = now() WHERE id = '${id}'`,
    { label: "hel2010 paging warning", anchorUserId: userId },
  );
  return { id, connectorId };
}

async function createSqlSource(request: APIRequestContext): Promise<string> {
  const res = await request.post("/api/sources", {
    data: {
      name: `hel2010-sql-${Date.now()}`,
      type: "sql",
      config: {
        dialect: "postgresql",
        host: "hel2010-guard.invalid",
        port: 5432,
        database: "app",
        user: "ro",
        password: "",
        query: "SELECT 1",
        tlsMode: "insecure",
      },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status(), await res.text()).toBe(201);
  return ((await res.json()) as { source: { id: string } }).source.id;
}

/** Evidence screenshot under the gitignored e2e-evidence/HEL-2010 directory. */
async function shot(page: Page, name: string): Promise<void> {
  await page.screenshot({ path: evidencePath("HEL-2010", `${name.replace(/\|/g, "-")}.png`) });
}

async function setTheme(page: Page, theme: Theme): Promise<void> {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
}

/** Vertical distance from the bottom of `a` to the top of `b` (CSS px); logs it under `label`. */
async function gap(page: Page, label: string, a: string, b: string): Promise<number> {
  const value = await page.evaluate(
    ([sa, sb]) => {
      const ea = document.querySelector(sa);
      const eb = document.querySelector(sb);
      if (!ea || !eb) return Number.NaN;
      return eb.getBoundingClientRect().top - ea.getBoundingClientRect().bottom;
    },
    [a, b],
  );
  console.log(`M|${label}|${value}`);
  return value;
}

/** Gap from a warning's bottom to its next element sibling's top (NaN when it is the last child). */
async function gapToNextSibling(page: Page, label: string, selector: string): Promise<number> {
  const value = await page.evaluate((s) => {
    const el = document.querySelector(s);
    const next = el?.nextElementSibling;
    if (!el || !next) return Number.NaN;
    return next.getBoundingClientRect().top - el.getBoundingClientRect().bottom;
  }, selector);
  console.log(`M|${label}|${value}`);
  return value;
}

async function gapFromPreviousSibling(
  page: Page,
  label: string,
  selector: string,
): Promise<number> {
  const value = await page.evaluate((s) => {
    const el = document.querySelector(s);
    const prev = el?.previousElementSibling;
    if (!el || !prev) return Number.NaN;
    return el.getBoundingClientRect().top - prev.getBoundingClientRect().bottom;
  }, selector);
  console.log(`M|${label}|${value}`);
  return value;
}

function near(actual: number, expected: number): void {
  // Soft: every state is measured and logged even when an earlier one is red.
  expect
    .soft(Math.abs(actual - expected), `expected ${expected}, measured ${actual}`)
    .toBeLessThanOrEqual(TOLERANCE);
}

const ACTIONS = ".source-detail-panel .edit-source-settings__actions";
const CONFIRM = ".source-detail-panel .edit-source-settings .ui-confirm-inline";
const PAGING = ".source-detail-panel__paging-warning";
const PANEL_TLS = ".source-detail-panel > .sql-tls-warning";
const FORM_TLS = ".edit-source-settings .sql-tls-warning";

for (const viewport of WIDTHS) {
  test.describe(
    `HEL-2010 warning spacing, ${viewport.name} ${viewport.width}px`,
    { tag: "@nightly" },
    () => {
      test.use({ viewport: { width: viewport.width, height: viewport.height } });
      // One theme per size: boxes only, no colour.
      const desktop = viewport.name === "desktop";
      const themes = cells<Theme>([desktop ? "light" : "dark"], [desktop ? "dark" : "light"]);

      // Its own test (HEL-2184), with its own user and sources, so it loads half the pages the combined test did.
      // sweep: desktop and phone lay the panel out differently
      for (const theme of themes) {
        test(`source detail panel (${theme}): warnings keep a 12px gap from the open form, form closed unchanged`, async ({
          page,
          request,
        }) => {
          // The theme is in localStorage before the first page load, so no throwaway visit is needed to reach the origin.
          await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
          await registerAndLogin(page, request, {
            ...AUTH,
            label: `p${viewport.width}${theme[0]}`,
          });
          const rest = await createRestSource(request, await currentUserId(request));
          const sqlId = await createSqlSource(request);
          try {
            const tag = `${viewport.name}|${theme}`;

            // REST: paging warning.
            await page.goto(`/sources/${rest.id}`);
            await expect(page.locator(PAGING)).toBeVisible();
            const restClosedPrev = await gapFromPreviousSibling(
              page,
              `${tag}|rest closed prev->paging`,
              PAGING,
            );
            await gapToNextSibling(page, `${tag}|rest closed paging->next`, PAGING);
            await page.getByRole("button", { name: "Edit settings" }).click();
            await expect(page.locator(ACTIONS)).toBeVisible();
            const restActions = await gap(
              page,
              `${tag}|rest open actions->paging`,
              ACTIONS,
              PAGING,
            );
            const restNext = await gapToNextSibling(page, `${tag}|rest open paging->next`, PAGING);
            await shot(page, `${tag}-rest-open`);
            near(restActions, 12);
            if (!Number.isNaN(restNext)) near(restNext, 12);
            await page.getByRole("button", { name: "Cancel" }).click();
            await expect(page.locator(PAGING)).toBeVisible();
            near(
              await gapFromPreviousSibling(page, `${tag}|rest reclosed prev->paging`, PAGING),
              restClosedPrev,
            );

            // SQL: panel-level TLS warning.
            await page.goto(`/sources/${sqlId}`);
            await expect(page.locator(PANEL_TLS)).toBeVisible();
            const sqlClosedPrev = await gapFromPreviousSibling(
              page,
              `${tag}|sql closed prev->tls`,
              PANEL_TLS,
            );
            await gapToNextSibling(page, `${tag}|sql closed tls->next`, PANEL_TLS);
            await page.getByRole("button", { name: "Edit settings" }).click();
            await expect(page.locator(ACTIONS)).toBeVisible();
            const sqlActions = await gap(
              page,
              `${tag}|sql open actions->panel tls`,
              ACTIONS,
              PANEL_TLS,
            );
            const sqlNext = await gapToNextSibling(
              page,
              `${tag}|sql open panel tls->next`,
              PANEL_TLS,
            );
            await shot(page, `${tag}-sql-open`);
            near(sqlActions, 12);
            if (!Number.isNaN(sqlNext)) near(sqlNext, 12);
            // The two warnings keep the same distance from the actions row.
            near(sqlActions, restActions);

            // Inside the SQL settings form the TLS warning has even spacing on both sides.
            await expect(page.locator(FORM_TLS)).toBeVisible();
            const above = await gap(
              page,
              `${tag}|sql form toggle->tls`,
              ".edit-source-settings__tls .ui-toggle",
              FORM_TLS,
            );
            const below = await page.evaluate(() => {
              const tls = document.querySelector(".edit-source-settings .sql-tls-warning");
              const next = tls?.closest(".edit-source-settings__tls")?.nextElementSibling;
              if (!tls || !next) return Number.NaN;
              return next.getBoundingClientRect().top - tls.getBoundingClientRect().bottom;
            });
            console.log(`M|${tag}|sql form tls->row cap field|${below}`);
            near(above, 16);
            near(below, 16);
            near(above, below);
            expect(sqlClosedPrev).toBeGreaterThanOrEqual(0);
            await page.getByRole("button", { name: "Cancel" }).click();
            near(
              await gapFromPreviousSibling(page, `${tag}|sql reclosed prev->tls`, PANEL_TLS),
              sqlClosedPrev,
            );
          } finally {
            await request.delete(`/api/data-sources/${rest.id}`, {
              headers: { [CSRF_HEADER]: "1" },
            });
            await request.delete(`/api/data-sources/${sqlId}`, { headers: { [CSRF_HEADER]: "1" } });
            await request.delete(`/api/connectors/${rest.connectorId}`, {
              headers: { [CSRF_HEADER]: "1" },
            });
          }
        });
      }

      test("pending-save confirm row: 12px gap to either warning, nothing saved", async ({
        page,
        request,
      }) => {
        // Two sources of goto + edit + confirm + measure + screenshot: 14-24 s locally and 21 s on an
        // unloaded CI shard, so a slower runner crosses the 30 s default (HEL-2032: 31 s on a shard whose unrelated
        // tests ran 1.4-1.6x slower than on main, while the same test took 18 s on the previous head). Triples the budget.
        test.slow();
        await registerAndLogin(page, request, { ...AUTH, label: `c${viewport.width}` });
        const rest = await createRestSource(request, await currentUserId(request));
        const sqlId = await createSqlSource(request);
        let patches = 0;
        await page.route("**/api/data-sources/*", (route) => {
          if (route.request().method() === "PATCH") patches += 1;
          return route.continue();
        });
        try {
          // sweep: the other theme runs nightly
          for (const theme of themes) {
            const tag = `${viewport.name}|${theme}`;
            await page.goto("/sources");
            await setTheme(page, theme);

            // A shaping edit (REST endpoint, SQL query) raises the confirm row in place of Save/Cancel; it is never confirmed.
            const cases = [
              {
                id: rest.id,
                warning: PAGING,
                label: "rest",
                field: "Endpoint path",
                value: "/v2/items",
              },
              { id: sqlId, warning: PANEL_TLS, label: "sql", field: "Query", value: "SELECT 2" },
            ];
            for (const c of cases) {
              await page.goto(`/sources/${c.id}`);
              await page.getByRole("button", { name: "Edit settings" }).click();
              await page.getByRole("textbox", { name: c.field }).fill(c.value);
              await page.getByRole("button", { name: "Save settings" }).click();
              await expect(page.locator(CONFIRM)).toBeVisible();
              near(
                await gap(page, `${tag}|${c.label} confirm row->warning`, CONFIRM, c.warning),
                12,
              );
              await shot(page, `${tag}-${c.label}-confirm`);
              await page.getByRole("button", { name: "Back to editing" }).click();
              await expect(page.locator(ACTIONS)).toBeVisible();
              await page.getByRole("button", { name: "Cancel" }).click();
              await expect(page.locator(c.warning)).toBeVisible();
            }
          }
          expect(patches, "no PATCH was sent: the confirm row was never confirmed").toBe(0);
        } finally {
          await request.delete(`/api/data-sources/${rest.id}`, { headers: { [CSRF_HEADER]: "1" } });
          await request.delete(`/api/data-sources/${sqlId}`, { headers: { [CSRF_HEADER]: "1" } });
          await request.delete(`/api/connectors/${rest.connectorId}`, {
            headers: { [CSRF_HEADER]: "1" },
          });
        }
      });

      test("add-source modal SQL tab: 8px above and below the TLS warning, other gaps unchanged", async ({
        page,
        request,
      }) => {
        await registerAndLogin(page, request, { ...AUTH, label: `m${viewport.width}` });
        // sweep: the other theme runs nightly
        for (const theme of themes) {
          const tag = `${viewport.name}|${theme}`;
          await page.goto("/sources");
          await setTheme(page, theme);
          await page.goto("/sources");
          await page
            .locator("#app-main-content")
            .getByRole("button", { name: "Add source" })
            .click();
          await page.getByRole("radio", { name: /SQL/ }).first().click();
          await expect(page.locator("#sql-verify-tls")).toBeAttached();
          await page.locator("#sql-verify-tls").uncheck({ force: true });
          await expect(page.locator(".sql-tab .sql-tls-warning")).toBeVisible();

          const above = await gap(
            page,
            `${tag}|modal toggle->tls`,
            ".sql-tab .ui-toggle",
            ".sql-tab .sql-tls-warning",
          );
          const below = await gap(
            page,
            `${tag}|modal tls->role hint`,
            ".sql-tab .sql-tls-warning",
            "#sql-role-hint",
          );
          await shot(page, `${tag}-modal-sql`);
          near(above, 8);
          near(below, 8);

          // Non-TLS pairs in the same tab stack at the form's field gap, `--space-4` (HEL-2034 / HEL-2050: it was 0 px).
          const fieldPair = await page.evaluate(() => {
            const top = document.querySelector("#sql-host")?.closest(".add-source-modal__field");
            const bottom = document.querySelector("#sql-port")?.closest(".add-source-modal__field");
            if (!top || !bottom) return Number.NaN;
            return bottom.getBoundingClientRect().top - top.getBoundingClientRect().bottom;
          });
          console.log(`M|${tag}|modal host field->port field|${fieldPair}`);
          near(fieldPair, 16);
          const hintToQuery = await page.evaluate(() => {
            const hint = document.querySelector("#sql-role-hint");
            const query = document.querySelector("#sql-query")?.closest(".add-source-modal__field");
            if (!hint || !query) return Number.NaN;
            return query.getBoundingClientRect().top - hint.getBoundingClientRect().bottom;
          });
          console.log(`M|${tag}|modal role hint->query field|${hintToQuery}`);
          expect(Number.isNaN(hintToQuery)).toBe(false);
          await page.keyboard.press("Escape");
        }
      });
    },
  );
}
