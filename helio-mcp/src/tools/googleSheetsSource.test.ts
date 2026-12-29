/**
 * HEL-514 D8: the `create_google_sheets_data_source` handler, driven through the REAL `HelioApi` over an injected fake `fetch`, so the
 * request shapes, the allow-listed mapping and the no-secret property are all exercised, not a hand-written fake API.
 * Imports the narrow handler module (not `write.ts`), as `connectorHandlers.test.ts` does.
 */

import { HelioApi } from "../helioApi.js";
import { HelioHttpClient, type HelioRequestInit } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import {
  GOOGLE_SHEETS_SOURCE_DESCRIPTION,
  createGoogleSheetsSourceHandler,
  registerGoogleSheetsSourceTool,
  googleSheetsSourceSchema,
} from "./googleSheetsSource.js";

const config: HelioConfig = { baseUrl: "https://helio.test", pat: "pat-abc" } as HelioConfig;
const SENTINEL = "ya29.PLANTED-SENTINEL-TOKEN-do-not-echo";

function reply(status: number, body: unknown) {
  return {
    status,
    statusText: String(status),
    ok: status >= 200 && status < 300,
    headers: { get: () => null },
    json: async () => body,
    text: async () => (body === undefined ? "" : JSON.stringify(body)),
  } as unknown as Response;
}

interface Call {
  method: string;
  path: string;
  body: unknown;
}
type Route = (call: Call) => Response | undefined;

function harness(routes: Route[]) {
  const calls: Call[] = [];
  const fetchImpl = (url: string, init: HelioRequestInit) => {
    const call: Call = {
      method: init.method ?? "GET",
      path: new URL(url).pathname,
      body: init.body ? JSON.parse(init.body as string) : undefined,
    };
    calls.push(call);
    for (const route of routes) {
      const hit = route(call);
      if (hit) return Promise.resolve(hit);
    }
    return Promise.resolve(reply(404, { message: `no route for ${call.method} ${call.path}` }));
  };
  const api = new HelioApi(new HelioHttpClient(config, { fetchImpl }));
  return { api, calls };
}

const on =
  (method: string, path: string, make: (c: Call) => Response): Route =>
  (c) =>
    c.method === method && c.path === path ? make(c) : undefined;

const sheetsConnector = (id: string, createdAt: string, extra: Record<string, unknown> = {}) => ({
  id,
  name: `Google Sheets ${id}`,
  kind: "rest_api",
  baseUrl: "https://sheets.googleapis.com/v4",
  pending: false,
  createdAt,
  config: { authType: "oauth2", oauthProvider: "google_sheets", brand: "google_sheets" },
  ...extra,
});

const SOURCE = { id: "src-1", name: "Budget", type: "rest_api" };
const okSource = on("POST", "/api/sources", () =>
  reply(201, { source: SOURCE, inferredSchema: { fields: [{ name: "a" }] } }),
);
const input = { name: "Budget", spreadsheetId: "abc_123-X", tab: "Sheet1", range: "A1:D20" };

const textOf = (r: { content: Array<{ type: string; text?: string }> }) =>
  r.content.find((c) => c.type === "text")?.text ?? "";
const parsed = (r: { content: Array<{ type: string; text?: string }> }) =>
  JSON.parse(textOf(r)) as Record<string, unknown>;

describe("create_google_sheets_data_source: connector create vs reuse", () => {
  it("creates the Sheets connector (no credential) when none exists, then the source with parameters", async () => {
    const { api, calls } = harness([
      on("GET", "/api/connectors", () => reply(200, { items: [] })),
      on("POST", "/api/connectors", () => reply(201, sheetsConnector("c-new", "2026-12-01"))),
      okSource,
    ]);
    const result = await createGoogleSheetsSourceHandler(api, input);
    expect(result.isError).toBeFalsy();
    const connectorPost = calls.find((c) => c.method === "POST" && c.path === "/api/connectors");
    expect(connectorPost?.body).toEqual({
      name: "Google Sheets",
      kind: "rest_api",
      baseUrl: "https://sheets.googleapis.com/v4",
      config: { authType: "oauth2", oauthProvider: "google_sheets", brand: "google_sheets" },
      credential: "",
    });
    const sourcePost = calls.find((c) => c.method === "POST" && c.path === "/api/sources");
    expect(sourcePost?.body).toEqual({
      name: "Budget",
      type: "rest_api",
      config: {
        connectorId: "c-new",
        parameters: { spreadsheetId: "abc_123-X", tab: "Sheet1", range: "A1:D20" },
      },
    });
  });

  it("reuses an existing Sheets connector: a second call creates no second connector", async () => {
    const { api, calls } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      okSource,
    ]);
    await createGoogleSheetsSourceHandler(api, input);
    await createGoogleSheetsSourceHandler(api, input);
    expect(calls.filter((c) => c.method === "POST" && c.path === "/api/connectors")).toHaveLength(
      0,
    );
    const sources = calls.filter((c) => c.method === "POST" && c.path === "/api/sources");
    expect(sources).toHaveLength(2);
    expect((sources[1]?.body as { config: { connectorId: string } }).config.connectorId).toBe(
      "c-1",
    );
  });

  it("matches by authType + oauthProvider (a pre-brand connector too), oldest first, ignoring pending and unrelated connectors", async () => {
    const items = [
      sheetsConnector("c-newer", "2026-12-05"),
      {
        ...sheetsConnector("c-old-prebrand", "2026-11-01"),
        config: { authType: "oauth2", oauthProvider: "google_sheets" },
      },
      sheetsConnector("c-pending", "2026-10-01", { pending: true }),
      {
        ...sheetsConnector("c-other", "2026-09-01"),
        config: { authType: "oauth2", oauthProvider: "github" },
      },
      { ...sheetsConnector("c-bearer", "2026-08-01"), config: { authType: "bearer" } },
    ];
    const { api, calls } = harness([
      on("GET", "/api/connectors", () => reply(200, { items })),
      okSource,
    ]);
    await createGoogleSheetsSourceHandler(api, input);
    const post = calls.find((c) => c.path === "/api/sources");
    expect((post?.body as { config: { connectorId: string } }).config.connectorId).toBe(
      "c-old-prebrand",
    );
  });
});

describe("create_google_sheets_data_source: input and result", () => {
  it("takes the id out of a Sheets URL", async () => {
    const { api, calls } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      okSource,
    ]);
    await createGoogleSheetsSourceHandler(api, {
      ...input,
      spreadsheetId: "https://docs.google.com/spreadsheets/d/URL_id-9/edit#gid=0",
    });
    const post = calls.find((c) => c.path === "/api/sources");
    expect(
      (post?.body as { config: { parameters: { spreadsheetId: string } } }).config.parameters
        .spreadsheetId,
    ).toBe("URL_id-9");
  });

  it("refuses an input that is neither an id nor a Sheets link, before any HTTP call", async () => {
    const { api, calls } = harness([]);
    const result = await createGoogleSheetsSourceHandler(api, {
      ...input,
      spreadsheetId: "not a sheet!",
    });
    expect(result.isError).toBe(true);
    expect(textOf(result)).toMatch(/spreadsheetId/);
    expect(calls).toHaveLength(0);
  });

  it("returns the backend envelope: source, inferredSchema, fetchError null", async () => {
    const { api } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      okSource,
    ]);
    const body = parsed(await createGoogleSheetsSourceHandler(api, input));
    expect(body.source).toMatchObject({ id: "src-1" });
    expect(body.inferredSchema).toMatchObject({ fields: [{ name: "a" }] });
    expect(body.fetchError).toBeNull();
    expect(body).not.toHaveProperty("note");
  });

  it("with a fetchError and no grant (status route: connected false) adds the web-app grant note and keeps the envelope", async () => {
    const FETCH_ERROR =
      "Google Sheets is not connected. The source's owner can connect Google Sheets on the source's page, under Sources";
    const { api, calls } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      on("POST", "/api/sources", () => reply(201, { source: SOURCE, fetchError: FETCH_ERROR })),
      on("GET", "/api/google-sheets/oauth", () => reply(200, { connected: false })),
    ]);
    const body = parsed(await createGoogleSheetsSourceHandler(api, input));
    expect(body.fetchError).toBe(FETCH_ERROR);
    expect(String(body.note)).toMatch(/Helio web app/);
    expect(calls.some((c) => c.method === "GET" && c.path === "/api/google-sheets/oauth")).toBe(
      true,
    );
    expect(calls.some((c) => c.path === "/api/google-sheets/oauth/start")).toBe(false);
  });

  it("never parses the fetchError text: a connected grant gets no note even when the text says 'not connected'", async () => {
    const { api } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      on("POST", "/api/sources", () =>
        reply(201, {
          source: SOURCE,
          fetchError: "Google Sheets is not connected",
        }),
      ),
      on("GET", "/api/google-sheets/oauth", () => reply(200, { connected: true })),
    ]);
    const body = parsed(await createGoogleSheetsSourceHandler(api, input));
    expect(body).not.toHaveProperty("note");
  });

  it("reads the grant status only when there is a fetchError", async () => {
    const { api, calls } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      okSource,
    ]);
    await createGoogleSheetsSourceHandler(api, input);
    expect(calls.some((c) => c.path === "/api/google-sheets/oauth")).toBe(false);
  });

  it("a failing status read never fails the tool: the envelope is still returned, with no note", async () => {
    const { api } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      on("POST", "/api/sources", () => reply(201, { source: SOURCE, fetchError: "read failed" })),
      on("GET", "/api/google-sheets/oauth", () => reply(500, { message: "boom" })),
    ]);
    const result = await createGoogleSheetsSourceHandler(api, input);
    expect(result.isError).toBeFalsy();
    expect(parsed(result).fetchError).toBe("read failed");
    expect(parsed(result)).not.toHaveProperty("note");
  });
});

describe("create_google_sheets_data_source: no secret reaches the result or a request", () => {
  it("never returns a planted token, nor any credential/token key", async () => {
    const { api, calls } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, {
          items: [
            sheetsConnector("c-1", "2026-12-01", {
              credentialId: SENTINEL,
              ownerId: SENTINEL,
              config: {
                authType: "oauth2",
                oauthProvider: "google_sheets",
                defaultHeaders: { Authorization: `Bearer ${SENTINEL}` },
                accessToken: SENTINEL,
              },
            }),
          ],
        }),
      ),
      on("POST", "/api/sources", () =>
        reply(201, {
          // The source and its fetchError pass through as the backend sent them (the backend redacts upstream error text, and its
          // source response holds no token); the sentinels below sit in the places THIS tool reads and could echo.
          source: SOURCE,
          fetchError: "read failed",
        }),
      ),
      on("GET", "/api/google-sheets/oauth", () =>
        reply(200, {
          connected: false,
          accessToken: SENTINEL,
          refreshToken: SENTINEL,
          token: SENTINEL,
        }),
      ),
    ]);
    const result = await createGoogleSheetsSourceHandler(api, input);
    const text = textOf(result);
    expect(text).not.toContain(SENTINEL);
    for (const key of ["credential", "token", "accessToken", "refreshToken", "credentialId"]) {
      expect(text).not.toContain(`"${key}"`);
    }
    // And nothing the tool SENT carries a secret: the only credential-shaped field is the literal empty one when it creates.
    expect(JSON.stringify(calls.map((c) => c.body))).not.toContain(SENTINEL);
  });

  it("does not echo a grant-status error body", async () => {
    const { api } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      on("POST", "/api/sources", () => reply(201, { source: SOURCE, fetchError: "read failed" })),
      on("GET", "/api/google-sheets/oauth", () =>
        reply(500, { message: `upstream said ${SENTINEL}` }),
      ),
    ]);
    expect(textOf(await createGoogleSheetsSourceHandler(api, input))).not.toContain(SENTINEL);
  });
});

describe("create_google_sheets_data_source: schema and description", () => {
  it("takes exactly the ticket's inputs", () => {
    expect(Object.keys(googleSheetsSourceSchema).sort()).toEqual([
      "name",
      "range",
      "spreadsheetId",
      "tab",
    ]);
  });

  it("describes the inputs, the reuse, the grant and that no credential is accepted, within the harness cap", () => {
    const d = GOOGLE_SHEETS_SOURCE_DESCRIPTION;
    expect(d.length).toBeGreaterThan(200);
    expect(d.length).toBeLessThanOrEqual(4096);
    for (const needle of [
      "spreadsheetId",
      "tab",
      "range",
      "Google Sheets",
      "web app",
      "fetchError",
      "no credential",
    ]) {
      expect(d).toContain(needle);
    }
    expect(d).toMatch(/URL/);
    expect(d).toMatch(/reuse/i);
  });
});

describe("create_google_sheets_data_source: registration", () => {
  it("registers under the ticket's name with the description and exactly the four inputs, and its handler runs the flow", async () => {
    const { api, calls } = harness([
      on("GET", "/api/connectors", () =>
        reply(200, { items: [sheetsConnector("c-1", "2026-12-01")] }),
      ),
      okSource,
    ]);
    const registered: Array<{
      name: string;
      def: { description: string; inputSchema: Record<string, unknown> };
      handler: (args: typeof input) => Promise<{ isError?: boolean }>;
    }> = [];
    registerGoogleSheetsSourceTool(
      {
        registerTool: (name: string, def: never, handler: never) =>
          registered.push({ name, def, handler }),
      } as never,
      api,
    );
    expect(registered.map((r) => r.name)).toEqual(["create_google_sheets_data_source"]);
    const tool = registered[0]!;
    expect(tool.def.description).toBe(GOOGLE_SHEETS_SOURCE_DESCRIPTION);
    expect(Object.keys(tool.def.inputSchema).sort()).toEqual([
      "name",
      "range",
      "spreadsheetId",
      "tab",
    ]);
    const result = await tool.handler(input);
    expect(result.isError).toBeFalsy();
    expect(calls.some((c) => c.method === "POST" && c.path === "/api/sources")).toBe(true);
  });
});
