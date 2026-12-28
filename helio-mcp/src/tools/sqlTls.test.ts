/**
 * HEL-1864 — the helio-mcp half of SQL TLS verification: `tlsMode` on `create_sql_data_source`, `update_data_source` and `create_pipeline`'s inline
 * SQL root (forwarded, never dropped), and `tlsWarning` on exactly the surfaces the spec names: those three results and the FULL
 * `list_data_sources` item; the lean listing stays `{id, name, type, tag}`. The forwarding cases read the body a real `node:http` server received.
 */

import * as fs from "node:fs";
import * as http from "node:http";
import type { AddressInfo } from "node:net";
import * as path from "node:path";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import { TLS_WARNING } from "../tlsWarning.js";
import { makeFakeApi, summary } from "../testing/pipelinesHandlersFakes.js";
import { addPipelineRootHandler, createPipelineHandler } from "./pipelinesHandlers.js";
import {
  buildUpdateDataSourceBody,
  UPDATE_DATA_SOURCE_DESCRIPTION,
  updateDataSourceConfigSchema,
  updateDataSourceHandler,
} from "./updateDataSource.js";
import { registerListDataSources } from "./readLists.js";
import { registerWritePipelineStepTools } from "./writePipelineSteps.js";

const sqlSource = (tlsMode?: "verify" | "insecure") => ({
  id: "src-1",
  name: "Warehouse",
  type: "sql",
  createdAt: "",
  updatedAt: "",
  inferredSchema: [],
  config: {
    dialect: "postgresql",
    host: "h",
    port: 5432,
    database: "d",
    user: "u",
    password: "***",
    query: "SELECT 1",
    tlsMode,
  },
});

const sqlArgs = {
  name: "Warehouse",
  dialect: "postgresql",
  host: "db.example.com",
  port: 5432,
  database: "d",
  user: "u",
  password: "p",
  query: "SELECT 1",
};

function handlersOf(
  register: (server: never, api: HelioApi) => void,
  api: HelioApi,
): Record<string, (args: unknown) => Promise<{ content: { text: string }[] }>> {
  const handlers: Record<string, (args: unknown) => Promise<{ content: { text: string }[] }>> = {};
  register(
    {
      registerTool: (
        name: string,
        _def: unknown,
        handler: (args: unknown) => Promise<{ content: { text: string }[] }>,
      ) => {
        handlers[name] = handler;
      },
    } as never,
    api,
  );
  return handlers;
}

const bodyOf = (r: { content: { text: string }[] }) =>
  JSON.parse(r.content[0]!.text) as Record<string, unknown>;

async function startHarness(source: unknown) {
  const bodies: unknown[] = [];
  const server = http.createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => {
      const raw = Buffer.concat(chunks).toString("utf8");
      bodies.push(raw.length > 0 ? JSON.parse(raw) : undefined);
      res.writeHead(201, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ source }));
    });
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address() as AddressInfo;
  const config: HelioConfig = { baseUrl: `http://127.0.0.1:${port}`, pat: "helio_pat_test" };
  return {
    api: new HelioApi(new HelioHttpClient(config)),
    bodies,
    close: () =>
      new Promise<void>((resolve, reject) => server.close((e) => (e ? reject(e) : resolve()))),
  };
}

describe("the warning text", () => {
  it("is the seam fixture's sentence, the one the web client pins too", () => {
    const fixture = JSON.parse(
      fs.readFileSync(
        path.resolve(__dirname, "../../../shared-test-fixtures/sql-tls/warning.json"),
        "utf8",
      ),
    ) as { warning: string };
    expect(TLS_WARNING).toBe(fixture.warning);
  });
});

describe("create_sql_data_source", () => {
  let harness: Awaited<ReturnType<typeof startHarness>>;
  afterEach(async () => {
    await harness?.close();
  });

  it("forwards tlsMode in the POST body and carries tlsWarning when the created source is insecure", async () => {
    harness = await startHarness(sqlSource("insecure"));
    const out = bodyOf(
      await handlersOf(registerWritePipelineStepTools, harness.api)["create_sql_data_source"]!({
        ...sqlArgs,
        tlsMode: "insecure",
      }),
    );
    expect((harness.bodies[0] as { config: Record<string, unknown> }).config.tlsMode).toBe(
      "insecure",
    );
    expect(out.tlsWarning).toBe(TLS_WARNING);
  });

  it("carries no tlsWarning for a verify source, and sends no tlsMode when the caller names none", async () => {
    harness = await startHarness(sqlSource("verify"));
    const out = bodyOf(
      await handlersOf(registerWritePipelineStepTools, harness.api)["create_sql_data_source"]!(
        sqlArgs,
      ),
    );
    expect(
      (harness.bodies[0] as { config: Record<string, unknown> }).config.tlsMode,
    ).toBeUndefined();
    expect(out).not.toHaveProperty("tlsWarning");
  });
});

describe("update_data_source", () => {
  it("accepts tlsMode (verify, insecure, null) and refuses any other value, naming it", () => {
    for (const v of ["verify", "insecure", null])
      expect(updateDataSourceConfigSchema.safeParse({ tlsMode: v }).success).toBe(true);
    expect(() => buildUpdateDataSourceBody({ config: { tlsMode: "off" } })).toThrow(/tlsMode/);
  });

  it("no longer calls tlsMode create-only, and still refuses the other connection fields", () => {
    expect(UPDATE_DATA_SOURCE_DESCRIPTION).toContain("`tlsMode`");
    expect(() => buildUpdateDataSourceBody({ config: { host: "x" } })).toThrow(/not editable/);
  });

  it("says turning verification off is done in the app, not through this tool", () => {
    expect(UPDATE_DATA_SOURCE_DESCRIPTION).toContain('"verify" to "insecure" is refused (403)');
    expect(UPDATE_DATA_SOURCE_DESCRIPTION).toContain("in the app");
  });

  it("carries tlsWarning on its result when the updated source is insecure", async () => {
    const api = makeFakeApi({
      updateDataSource: async () => ({ source: sqlSource("insecure"), inferredSchema: null }),
    });
    const res = (await updateDataSourceHandler(api, {
      dataSourceId: "src-1",
      config: { rowCap: 2000 },
    })) as { content: { text: string }[] };
    expect(bodyOf(res).tlsWarning).toBe(TLS_WARNING);
    const verify = makeFakeApi({
      updateDataSource: async () => ({ source: sqlSource("verify"), inferredSchema: null }),
    });
    const res2 = (await updateDataSourceHandler(verify, {
      dataSourceId: "src-1",
      config: { tlsMode: "verify" },
    })) as { content: { text: string }[] };
    expect(bodyOf(res2)).not.toHaveProperty("tlsWarning");
  });
});

describe("create_pipeline inline SQL root", () => {
  it("forwards tlsMode to createSqlDataSource and names the insecure root in tlsWarning", async () => {
    let sent: unknown;
    const api = makeFakeApi({
      createSqlDataSource: async (input: unknown) => {
        sent = input;
        return { source: sqlSource("insecure") };
      },
    });
    const result = await createPipelineHandler(api, {
      name: "P",
      roots: [{ type: "sql", name: "Warehouse", config: { ...sqlArgs, tlsMode: "insecure" } }],
    });
    expect(sent).toMatchObject({ tlsMode: "insecure" });
    expect(result.tlsWarning).toBe(`Source "Warehouse": ${TLS_WARNING}`);
  });

  it("carries no tlsWarning when the inline root is verify", async () => {
    const api = makeFakeApi({ createSqlDataSource: async () => ({ source: sqlSource("verify") }) });
    const result = await createPipelineHandler(api, {
      name: "P",
      roots: [{ type: "sql", name: "W", config: sqlArgs }],
    });
    expect(result).toEqual(summary);
  });
});

describe("add_root inline SQL root", () => {
  const root = { id: "root-2", dataSourceId: "src-1", dataSourceName: "Warehouse" };

  it("forwards tlsMode and carries tlsWarning for an insecure inline root", async () => {
    let sent: unknown;
    const api = makeFakeApi({
      createSqlDataSource: async (input: unknown) => {
        sent = input;
        return { source: sqlSource("insecure") };
      },
      addPipelineRoot: async () => root,
    });
    const result = await addPipelineRootHandler(api, {
      pipelineId: "pipeline-1",
      source: { type: "sql", name: "Warehouse", config: { ...sqlArgs, tlsMode: "insecure" } },
    });
    expect(sent).toMatchObject({ tlsMode: "insecure" });
    expect(result.tlsWarning).toBe(`Source "Warehouse": ${TLS_WARNING}`);
  });

  it("carries no tlsWarning for a verify inline root", async () => {
    const api = makeFakeApi({
      createSqlDataSource: async () => ({ source: sqlSource("verify") }),
      addPipelineRoot: async () => root,
    });
    const result = await addPipelineRootHandler(api, {
      pipelineId: "pipeline-1",
      source: { type: "sql", name: "Warehouse", config: sqlArgs },
    });
    expect(result).toEqual(root);
  });
});

describe("list_data_sources", () => {
  const api = makeFakeApi({
    listDataSources: async () => ({
      items: [sqlSource("insecure"), sqlSource("verify"), { ...sqlSource(), id: "src-3" }],
      total: 3,
    }),
  });

  it("the full listing carries tlsWarning for the insecure SQL source only", async () => {
    const out = bodyOf(await handlersOf(registerListDataSources, api)["list_data_sources"]!({}));
    const items = out.items as Array<Record<string, unknown>>;
    expect(items.map((i) => i.tlsWarning)).toEqual([TLS_WARNING, undefined, undefined]);
  });

  it("the lean listing stays {id, name, type, tag}", async () => {
    const out = bodyOf(
      await handlersOf(registerListDataSources, api)["list_data_sources"]!({ lean: true }),
    );
    const items = out.items as Array<Record<string, unknown>>;
    expect(Object.keys(items[0]!).sort()).toEqual(["id", "name", "type"]);
  });
});
