/**
 * HEL-1765: every default response of the bounded reads is at most the response cap on a ticket-scale workspace,
 * an explicit large limit is still capped, and the touched descriptions point at the paging controls (<= 4096).
 */

import {
  buildReadSizeWorkspace,
  callToolText,
  readContextResourceText,
  toolDescriptions,
  contextResourceDescription,
  ROWS_SOURCE_ID,
} from "./testing/readSizeFixture.js";

import {
  DEFAULT_SOURCES_LIMIT,
  DEFAULT_PIPELINES_LIMIT,
  DEFAULT_ROWS_LIMIT,
} from "./tools/readLists.js";

const CAP = 25_000;
const ws = buildReadSizeWorkspace();

describe("bounded reads stay under the response cap with default arguments (ticket-scale workspace)", () => {
  it.each([
    ["list_data_sources", {}],
    ["list_pipelines", {}],
    ["get_dataset_rows", { dataSourceId: ROWS_SOURCE_ID }],
    ["get_workspace_context", {}],
    ["get_workspace_context", { concise: true }],
  ])("%s %j", async (name, args) => {
    const { text, isError } = await callToolText(ws.api, name, args);
    expect(isError).toBe(false);
    expect(text.length).toBeLessThanOrEqual(CAP);
  });

  it("the helio://workspace/context resource", async () => {
    expect((await readContextResourceText(ws.api)).length).toBeLessThanOrEqual(CAP);
  });

  it("a default page is a calibrated page: it stops at its page size, not at the cap", async () => {
    const sources = JSON.parse((await callToolText(ws.api, "list_data_sources")).text);
    const pipelines = JSON.parse((await callToolText(ws.api, "list_pipelines")).text);
    const rows = JSON.parse(
      (await callToolText(ws.api, "get_dataset_rows", { dataSourceId: ROWS_SOURCE_ID })).text,
    );
    expect(sources.page.stoppedBy).toBe("limit");
    expect(pipelines.page.stoppedBy).toBe("limit");
    expect(rows.page.stoppedBy).toBe("limit");
    expect(sources.items).toHaveLength(DEFAULT_SOURCES_LIMIT);
    expect(pipelines.items).toHaveLength(DEFAULT_PIPELINES_LIMIT);
    expect(rows.rows).toHaveLength(DEFAULT_ROWS_LIMIT);
  });
});

describe("an explicit large limit is still capped", () => {
  it.each([
    ["list_data_sources", { limit: 500 }],
    ["list_pipelines", { limit: 500 }],
    ["get_dataset_rows", { dataSourceId: ROWS_SOURCE_ID, limit: 500 }],
  ])("%s %j", async (name, args) => {
    const { text } = await callToolText(ws.api, name, args);
    expect(text.length).toBeLessThanOrEqual(CAP);
    const parsed = JSON.parse(text);
    expect(parsed.page.stoppedBy).toBe("cap");
  });
});

describe("descriptions point agents at the paging controls (<= 4096 characters)", () => {
  it("every touched description is within the harness cap and names its controls", async () => {
    const d = await toolDescriptions(ws.api);
    const resource = await contextResourceDescription(ws.api);
    for (const text of [
      d["list_data_sources"]!,
      d["list_pipelines"]!,
      d["get_dataset_rows"]!,
      d["get_workspace_context"]!,
      resource,
    ]) {
      expect(text.length).toBeLessThanOrEqual(4096);
    }
    for (const control of ["limit", "offset", "tag", "lean", "25,000", "page"]) {
      expect(d["list_data_sources"]).toContain(control);
    }
    for (const control of ["limit", "offset", "tag", "lean", "25,000", "items"]) {
      expect(d["list_pipelines"]).toContain(control);
    }
    for (const control of ["limit", "cursor", "nextCursor", "25,000", "page"]) {
      expect(d["get_dataset_rows"]).toContain(control);
    }
    for (const control of ["dataSourceOffset", "pipelineOffset", "truncation.page", "25,000"]) {
      expect(d["get_workspace_context"]).toContain(control);
    }
    expect(d["get_workspace_context"]).not.toContain("can exceed this tool's byte budget");
    expect(resource).toContain("first page");
  });
});
