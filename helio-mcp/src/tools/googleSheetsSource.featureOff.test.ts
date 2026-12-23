/**
 * HEL-2216 D4/D10: MCP decides nothing about the Sheets feature flag; it forwards the backend's answer. With Sheets off for the caller the
 * backend refuses connector create and source create with the committed `403 FEATURE_OFF` body
 * (`shared-test-fixtures/feature-flags/sheets-feature-off.json`, which FeatureFlagSeamSpec asserts the real route writes). The tool reports
 * it as a tool error carrying the backend's message and makes no further calls. "On for one group" is the backend's decision, covered by its
 * route specs; the success paths are in googleSheetsSource.test.ts.
 */

import { readFileSync } from "fs";
import { resolve } from "path";

import { HelioApi } from "../helioApi.js";
import { HelioHttpClient, type HelioRequestInit } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import {
  GOOGLE_SHEETS_SOURCE_DESCRIPTION,
  createGoogleSheetsSourceHandler,
} from "./googleSheetsSource.js";

const config: HelioConfig = { baseUrl: "https://helio.test", pat: "pat-abc" } as HelioConfig;
const FEATURE_OFF_BODY = JSON.parse(
  readFileSync(
    resolve(__dirname, "../../../shared-test-fixtures/feature-flags/sheets-feature-off.json"),
    "utf8",
  ),
) as { message: string; code: string };

function reply(status: number, body: unknown) {
  return {
    status,
    statusText: String(status),
    ok: status >= 200 && status < 300,
    headers: { get: () => null },
    json: async () => body,
    text: async () => JSON.stringify(body),
  } as unknown as Response;
}

function harness(existingConnectors: unknown[]) {
  const calls: Array<{ method: string; path: string }> = [];
  const fetchImpl = (url: string, init: HelioRequestInit) => {
    const method = init.method ?? "GET";
    const path = new URL(url).pathname;
    calls.push({ method, path });
    if (method === "GET" && path === "/api/connectors")
      return Promise.resolve(reply(200, { items: existingConnectors }));
    if (method === "POST" && (path === "/api/connectors" || path === "/api/sources"))
      return Promise.resolve(reply(403, FEATURE_OFF_BODY));
    return Promise.resolve(reply(404, { message: `no route for ${method} ${path}` }));
  };
  return { api: new HelioApi(new HelioHttpClient(config, { fetchImpl })), calls };
}

const input = { name: "Budget", spreadsheetId: "abc_123-X", tab: "Sheet1", range: "A1:D20" };
const textOf = (r: { content: Array<{ type: string; text?: string }> }) =>
  r.content.find((c) => c.type === "text")?.text ?? "";

describe("create_google_sheets_data_source with Sheets off for the caller (HEL-2216)", () => {
  it("reports the backend's FEATURE_OFF refusal of the connector create as a tool error, with no further calls", async () => {
    const { api, calls } = harness([]);
    const result = await createGoogleSheetsSourceHandler(api, input);
    expect(result.isError).toBe(true);
    expect(textOf(result)).toContain(FEATURE_OFF_BODY.message);
    expect(calls).toEqual([
      { method: "GET", path: "/api/connectors" },
      { method: "POST", path: "/api/connectors" },
    ]);
  });

  it("reports the refusal of the source create too, and never asks for the grant status", async () => {
    const existing = {
      id: "c1",
      name: "Google Sheets",
      kind: "rest_api",
      pending: false,
      createdAt: "2026-01-01T00:00:00Z",
      config: { authType: "oauth2", oauthProvider: "google_sheets", brand: "google_sheets" },
    };
    const { api, calls } = harness([existing]);
    const result = await createGoogleSheetsSourceHandler(api, input);
    expect(result.isError).toBe(true);
    expect(textOf(result)).toContain(FEATURE_OFF_BODY.message);
    expect(calls).toEqual([
      { method: "GET", path: "/api/connectors" },
      { method: "POST", path: "/api/sources" },
    ]);
  });

  it("tells the agent about the refusal in the tool description", () => {
    expect(GOOGLE_SHEETS_SOURCE_DESCRIPTION).toContain("FEATURE_OFF");
  });
});
