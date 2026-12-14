import { expect, test, type Locator, type Page } from "@playwright/test";
import { randomUUID } from "node:crypto";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { waitForSettingsAuditTable } from "./support/settingsReady";

// HEL-2125 — a keyboard-focused resource id / actor token id in the Settings audit table keeps its WHOLE focus ring
// inside the table's scroll box (`overflow: auto` clips outlines at its padding box) and below the sticky header.
// Layout needs a real browser (jsdom has no layout), so this is the guard.
//
// Seed (one fresh user per test): the register/login events plus direct inserts with PINNED `created_at` (so the
// default newest-first order is the same on every run and in the 1280 before/after):
//  * row 1 (now + 2 s): a 110-character hyphenated resource id (same shape as HEL-2075's LONG_ID);
//  * row 2 (now + 1 s): an actor token id (column 3, the case Chromium does not focus-scroll when partly visible);
//  * 16 filler rows (an hour back) with a 36-character resource id each, so the 480 px scroll box overflows
//    vertically (the sticky-header case).
// The API only records server-generated 36-character UUIDs, so the direct insert is how a long id is produced.
// `audit_events` is append-only (V91 trigger, HEL-471): inserted rows are NEVER deleted; they are orphaned when the
// registry teardown deletes the user. The insert needs the backend's DATABASE_URL exported (db.cjs reads only the
// environment and refuses a database lacking the user). HEL2125_THEME=dark runs the same checks in the dark theme.

const THEME = process.env.HEL2125_THEME === "dark" ? "dark" : "light";
const TOLERANCE = 0.5;
const FILLERS = 16;
const LONG_ID = [
  "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d",
  "5e6f7a8b-9c0d-4e1f-a2b3-c4d5e6f7a8b9",
  "1f2e3d4c-5b6a-4978-8695-a4b3c2d1e0f9",
].join("-");
const TOKEN_ID = randomUUID();

async function openAudit(
  page: Page,
  request: Parameters<typeof currentUserId>[0],
  width: number,
  label: string,
) {
  await page.setViewportSize({ width, height: width === 390 ? 844 : 800 });
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), THEME);
  await registerAndLogin(page, request, {
    prefix: "hel2125",
    label: `${THEME}-${label}`,
    displayName: "HEL-2125",
    isolate: true,
  });
  const userId = await currentUserId(request);
  expect(LONG_ID).toHaveLength(110);
  psql(
    `INSERT INTO audit_events (actor_user_id, actor_token_id, source, action, resource_type, resource_id, created_at)
       VALUES ('${userId}', '${TOKEN_ID}', 'pat', 'dashboard.update', 'dashboard', gen_random_uuid()::text,
               now() + interval '1 second');
     INSERT INTO audit_events (actor_user_id, source, action, resource_type, resource_id, created_at)
       VALUES ('${userId}', 'ui', 'dashboard.update', 'dashboard', '${LONG_ID}', now() + interval '2 seconds');
     INSERT INTO audit_events (actor_user_id, source, action, resource_type, resource_id, created_at)
       SELECT '${userId}', 'ui', 'dashboard.update', 'dashboard', gen_random_uuid()::text,
              now() - interval '1 hour' + n * interval '1 second'
         FROM generate_series(1, ${FILLERS}) AS n;`,
    { label: "hel2125 seed", anchorUserId: userId },
  );
  await page.goto("/settings");
  await waitForSettingsAuditTable(page);
  await expect(page.locator("html")).toHaveAttribute("data-theme", THEME);
  return page
    .locator("section")
    .filter({ has: page.getByRole("heading", { name: "Audit history" }) });
}

// The active element as a short label (for the recorded Tab path) and its full text.
async function activeInfo(page: Page): Promise<{ d: string; t: string }> {
  return page.evaluate(() => {
    const el = document.activeElement;
    if (!(el instanceof HTMLElement)) return { d: "none", t: "" };
    const t = el.textContent ?? "";
    if (el.classList.contains("audit-event-table__scroll")) return { d: "scroll-box", t };
    if (el.matches(".sortable-th__btn")) return { d: `sort:${t.trim()}`, t };
    if (el.classList.contains("audit-event-table__id")) return { d: `id:${t.slice(0, 8)}`, t };
    return { d: el.tagName.toLowerCase(), t };
  });
}

// Real keyboard Tab (or Shift+Tab) from the scroll box until the target id is the active element (bounded, never a
// counted number of presses). The path (every element Tab visited) is returned for the log, as is the scroll offset
// just before the final press.
async function tabTo(page: Page, section: Locator, text: string) {
  await section.locator(".audit-event-table__scroll").focus();
  const path = ["scroll-box"];
  let before = { left: 0, top: 0 };
  for (let i = 0; i < 60; i++) {
    before = await section.locator(".audit-event-table__scroll").evaluate((b) => ({
      left: b.scrollLeft,
      top: b.scrollTop,
    }));
    await page.keyboard.press("Tab");
    const now = await activeInfo(page);
    path.push(now.d);
    if (now.t === text) return { reached: true, path, before };
  }
  return { reached: false, path, before };
}

// Waits until the scroll box has stopped moving (three frames with an unchanged position), so focus scrolling and the
// focus-driven wrap have settled.
async function settle(page: Page) {
  await page.evaluate(
    () =>
      new Promise<void>((done) => {
        const box = document.activeElement?.closest(".audit-event-table__scroll") as HTMLElement;
        let last = "";
        let same = 0;
        const tick = () => {
          const now = `${box.scrollLeft},${box.scrollTop}`;
          same = now === last ? same + 1 : 0;
          last = now;
          if (same >= 3) done();
          else requestAnimationFrame(tick);
        };
        tick();
      }),
  );
}

// The active element's ring rect (border box inflated by outline-width + outline-offset, from computed style) against
// the scroll box's visible client area and the sticky header's bottom. Positive `clip` = px of ring outside.
async function measureFocused(page: Page) {
  await settle(page);
  return page.evaluate(() => {
    const el = document.activeElement as HTMLElement;
    const cs = getComputedStyle(el);
    const reach = parseFloat(cs.outlineWidth) + parseFloat(cs.outlineOffset);
    const r = el.getBoundingClientRect();
    const box = el.closest(".audit-event-table__scroll") as HTMLElement;
    const b = box.getBoundingClientRect();
    const left = b.left + box.clientLeft;
    const top = b.top + box.clientTop;
    const headerBottom = Math.max(
      ...Array.from(box.querySelectorAll("thead th")).map(
        (th) => th.getBoundingClientRect().bottom,
      ),
    );
    const ring = { l: r.left - reach, t: r.top - reach, r: r.right + reach, b: r.bottom + reach };
    return {
      focusVisible: el.matches(":focus-visible"),
      reach,
      scroll: { left: box.scrollLeft, top: box.scrollTop },
      scrollY: window.scrollY,
      client: {
        l: left,
        t: top,
        r: left + box.clientWidth,
        b: top + box.clientHeight,
        headerBottom,
      },
      ring,
      clip: {
        left: left - ring.l,
        right: ring.r - (left + box.clientWidth),
        top: Math.max(top, headerBottom) - ring.t,
        bottom: ring.b - (top + box.clientHeight),
      },
    };
  });
}

async function assertRingInside(
  page: Page,
  label: string,
  edges: readonly ("left" | "right" | "top" | "bottom")[] = ["left", "right", "top", "bottom"],
) {
  const m = await measureFocused(page);
  console.log(`HEL-2125 ${label} ${THEME}: ${JSON.stringify(m)}`);
  expect.soft(m.focusVisible, `${label}: keyboard focus matches :focus-visible`).toBe(true);
  for (const edge of edges) {
    expect
      .soft(
        m.clip[edge],
        `the focused id's whole focus ring is inside the audit scroll box (${label}, ${edge} edge clipped by ${m.clip[edge]} px)`,
      )
      .toBeLessThanOrEqual(TOLERANCE);
  }
  return m;
}

test("a keyboard-focused actor token id keeps its whole focus ring visible at 390 px", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const section = await openAudit(page, request, 390, "token");
  const hit = await tabTo(page, section, TOKEN_ID);
  console.log(`HEL-2125 Tab path to the actor token id: ${hit.path.join(" > ")}`);
  expect(hit.reached, "Tab reaches the actor token id").toBe(true);
  await assertRingInside(page, "actor token id (column 3)");
});

// A regression guard, not the red: the long resource id is not clipped on current code (the probe measured 24-177 px
// of margin after a real Tab), and must stay so.
test("a keyboard-focused long resource id keeps its whole focus ring visible at 390 px", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const section = await openAudit(page, request, 390, "long");
  const hit = await tabTo(page, section, LONG_ID);
  console.log(`HEL-2125 Tab path to the long resource id: ${hit.path.join(" > ")}`);
  expect(hit.reached, "Tab reaches the long resource id").toBe(true);
  await assertRingInside(page, "long resource id (column 2)");
});

test("focusing an id that is already wholly visible does not move the scroll box", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const section = await openAudit(page, request, 390, "still");
  // Column 2 of the long id's row spans client x 59..311 at scrollLeft 100: wholly visible with its ring, so a scroll
  // here would be the handler moving something that needs no move.
  const box = section.locator(".audit-event-table__scroll");
  await box.evaluate((b) => {
    b.scrollLeft = 100;
  });
  const before = await box.evaluate((b) => ({ left: b.scrollLeft, top: b.scrollTop }));
  expect(before).toEqual({ left: 100, top: 0 });
  await section.locator(".audit-event-table__id", { hasText: LONG_ID }).focus();
  await settle(page);
  const after = await box.evaluate((b) => ({ left: b.scrollLeft, top: b.scrollTop }));
  console.log(
    `HEL-2125 still-visible id ${THEME}: before ${JSON.stringify(before)} after ${JSON.stringify(after)}`,
  );
  expect(after, "a wholly visible focused id leaves the scroll position unchanged").toEqual(before);
});

// The sticky-header case: the box is scrolled to the bottom, then Shift+Tab walks the resource ids upwards, so each id
// arrives from above the scrollport (a row the header partly covers included). Every step's ring must be below the
// header and inside the box.
test("Shift+Tab onto ids above the scrollport keeps every ring below the sticky header at 390 px", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const section = await openAudit(page, request, 390, "header");
  const box = section.locator(".audit-event-table__scroll");
  const overflow = await box.evaluate((b) => b.scrollHeight - b.clientHeight);
  expect(overflow, "the seed makes the scroll box overflow vertically").toBeGreaterThan(0);
  await box.evaluate((b) => {
    b.scrollTop = b.scrollHeight;
  });
  const last = section.locator(".audit-event-table__id").last();
  await last.focus();
  const path: string[] = [];
  let ids = 0;
  const violations: string[] = [];
  for (let i = 0; i < 60; i++) {
    const { d } = await activeInfo(page);
    path.push(d);
    if (!d.startsWith("id:")) break;
    ids++;
    const m = await measureFocused(page);
    for (const edge of ["left", "right", "top", "bottom"] as const) {
      if (m.clip[edge] > TOLERANCE)
        violations.push(`step ${ids} (${d}) ${edge} edge clipped by ${m.clip[edge]} px`);
    }
    await page.keyboard.press("Shift+Tab");
  }
  console.log(`HEL-2125 Shift+Tab path ${THEME}: ${path.join(" < ")}`);
  expect
    .soft(
      violations,
      "the focused id's whole focus ring is inside the audit scroll box and below its sticky header (Shift+Tab walk)",
    )
    .toEqual([]);
  expect(ids, "the walk visited every id from the bottom up").toBeGreaterThanOrEqual(FILLERS);
});

test("desktop geometry is recorded, and the ring is inside at 1280 px", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  const section = await openAudit(page, request, 1280, "desktop");
  const geometry = (phase: string) =>
    section.evaluate(
      (root, args) => {
        const box = root.querySelector(".audit-event-table__scroll") as HTMLElement;
        const ids = Array.from(root.querySelectorAll<HTMLElement>(".audit-event-table__id"));
        const round = (n: number) => Math.round(n * 100) / 100;
        const rect = (e: Element) => {
          const r = e.getBoundingClientRect();
          return [r.left, r.top, r.width, r.height].map(round);
        };
        return JSON.stringify({
          phase: args.phase,
          scrollBox: rect(box),
          scroll: [box.scrollLeft, box.scrollTop],
          pageScrollY: window.scrollY,
          scrollSize: [box.scrollWidth, box.scrollHeight, box.clientWidth, box.clientHeight],
          th: Array.from(root.querySelectorAll("thead th")).map((t) =>
            round(t.getBoundingClientRect().width),
          ),
          ids: ids.slice(0, 4).map(rect),
        });
      },
      { phase },
    );
  const unfocused = await geometry("unfocused");
  console.log(`HEL-2125 desktop ${THEME} geometry ${unfocused}`);
  const hit = await tabTo(page, section, LONG_ID);
  console.log(`HEL-2125 desktop Tab path: ${hit.path.join(" > ")}`);
  expect(hit.reached, "Tab reaches the long resource id").toBe(true);
  console.log(`HEL-2125 desktop ${THEME} geometry ${await geometry("focused")}`);
  const m = await assertRingInside(page, "long resource id at 1280 px");
  // The scroll offset AFTER the Tab onto the id (not the one read before it) against the one before it: a wholly
  // visible id must not move the box.
  expect(
    m.scroll,
    "a Tab onto a wholly visible id at 1280 px leaves the scroll position as it was",
  ).toEqual(hit.before);
  expect(m.scroll, "the box was unscrolled before the Tab").toEqual({ left: 0, top: 0 });
});
