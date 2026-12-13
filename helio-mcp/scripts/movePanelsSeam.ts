/**
 * HEL-1768 live seam check: `move_panels` and sized `create_content_panel` against a REAL backend.
 *
 *   DATABASE_URL=<the backend's URL> DB_USER=<user, when the URL has none> \
 *   BASE_URL=http://localhost:<port> npx tsx scripts/movePanelsSeam.ts
 *
 * DATABASE_URL (and DB_USER / DB_PASSWORD when the URL carries no credentials) must be the values the backend under test
 * was started with: the cleanup reads the database from the environment only (e2e/support/db.cjs), and refuses to run
 * when the registered user is not in that database.
 *
 * Deterministic race: a fetch wrapper performs a COMPETING layout write (through a second HelioApi)
 * just before forwarding move_panels' first PATCH, so that PATCH is a real 409 from the backend.
 * Registers a throwaway @example.test user and deletes it by exact (id, email) at the end.
 */

import { randomBytes } from "node:crypto";
import { createRequire } from "node:module";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { HelioApi } from "../src/helioApi.js";
import { HelioHttpClient, type HelioRequestInit } from "../src/httpClient.js";
import type { HelioConfig } from "../src/config.js";
import { createServer } from "../src/server.js";
import { mintBootstrapPat, register } from "./isolatedAuth.js";

const require = createRequire(import.meta.url);
const { deleteUsersAndFolders } = require("../../e2e/support/userCleanupRun.cjs") as {
  deleteUsersAndFolders: (
    records: { id: string; email: string }[],
    deps?: { label?: string },
  ) => { removed: number; failed: number; total: number };
};
const { psql } = require("../../e2e/support/db.cjs") as {
  psql: (
    sql: string,
    options: { label: string; anchorUserId?: string; unanchored?: string },
  ) => string[];
};

const baseUrl = process.env.BASE_URL ?? "";
if (!baseUrl) throw new Error("BASE_URL is required");

let failures = 0;
function check(name: string, ok: boolean, detail?: unknown): void {
  if (!ok) failures++;
  console.log(`${ok ? "PASS" : "FAIL"}  ${name}${ok ? "" : `  ${JSON.stringify(detail)}`}`);
}

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any -- untyped backend JSON in a probe script
type Item = { panelId: string; x: number; y: number; w: number; h: number };

async function main(): Promise<void> {
  console.log(`# HEL-1768 move_panels seam check  base=${baseUrl}`);
  const email = `hel1768-seam-${Date.now()}-${randomBytes(3).toString("hex")}@example.test`;
  const reg = await register(baseUrl, email, randomBytes(12).toString("hex"));
  const pat = await mintBootstrapPat(baseUrl, reg.cookie, "hel1768");
  const record = { id: reg.userId, email };
  console.log(`user ${record.id} ${record.email} (throwaway)`);
  let proven = false;

  try {
    // Proves, while the user exists, that the helper's connection is the backend's database (the id comes from the
    // backend's register response); the post-delete count below runs on that already-proven connection. A refusal
    // stays loud (it propagates to main's catch, exit 2).
    psql("SELECT 1;", { label: "seam connection proof", anchorUserId: record.id });
    proven = true;
    const config = { baseUrl, pat: pat.token } as HelioConfig;
    const rival = new HelioApi(new HelioHttpClient(config));
    const patches: { n: number; body: Json }[] = [];
    let before: (() => Promise<void>) | undefined; // runs once, just before the next dashboard PATCH
    const fetchImpl = async (url: string, init: HelioRequestInit) => {
      if (init.method === "PATCH" && /\/api\/dashboards\/[^/]+$/.test(url)) {
        patches.push({ n: patches.length + 1, body: JSON.parse(init.body as string) as Json });
        const hook = before;
        before = undefined;
        if (hook) await hook();
      }
      return fetch(url, init);
    };
    const api = new HelioApi(new HelioHttpClient(config, { fetchImpl }));
    const server = createServer(api);
    const [ct, st] = InMemoryTransport.createLinkedPair();
    const client = new Client({ name: "seam", version: "0" });
    await Promise.all([server.connect(st), client.connect(ct)]);

    const call = async (name: string, args: Json) => {
      const r = await client.callTool({ name, arguments: args });
      const raw = (r.content as { text: string }[])[0]!.text;
      let json: Json = {};
      try {
        json = JSON.parse(raw) as Json;
      } catch {
        /* plain-text error */
      }
      return { isError: r.isError === true, json, raw };
    };
    const stored = async (dashboardId: string): Promise<Json> => {
      const r = (await call("get_dashboard", { dashboardId })).json;
      return (r.dashboard ?? r) as Json;
    };
    const lgItem = (d: Json, id: string) => (d.layout.lg as Item[]).find((i) => i.panelId === id);
    const pos = (i: Item | undefined) => (i ? `${i.x},${i.y},${i.w},${i.h}` : "absent");

    const dashboardId = (await call("create_dashboard", { name: "HEL-1768 seam" })).json
      .id as string;
    const ids: string[] = [];
    for (const t of ["A", "B", "C"]) {
      const r = await call("create_content_panel", {
        dashboardId,
        type: "text",
        title: t,
        config: { content: t },
      });
      ids.push(r.json.id as string);
    }
    const [A, B, C] = ids as [string, string, string];
    const v0 = (await stored(dashboardId)).layoutVersion as number;
    const set = await call("update_dashboard_layout", {
      dashboardId,
      expectedLayoutVersion: v0,
      items: [
        { panelId: A, x: 0, y: 0, w: 4, h: 3 },
        { panelId: B, x: 4, y: 0, w: 4, h: 3 },
        { panelId: C, x: 8, y: 0, w: 4, h: 3 },
      ],
    });
    check("setup: A,B,C placed in lg", !set.isError, set.raw.slice(0, 200));

    // 1. plain move, no version: only A changes.
    patches.length = 0;
    const m1 = await call("move_panels", { dashboardId, items: [{ panelId: A, y: 3 }] });
    const s1 = await stored(dashboardId);
    check("move_panels without a version succeeds", !m1.isError, m1.raw.slice(0, 300));
    check(
      "one PATCH sent, lg only",
      patches.length === 1 && Object.keys(patches[0]!.body.layout).join() === "lg",
      patches,
    );
    check("A moved to y=3 keeping x/w/h", pos(lgItem(s1, A)) === "0,3,4,3", pos(lgItem(s1, A)));
    check(
      "B and C untouched",
      pos(lgItem(s1, B)) === "4,0,4,3" && pos(lgItem(s1, C)) === "8,0,4,3",
    );
    check(
      "result carries the new layoutVersion",
      m1.json.layoutVersion === s1.layoutVersion,
      m1.json.layoutVersion,
    );

    // 2. a competing move of an UNNAMED panel between the read and the PATCH survives the retry.
    patches.length = 0;
    before = async () => {
      const cur = await stored(dashboardId);
      await rival.updateDashboardLayout(
        dashboardId,
        { lg: (cur.layout.lg as Item[]).map((i) => (i.panelId === C ? { ...i, y: 6 } : i)) },
        cur.layoutVersion as number,
      );
    };
    const m2 = await call("move_panels", {
      dashboardId,
      items: [{ panelId: A, x: 0, y: 3, w: 6 }],
    });
    const s2 = await stored(dashboardId);
    check("retry after a concurrent unnamed move succeeds", !m2.isError, m2.raw.slice(0, 300));
    check("two PATCHes (first was a real 409)", patches.length === 2, patches.length);
    check("rival's move of C survived", pos(lgItem(s2, C)) === "8,6,4,3", pos(lgItem(s2, C)));
    check("A got its requested size", pos(lgItem(s2, A)) === "0,3,6,3", pos(lgItem(s2, A)));

    // 3. a competing move of a NAMED panel is surfaced, never overwritten.
    patches.length = 0;
    before = async () => {
      const cur = await stored(dashboardId);
      await rival.updateDashboardLayout(
        dashboardId,
        { lg: (cur.layout.lg as Item[]).map((i) => (i.panelId === A ? { ...i, y: 9 } : i)) },
        cur.layoutVersion as number,
      );
    };
    const m3 = await call("move_panels", { dashboardId, items: [{ panelId: A, x: 1 }] });
    const s3 = await stored(dashboardId);
    check(
      "named panel changed -> layout_conflict named_panel_changed",
      m3.isError && m3.json.reason === "named_panel_changed" && m3.json.changedPanelIds?.[0] === A,
      m3.raw.slice(0, 300),
    );
    check(
      "one PATCH only, rival's A placement stored",
      patches.length === 1 && pos(lgItem(s3, A)) === "0,9,6,3",
      pos(lgItem(s3, A)),
    );

    // 4. unknown / deleted id refused with no PATCH.
    patches.length = 0;
    const m4 = await call("move_panels", {
      dashboardId,
      items: [{ panelId: "no-such-panel", x: 1, y: 1, w: 2, h: 2 }],
    });
    check("unknown id refused, no PATCH", m4.isError && patches.length === 0, m4.raw.slice(0, 200));
    await call("delete_panel", { panelId: C });
    const m5 = await call("move_panels", {
      dashboardId,
      items: [{ panelId: C, x: 1, y: 1, w: 2, h: 2 }],
    });
    check("deleted id refused, no PATCH", m5.isError && patches.length === 0, m5.raw.slice(0, 200));

    // 5. sized content panel.
    const sized = await call("create_content_panel", {
      dashboardId,
      type: "markdown",
      title: "Wide",
      config: { content: "wide" },
      w: 12,
      h: 6, // the backend clamps a markdown panel below 5 rows up to its readable minimum
    });
    const s5 = await stored(dashboardId);
    check(
      "sized panel created with layoutVersion",
      !sized.isError && sized.json.layoutVersion === s5.layoutVersion,
      sized.raw.slice(0, 300),
    );
    const wide = lgItem(s5, sized.json.id as string);
    check("sized panel is 12x6 in lg", !!wide && wide.w === 12 && wide.h === 6, pos(wide));
    check("A (existing) kept its placement", pos(lgItem(s5, A)) === "0,9,6,3", pos(lgItem(s5, A)));

    await Promise.all([client.close(), server.close()]);
  } finally {
    if (!proven) {
      // The helpers are not connected to the backend's database, so a delete here could not reach the user; name it
      // so it can be removed by exact (id, email) with the right connection.
      console.error(`throwaway user left in the backend's database: ${record.id} ${record.email}`);
    } else {
      const folders = deleteUsersAndFolders([record], { label: "seam userCleanup" });
      check("conversation folders removed with no failure", folders.failed === 0, folders);
      const left = psql(`SELECT count(*) FROM users WHERE id = '${record.id}';`, {
        label: "seam verify",
        unanchored: "post-delete-verify",
      });
      check("throwaway user deleted by exact (id, email)", left[0] === "0", left);
    }
  }
  console.log(failures === 0 ? "RESULT: GREEN" : `RESULT: RED (${failures} failed)`);
  process.exit(failures === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("seam check crashed:", e instanceof Error ? e.message : e);
  process.exit(2);
});
