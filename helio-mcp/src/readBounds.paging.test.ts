/**
 * HEL-1765: paging completeness, the in-response marker, lean modes, the oversized-entity flag and the
 * cap-shortened row cursor of list_data_sources / list_pipelines / get_dataset_rows.
 */

import {
  buildReadSizeWorkspace,
  callToolText,
  rowSeq,
  ROWS_SOURCE_ID,
  TICKET_ROW_COUNT,
} from "./testing/readSizeFixture.js";
import type { HelioApi } from "./helioApi.js";

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const ws = buildReadSizeWorkspace();
const call = async (
  api: HelioApi,
  name: string,
  args: Record<string, unknown> = {},
): Promise<Json> => JSON.parse((await callToolText(api, name, args)).text) as Json;

/** Follows `page.next` from the first page until it is absent; returns every page. */
async function pageAll(
  api: HelioApi,
  name: string,
  base: Record<string, unknown>,
): Promise<Json[]> {
  const pages: Json[] = [];
  let args = base;
  for (let i = 0; i < 200; i++) {
    const body = await call(api, name, args);
    pages.push(body);
    if (!body["page"].next) return pages;
    args = { ...base, ...body["page"].next };
  }
  throw new Error("paging did not terminate");
}

describe("paging through every page returns every entity exactly once", () => {
  it("list_data_sources (default, lean, and an explicit large limit)", async () => {
    for (const args of [{}, { lean: true }, { limit: 500 }]) {
      const pages = await pageAll(ws.api, "list_data_sources", args);
      const ids = pages.flatMap((p) => p["items"].map((s: Json) => s["id"]));
      expect(ids).toEqual(ws.sources.map((s) => s.id));
    }
  });

  it("list_data_sources with a tag filter pages over the filtered set", async () => {
    const pages = await pageAll(ws.api, "list_data_sources", { tag: "scratch" });
    const ids = pages.flatMap((p) => p["items"].map((s: Json) => s["id"]));
    expect(ids).toEqual(ws.sources.filter((s) => s.tag === "scratch").map((s) => s.id));
  });

  it("list_pipelines (default, lean, and an explicit large limit)", async () => {
    for (const args of [{}, { lean: true }, { limit: 500 }]) {
      const pages = await pageAll(ws.api, "list_pipelines", args);
      const ids = pages.flatMap((p) => p["items"].map((s: Json) => s["id"]));
      expect(ids).toEqual(ws.pipelines.map((p) => p.id));
    }
  });

  it("get_dataset_rows (default and an explicit large limit, which the cap shortens)", async () => {
    for (const extra of [{}, { limit: 500 }]) {
      const pages = await pageAll(ws.api, "get_dataset_rows", {
        dataSourceId: ROWS_SOURCE_ID,
        ...extra,
      });
      const ids = pages.flatMap((p) => p["rows"].map((r: Json) => r["id"]));
      expect(ids).toEqual(ws.rows.map((r) => r.id));
    }
  });
});

describe("the in-response marker", () => {
  it("a shortened list says why it stopped, the counts and the exact next arguments", async () => {
    const body = await call(ws.api, "list_data_sources");
    expect(body["page"]).toMatchObject({
      returned: body["items"].length,
      total: 40,
      offset: 0,
      stoppedBy: "limit",
      next: { offset: body["items"].length },
    });
    expect(body["page"].note).toContain(`${body["items"].length} of 40`);
    expect(body["page"].note).toContain(`offset: ${body["items"].length}`);
    expect(body["total"]).toBe(40);
    expect(body["offset"]).toBe(0);
  });

  it("a cap-shortened list reports stoppedBy cap", async () => {
    const body = await call(ws.api, "list_pipelines", { limit: 500 });
    expect(body["page"].stoppedBy).toBe("cap");
    expect(body["page"].returned).toBe(body["items"].length);
    expect(body["page"].next).toEqual({ offset: body["items"].length });
  });

  it("a complete response carries no next-page value", async () => {
    const body = await call(ws.api, "list_data_sources", { lean: true, limit: 500 });
    expect(body["items"]).toHaveLength(40);
    expect(body["page"].stoppedBy).toBe("end");
    expect(body["page"]).not.toHaveProperty("next");
    const rows = await call(ws.api, "get_dataset_rows", {
      dataSourceId: ROWS_SOURCE_ID,
      cursor: rowSeq(TICKET_ROW_COUNT - 3),
    });
    expect(rows["rows"]).toHaveLength(2);
    expect(rows["page"].stoppedBy).toBe("end");
    expect(rows["page"]).not.toHaveProperty("next");
    expect(rows).not.toHaveProperty("nextCursor");
  });

  it("an empty tag match is a complete empty page", async () => {
    const body = await call(ws.api, "list_pipelines", { tag: "no-such-tag" });
    expect(body["items"]).toEqual([]);
    expect(body["page"]).toMatchObject({ returned: 0, total: 0, stoppedBy: "end" });
  });
});

describe("list_pipelines pages with limit and offset", () => {
  it("returns the requested slice of the server's order with the envelope", async () => {
    const body = await call(ws.api, "list_pipelines", { offset: 20, limit: 5 });
    expect(body["items"].map((p: Json) => p["id"])).toEqual(
      ws.pipelines.slice(20, 25).map((p) => p.id),
    );
    expect(body).toMatchObject({ total: 70, offset: 20, limit: 5 });
    expect(Array.isArray(body)).toBe(false);
  });

  it("lean offset 20 limit 20 returns pipelines 21-40", async () => {
    const body = await call(ws.api, "list_pipelines", { offset: 20, limit: 20, lean: true });
    expect(body["items"].map((p: Json) => p["id"])).toEqual(
      ws.pipelines.slice(20, 40).map((p) => p.id),
    );
    expect(body["total"]).toBe(70);
  });

  it("an offset past the end is a complete empty page", async () => {
    const body = await call(ws.api, "list_pipelines", { offset: 500 });
    expect(body["items"]).toEqual([]);
    expect(body["page"].stoppedBy).toBe("end");
  });
});

describe("lean mode", () => {
  it("list_data_sources entries carry only id, name, type and tag", async () => {
    const body = await call(ws.api, "list_data_sources", { lean: true });
    for (const s of body["items"]) {
      expect(Object.keys(s).sort()).toEqual(["id", "name", "tag", "type"]);
    }
  });

  it("list_pipelines entries carry only id, name, tag and lastRunStatus", async () => {
    const body = await call(ws.api, "list_pipelines", { lean: true });
    for (const p of body["items"]) {
      expect(Object.keys(p).sort()).toEqual(["id", "lastRunStatus", "name", "tag"]);
    }
  });

  it("lean is opt-in: the default entry keeps every field it carries today", async () => {
    const body = await call(ws.api, "list_data_sources");
    expect(body["items"][0]).toHaveProperty("inferredSchema");
    const pipes = await call(ws.api, "list_pipelines");
    expect(pipes["items"][0]).toHaveProperty("roots");
  });

  it("a lean entry omits tag when the source has none", async () => {
    const base = buildReadSizeWorkspace({ sources: 2 });
    const api = {
      ...(base.api as unknown as Record<string, unknown>),
      listDataSources: async () => ({
        items: [{ ...base.sources[0]!, tag: undefined }],
        total: 1,
        offset: 0,
        limit: 200,
      }),
    } as unknown as HelioApi;
    const body = await call(api, "list_data_sources", { lean: true });
    expect(Object.keys(body["items"][0]).sort()).toEqual(["id", "name", "type"]);
  });
});

describe("a cap-shortened row page resumes after its last row", () => {
  it("nextCursor is the seq of the last returned row, so the next call starts at the first dropped row", async () => {
    const first = await call(ws.api, "get_dataset_rows", {
      dataSourceId: ROWS_SOURCE_ID,
      limit: 500,
    });
    expect(first["page"].stoppedBy).toBe("cap");
    const returned = first["rows"].length as number;
    expect(returned).toBeGreaterThan(0);
    expect(returned).toBeLessThan(TICKET_ROW_COUNT);
    expect(first["nextCursor"]).toBe(first["rows"][returned - 1]["seq"]);
    expect(first["nextCursor"]).toBe(rowSeq(returned - 1));
    expect(first["page"].next).toEqual({ cursor: first["nextCursor"] });
    expect(first["total"]).toBe(TICKET_ROW_COUNT);
    const second = await call(ws.api, "get_dataset_rows", {
      dataSourceId: ROWS_SOURCE_ID,
      cursor: first["nextCursor"],
      limit: 500,
    });
    expect(second["rows"][0]["id"]).toBe(ws.rows[returned]!.id);
  });

  it("a page stopped only by its limit passes the server's nextCursor through", async () => {
    const body = await call(ws.api, "get_dataset_rows", { dataSourceId: ROWS_SOURCE_ID, limit: 5 });
    expect(body["page"].stoppedBy).toBe("limit");
    expect(body["nextCursor"]).toBe(rowSeq(4));
    expect(body["page"].next).toEqual({ cursor: rowSeq(4) });
    expect(body["limit"]).toBe(5);
  });
});

describe("one oversized entity is still returned and flagged", () => {
  it("list_data_sources", async () => {
    const big = buildReadSizeWorkspace({ oversizedSourceChars: 30_000 });
    const body = await call(big.api, "list_data_sources");
    expect(body["items"]).toHaveLength(1);
    expect(body["oversizedEntity"]).toBe(true);
    expect(body["page"].next).toEqual({ offset: 1 });
  });

  it("list_pipelines", async () => {
    const big = buildReadSizeWorkspace({ oversizedPipelineChars: 30_000 });
    const body = await call(big.api, "list_pipelines");
    expect(body["items"]).toHaveLength(1);
    expect(body["oversizedEntity"]).toBe(true);
  });

  it("get_dataset_rows", async () => {
    const big = buildReadSizeWorkspace({ oversizedRowChars: 30_000 });
    const body = await call(big.api, "get_dataset_rows", { dataSourceId: ROWS_SOURCE_ID });
    expect(body["rows"]).toHaveLength(1);
    expect(body["oversizedEntity"]).toBe(true);
    expect(body["nextCursor"]).toBe(rowSeq(0));
  });

  it("an in-cap response never carries the flag", async () => {
    const body = await call(ws.api, "list_data_sources");
    expect(body).not.toHaveProperty("oversizedEntity");
  });
});
