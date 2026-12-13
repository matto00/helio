import { expect, test, type Locator, type Page } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { waitForSettingsAuditTable } from "./support/settingsReady";

// HEL-2075 — the Settings audit table's column widths do not depend on the page's text, and a long resource id never
// wraps at 390 px. Layout needs a real browser (jsdom has no layout), so this is the guard; the jest file only pins
// the markup.
//
// Seed (one fresh user, 75 events = two pages of 50, deliberately uneven text per sort):
//  * 60 `dashboard.create` events through the API ("Created dashboard", short text);
//  * the register and login events;
//  * 12 rows inserted directly, an hour in the past: action `auth.mfa.disable` ("Disabled two-factor authentication"),
//    resource type `personal_access_token_extended`, source `pat` with an actor token id. Their text is far longer
//    than the rest, and they land on page 1 under some sort keys/directions (Action desc, When asc) and not others;
//  * ONE row with a 110-character hyphenated resource id (three UUIDs joined by `-`, so it can break at its hyphens
//    exactly like the real symptom), newest (`now() + 1 s`), so it is on page 1 under the default sort.
// The API only records server-generated 36-character UUIDs, so the direct insert is how "an id longer than its column"
// is produced. `audit_events` is append-only for every role (V91 trigger, HEL-471): the inserted rows are NEVER
// deleted; like every spec's audit rows they are orphaned when the run's registry teardown deletes the user. The
// insert needs the backend's DATABASE_URL exported (db.cjs reads only the environment and refuses a database that lacks
// the registered user).
// HEL2075_THEME=dark runs the same checks in the dark theme (evidence runs); the default is light.

const THEME = process.env.HEL2075_THEME === "dark" ? "dark" : "light";
const SECTION_NAME = "Audit history";
const LONG_ID = [
  "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d",
  "5e6f7a8b-9c0d-4e1f-a2b3-c4d5e6f7a8b9",
  "1f2e3d4c-5b6a-4978-8695-a4b3c2d1e0f9",
].join("-");

const SORT_KEYS = ["action", "resource", "actor", "source", "createdAt"] as const;
const HEADER_NAMES = {
  action: /Action/,
  resource: /Resource/,
  actor: /Actor/,
  source: /Source/,
  createdAt: /When/,
};

async function seed(request: Parameters<typeof currentUserId>[0]) {
  for (let i = 0; i < 60; i++) {
    const res = await request.post("/api/dashboards", {
      data: { name: `HEL-2075 ${i}` },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(res.status()).toBe(201);
  }
  const userId = await currentUserId(request);
  expect(LONG_ID).toHaveLength(110);
  // Direct inserts AFTER the API seeding, so the long-id row is the newest. No DELETE anywhere (append-only).
  psql(
    `INSERT INTO audit_events (actor_user_id, actor_token_id, source, action, resource_type, resource_id, created_at)
       SELECT '${userId}', gen_random_uuid(), 'pat', 'auth.mfa.disable', 'personal_access_token_extended',
              gen_random_uuid()::text, now() - interval '1 hour' + n * interval '1 second'
         FROM generate_series(1, 12) AS n;
     INSERT INTO audit_events (actor_user_id, source, action, resource_type, resource_id, created_at)
       VALUES ('${userId}', 'ui', 'dashboard.update', 'dashboard', '${LONG_ID}', now() + interval '1 second');`,
    { label: "hel2075 seed", anchorUserId: userId },
  );
}

// A nowrap When cell wider than its column would spill into Source (overflow is visible on a cell).
async function spilledWhenCells(section: Locator): Promise<string[]> {
  return section
    .locator("td:last-child")
    .evaluateAll((cells) =>
      cells
        .filter((c) => c.scrollWidth > c.clientWidth)
        .map((c) => `${c.textContent} ${c.scrollWidth} > ${c.clientWidth}`),
    );
}

function sectionOf(page: Page): Locator {
  return page.locator("section").filter({ has: page.getByRole("heading", { name: SECTION_NAME }) });
}

// HEL-2100 — the id's hover underline is its bottom border, so the id box must be only as wide as its text, and an id
// wider than its cell must still be capped at the cell (keeping its ellipsis). Widths are logged raw (fractional span
// width against an integer clientWidth can differ by up to ~0.5 px; the tolerance is 1 px).
async function assertIdUnderlineWidth(section: Locator, label: string) {
  const m = await section.evaluate((root, longId) => {
    const spans = Array.from(
      root.querySelectorAll<HTMLElement>("td:nth-child(2) .audit-event-table__id"),
    );
    const textWidth = (el: HTMLElement) => {
      const range = document.createRange();
      range.selectNodeContents(el);
      return range.getBoundingClientRect().width;
    };
    const uuids = spans
      .filter((s) => s.textContent?.length === 36)
      .map((s) => ({ box: s.getBoundingClientRect().width, text: textWidth(s) }));
    const long = spans.find((s) => s.textContent === longId);
    let cell: { box: number; content: number; sw: number; cw: number } | null = null;
    if (long) {
      const td = long.closest("td") as HTMLElement;
      const cs = getComputedStyle(td);
      cell = {
        box: long.getBoundingClientRect().width,
        content: td.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight),
        sw: long.scrollWidth,
        cw: long.clientWidth,
      };
    }
    return { uuids, cell };
  }, LONG_ID);
  console.log(`HEL-2100 ${label} id widths: ${JSON.stringify(m)}`);
  expect(m.uuids.length, "the page has 36-character ids to measure").toBeGreaterThan(0);
  const over = m.uuids
    .filter((u) => Math.abs(u.box - u.text) > 1)
    .map((u) => `box ${u.box} vs text ${u.text}`);
  expect.soft(over, "the id's hover underline is no wider than its text").toEqual([]);
  expect.soft(m.cell, "the long id is on the page").not.toBeNull();
  if (m.cell) {
    expect
      .soft(
        m.cell.sw > m.cell.cw && Math.abs(m.cell.box - m.cell.content) <= 1,
        `a long id is capped at its cell and keeps its ellipsis: ${JSON.stringify(m.cell)}`,
      )
      .toBe(true);
  }
}

async function headerWidths(section: Locator): Promise<number[]> {
  return section
    .locator("thead th")
    .evaluateAll((cells) => cells.map((c) => c.getBoundingClientRect().width));
}

async function openAudit(
  page: Page,
  request: Parameters<typeof currentUserId>[0],
  viewport: { width: number; height: number },
) {
  await page.setViewportSize(viewport);
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), THEME);
  await registerAndLogin(page, request, {
    prefix: "hel2075",
    label: `${THEME}-${viewport.width}`,
    displayName: "HEL-2075",
    isolate: true,
  });
  await seed(request);
  await page.goto("/settings");
  await waitForSettingsAuditTable(page);
  await expect(page.locator("html")).toHaveAttribute("data-theme", THEME);
  const section = sectionOf(page);
  await expect(section.getByText("Page 1 of 2")).toBeVisible();
  return section;
}

test("audit table column widths are identical across every sort key and direction", async ({
  page,
  request,
}) => {
  test.setTimeout(180_000);
  const section = await openAudit(page, request, { width: 1280, height: 900 });
  const rows = section.locator("tbody tr");
  await expect(rows.first()).toContainText("dashboard");

  const baseline = await headerWidths(section);
  console.log(`HEL-2075 widths default (createdAt desc): ${JSON.stringify(baseline)}`);
  await section.scrollIntoViewIfNeeded();
  await section.screenshot({ path: evidencePath("HEL-2075", `widths-${THEME}-1280.png`) });

  // The server only records 36-character UUIDs: at desktop width every one must show in full, not ellipsised.
  const truncatedUuids = await section.locator("td:nth-child(2) span").evaluateAll((spans) =>
    spans
      .filter((s) => s.textContent?.length === 36)
      .filter((s) => s.scrollWidth > s.clientWidth)
      .map((s) => `${s.textContent} ${s.scrollWidth} > ${s.clientWidth}`),
  );
  console.log(`HEL-2075 truncated 36-character ids at 1280 px: ${truncatedUuids.length}`);
  expect.soft(truncatedUuids, "no 36-character id is truncated at 1280 px").toEqual([]);

  expect.soft(await spilledWhenCells(section), "no When timestamp spills into Source").toEqual([]);

  await assertIdUnderlineWidth(section, "1280 px");

  // The id is a tab stop, so hovering it must visibly change it. Hovering it also hovers its row (which washes
  // `--app-surface-raised`), so measure against the HOVERED row, not the resting backdrop: the id's own background
  // must contrast >= 1.10 with its hovered row, or a non-background channel (border) must change.
  const hoverId = section.locator("td:nth-child(2) span").nth(1);
  const readId = () =>
    hoverId.evaluate((el) => {
      const lum = (rgb: string) => {
        const m = rgb.match(/[\d.]+/g)?.map(Number) ?? [0, 0, 0, 0];
        const [r, g, b] = m
          .slice(0, 3)
          .map((v) => ((v /= 255) <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
      };
      const own = getComputedStyle(el);
      const row = getComputedStyle(el.closest("tr") as Element);
      const a = lum(own.backgroundColor);
      const b = lum(row.backgroundColor);
      const transparent = own.backgroundColor === "rgba(0, 0, 0, 0)";
      return {
        idBg: own.backgroundColor,
        rowBg: row.backgroundColor,
        ratio: transparent ? 1 : (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05),
        // A zero-width border still reports a colour (currentColor), so only a drawn border counts as a channel.
        border:
          own.borderBottomWidth === "0px"
            ? "none"
            : `${own.borderBottomColor} ${own.borderBottomWidth}`,
        height: el.getBoundingClientRect().height,
      };
    });
  await page.mouse.move(0, 0);
  const idRest = await readId();
  await hoverId.hover();
  await page.waitForTimeout(300); // longer than the 0.16s --app-transition
  const idHover = await readId();
  console.log(
    `HEL-2075 id hover: rest ${JSON.stringify(idRest)} hovered ${JSON.stringify(idHover)}`,
  );
  expect
    .soft(
      idHover.ratio >= 1.1 || idHover.border !== idRest.border,
      "hovering the id changes it visibly (wash >= 1.10 against its hovered row, or a border change)",
    )
    .toBe(true);
  expect.soft(idHover.height, "the hover does not shift the layout").toBe(idRest.height);
  await page.mouse.move(0, 0);

  const differing: string[] = [];
  for (const key of SORT_KEYS) {
    const header = section.getByRole("columnheader", { name: HEADER_NAMES[key] });
    for (let click = 0; click < 2; click++) {
      const refetched = page.waitForResponse(
        (r) => new URL(r.url()).pathname === "/api/audit-events" && r.status() === 200,
      );
      await header.locator("button").click();
      await refetched;
      const direction = click === 0 ? "ascending" : "descending";
      await expect(header).toHaveAttribute("aria-sort", direction);
      await expect(section.getByText("Page 1 of 2")).toBeVisible();
      await expect(rows.first()).toBeVisible();
      const widths = await headerWidths(section);
      console.log(`HEL-2075 widths ${key} ${direction}: ${JSON.stringify(widths)}`);
      widths.forEach((w, i) => {
        if (Math.abs(w - baseline[i]) > 0.5) {
          differing.push(`${key} ${direction} col ${i}: ${w} vs default ${baseline[i]}`);
        }
      });
    }
  }
  expect(
    differing,
    `columns whose width moved by more than 0.5 px:\n${differing.join("\n")}`,
  ).toEqual([]);
});

test("a long resource id never wraps at 390 px and stays reachable", async ({ page, request }) => {
  test.setTimeout(180_000);
  const section = await openAudit(page, request, { width: 390, height: 844 });
  await expect(section.locator("tbody tr").first()).toContainText("dashboard");

  // Distinct line tops of the id's own text (a DOM Range over exactly the id's characters; the same probe works on
  // the old plain-text cell and the new id span): more than one is a wrap.
  const lineTops = await page.evaluate((id) => {
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      const at = (n.textContent ?? "").indexOf(id);
      if (at < 0 || !n.parentElement?.closest("td")) continue;
      const range = document.createRange();
      range.setStart(n, at);
      range.setEnd(n, at + id.length);
      return new Set(Array.from(range.getClientRects()).map((r) => Math.round(r.top))).size;
    }
    return -1;
  }, LONG_ID);
  console.log(`HEL-2075 long id line count at 390 px: ${lineTops}`);
  expect.soft(lineTops, "the long resource id occupies exactly one line").toBe(1);

  const scroll = section.locator(".audit-event-table__scroll");
  const overflow = await scroll.evaluate((el) => ({ sw: el.scrollWidth, cw: el.clientWidth }));
  console.log(`HEL-2075 scroll box at 390 px: ${JSON.stringify(overflow)}`);
  expect
    .soft(overflow.sw, "the table scrolls horizontally inside its scroll area")
    .toBeGreaterThan(overflow.cw);

  expect.soft(await spilledWhenCells(section), "no When timestamp spills into Source").toEqual([]);

  await assertIdUnderlineWidth(section, "390 px");

  // The id element: clipped (ellipsis) before focus, shown in full once keyboard focus reaches it.
  const idEl = section.locator("td span").filter({ hasText: LONG_ID });
  expect.soft(await idEl.count(), "the id has its own element").toBe(1);
  await section.scrollIntoViewIfNeeded();
  await page.screenshot({ path: evidencePath("HEL-2075", `id-${THEME}-390-unfocused.png`) });
  if ((await idEl.count()) === 1) {
    const clipped = await idEl.evaluate((el) => ({ sw: el.scrollWidth, cw: el.clientWidth }));
    console.log(`HEL-2075 id element before focus: ${JSON.stringify(clipped)}`);
    expect.soft(clipped.sw, "the id is ellipsised before focus").toBeGreaterThan(clipped.cw);
  }

  // Reach the id with Tab (bounded loop, never a counted number of presses).
  await section.locator("thead .sortable-th__btn").first().focus();
  let reached = false;
  for (let i = 0; i < 40 && !reached; i++) {
    await page.keyboard.press("Tab");
    reached = await page.evaluate((id) => {
      const el = document.activeElement;
      return el instanceof HTMLElement && el.tagName === "SPAN" && el.textContent === id;
    }, LONG_ID);
  }
  expect.soft(reached, "Tab reaches the resource id").toBe(true);
  if (reached) {
    const shown = await page.evaluate(() => {
      const el = document.activeElement as HTMLElement;
      return { sw: el.scrollWidth, cw: el.clientWidth, title: el.title };
    });
    console.log(`HEL-2075 id element focused: ${JSON.stringify(shown)}`);
    expect.soft(shown.sw, "the focused id is shown in full").toBeLessThanOrEqual(shown.cw);
    expect.soft(shown.title).toBe(LONG_ID);
    await page.screenshot({ path: evidencePath("HEL-2075", `id-${THEME}-390-focused.png`) });
  }

  // Every type style (Settings > Appearance > Type style rebinds the body font): the nowrap When timestamp must fit
  // its fixed column at the table's minimum width. The widest case is a two-digit hour with PM, injected into the
  // cells (measurement only; React does not re-render them). Not a test matrix: three attribute flips in this test.
  await page.evaluate(() => {
    document
      .querySelectorAll(".audit-event-table__td--when")
      .forEach((c) => (c.textContent = "12/31/2026, 12:58:58 PM"));
  });
  for (const style of ["sans", "serif", "mono"]) {
    await page.evaluate((s) => document.documentElement.setAttribute("data-type-style", s), style);
    const spilled = await spilledWhenCells(section);
    console.log(
      `HEL-2075 When cells spilling under ${style} at 390 px: ${spilled.length} ${spilled[0] ?? ""}`,
    );
    expect.soft(spilled, `no When timestamp spills under the ${style} type style`).toEqual([]);
  }
  // An ordinary 36-character UUID has real headroom in the Resource column (not exactly full) at the minimum width.
  // HEL-2100: the id span now sizes to its text, so the column's room is its cell's content width, not the span's.
  const uuidSlack = await section.locator("td:nth-child(2) span").evaluateAll((spans) =>
    spans
      .filter((s) => s.textContent?.length === 36)
      .map((s) => {
        // scrollWidth never drops below clientWidth, so measure the text itself.
        const range = document.createRange();
        range.selectNodeContents(s);
        const td = s.closest("td") as HTMLElement;
        const cs = getComputedStyle(td);
        const content = td.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
        return content - range.getBoundingClientRect().width;
      }),
  );
  console.log(`HEL-2075 smallest 36-character id slack at 390 px: ${Math.min(...uuidSlack)}`);
  expect.soft(Math.min(...uuidSlack), "a UUID fits with headroom").toBeGreaterThanOrEqual(32);
});
