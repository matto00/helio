/**
 * HEL-1765 D7: get_workspace_context and the helio://workspace/context resource page data sources and pipelines
 * under the cap, report the page in `truncation.page`, and never loop past the assembled set.
 */

import {
  buildReadSizeWorkspace,
  callToolText,
  readContextResourceText,
} from "./testing/readSizeFixture.js";
import type { HelioApi } from "./helioApi.js";

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const CAP = 25_000;
const call = async (
  api: HelioApi,
  args: Record<string, unknown>,
): Promise<{ body: Json; text: string }> => {
  const { text } = await callToolText(api, "get_workspace_context", args);
  return { body: JSON.parse(text) as Json, text };
};

async function pageContext(api: HelioApi, base: Record<string, unknown>): Promise<Json[]> {
  const pages: Json[] = [];
  let args = base;
  for (let i = 0; i < 400; i++) {
    const { body } = await call(api, args);
    pages.push(body);
    const next = body["truncation"].page.next;
    if (!next) return pages;
    args = { ...base, ...next };
  }
  throw new Error("context paging did not terminate");
}

describe("get_workspace_context pages under the cap", () => {
  const ws = buildReadSizeWorkspace();

  it.each([[{}], [{ concise: true }]])(
    "following the next offsets returns every source and pipeline exactly once (%j)",
    async (base) => {
      const pages = await pageContext(ws.api, base);
      for (const p of pages) {
        expect(JSON.stringify(p, null, 2).length).toBeLessThanOrEqual(CAP);
      }
      expect(pages.length).toBeGreaterThan(1);
      expect(pages.flatMap((p) => p["dataSources"].map((s: Json) => s["id"]))).toEqual(
        ws.sources.map((s) => s.id),
      );
      expect(pages.flatMap((p) => p["pipelines"].map((s: Json) => s["id"]))).toEqual(
        ws.pipelines.map((s) => s.id),
      );
    },
  );

  it("the first page reports the page, the next offsets and a note, and applied is true", async () => {
    const { body } = await call(ws.api, { concise: true });
    const t = body["truncation"];
    expect(t.page.dataSources).toMatchObject({ offset: 0, total: 40 });
    expect(t.page.pipelines).toMatchObject({ offset: 0, total: 70 });
    expect(t.page.dataSources.returned).toBe(body["dataSources"].length);
    expect(t.page.pipelines.returned).toBe(body["pipelines"].length);
    expect(t.page.next).toEqual({
      dataSourceOffset: body["dataSources"].length,
      pipelineOffset: body["pipelines"].length,
    });
    expect(typeof t.page.note).toBe("string");
    expect(t.applied).toBe(true);
    expect(body["counts"]).toMatchObject({ dataSources: 40, pipelines: 70 });
  });

  it("full mode: a short page reports applied true with no omitted detail, on the first and a later page", async () => {
    const first = (await call(ws.api, {})).body;
    expect(first["truncation"].page.next).toBeDefined();
    expect(first["truncation"].applied).toBe(true);
    expect(first["truncation"].omittedDetailKinds).toEqual([]);
    const later = (await call(ws.api, { dataSourceOffset: 40, pipelineOffset: 10 })).body;
    expect(later["truncation"].applied).toBe(true);
    expect(later["truncation"].omittedDetailKinds).toEqual([]);
  });

  it("concise still omits exactly the detail it omits today", async () => {
    const { body } = await call(ws.api, { concise: true });
    expect(body["truncation"].omittedDetailKinds).toEqual([
      "pipelineStepOutputColumns",
      "dataSourceInferredSchema",
    ]);
    expect(body["dataSources"][0]).toHaveProperty("inferredSchemaFieldCount");
    expect(body["dataSources"][0]).not.toHaveProperty("inferredSchema");
  });

  it("estimatedSizeBytes is the emitted text length, truncation included", async () => {
    const { body, text } = await call(ws.api, { concise: true });
    expect(body["truncation"].estimatedSizeBytes).toBe(text.length);
    expect(body["truncation"].budgetBytes).toBe(CAP);
  });

  it("offsets are honoured: a later offset starts at that entity", async () => {
    const { body } = await call(ws.api, {
      concise: true,
      dataSourceOffset: 10,
      pipelineOffset: 30,
    });
    expect(body["dataSources"][0]["id"]).toBe(ws.sources[10]!.id);
    if (body["pipelines"].length > 0) expect(body["pipelines"][0]["id"]).toBe(ws.pipelines[30]!.id);
    expect(body["truncation"].page.dataSources.offset).toBe(10);
    expect(body["truncation"].page.pipelines.offset).toBe(30);
  });

  it("the resource returns the first page in default mode, under the cap", async () => {
    const text = await readContextResourceText(ws.api);
    const body = JSON.parse(text) as Json;
    expect(text.length).toBeLessThanOrEqual(CAP);
    expect(body["truncation"].page.next).toBeDefined();
    expect(body["dataSources"][0]["id"]).toBe(ws.sources[0]!.id);
  });

  it("a workspace that fits entirely reports no next offsets and applied false (full mode)", async () => {
    const small = buildReadSizeWorkspace({ sources: 2, pipelines: 2 });
    const { body } = await call(small.api, {});
    expect(body["truncation"].page.next).toBeUndefined();
    expect(body["truncation"].applied).toBe(false);
    expect(body["truncation"].omittedDetailKinds).toEqual([]);
    expect(body["dataSources"]).toHaveLength(2);
    expect(body["pipelines"]).toHaveLength(2);
  });
});

describe("context floors and the 200-source fetch", () => {
  it("oversized non-paged sections are flagged and one entity is still returned", async () => {
    const heavy = buildReadSizeWorkspace({ dashboards: 600, sources: 3, pipelines: 3 });
    const { body } = await call(heavy.api, { concise: true });
    expect(body["truncation"].structuralFloorExceedsBudget).toBe(true);
    expect(body["dataSources"].length + body["pipelines"].length).toBeGreaterThanOrEqual(1);
  });

  it("one oversized source alone exceeding the cap is returned and flagged (not a floor overflow)", async () => {
    const big = buildReadSizeWorkspace({ oversizedSourceChars: 30_000, sources: 3, pipelines: 3 });
    const { body } = await call(big.api, {});
    expect(body["dataSources"]).toHaveLength(1);
    expect(body["truncation"].page.oversizedEntity).toBe(true);
    expect(body["truncation"].structuralFloorExceedsBudget).toBe(false);
    expect(body["truncation"].page.next).toEqual({ dataSourceOffset: 1, pipelineOffset: 0 });
  });

  it("a normal workspace does not flag the floor", async () => {
    const { body } = await call(buildReadSizeWorkspace().api, { concise: true });
    expect(body["truncation"].structuralFloorExceedsBudget).toBe(false);
  });

  it("more than 200 sources: paging ends after the 200 assembled and names list_data_sources offset 200", async () => {
    const many = buildReadSizeWorkspace({ sources: 250, pipelines: 3 });
    const pages = await pageContext(many.api, { concise: true });
    const ids = pages.flatMap((p) => p["dataSources"].map((s: Json) => s["id"]));
    expect(ids).toEqual(many.sources.slice(0, 200).map((s) => s.id));
    const last = pages[pages.length - 1]!["truncation"];
    expect(last.paginationTruncatedResources).toContain("dataSources");
    expect(last.page.next).toBeUndefined();
    expect(last.page.note).toContain("list_data_sources");
    expect(last.page.note).toContain("offset: 200");
  });
});
