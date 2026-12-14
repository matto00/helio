// HEL-2041 D2 -- one plain sentence per tool step; never a raw id, never SQL connection details.
import { createNameIndex } from "../../shared/resourceNames";
import { describeToolStep, webSearchStepResult } from "./toolStepSentence";

const ok = (value: unknown) => ({ content: JSON.stringify(value), isError: false });
const none = createNameIndex([]);

describe("describeToolStep", () => {
  it("find: searched for the query and counted the matches", () => {
    const step = describeToolStep(
      { name: "find", input: { query: "revenue", resourceTypes: ["dashboard", "pipeline"] } },
      ok([
        { id: "d1", resourceType: "dashboard", name: "A", description: "" },
        { id: "d2", resourceType: "dashboard", name: "B", description: "" },
        { id: "p1", resourceType: "pipeline", name: "C", description: "" },
      ]),
      none,
    );
    expect(step.status).toBe("done");
    expect(step.sentence).toBe(
      'Searched dashboards and pipelines for "revenue" and found 3 matches',
    );
  });

  it("find: no matches and a single match", () => {
    expect(describeToolStep({ name: "find", input: { query: "zz" } }, ok([]), none).sentence).toBe(
      'Searched for "zz" and found no matches',
    );
    expect(
      describeToolStep(
        { name: "find", input: { query: "zz" } },
        ok([{ id: "x", resourceType: "dashboard", name: "A", description: "" }]),
        none,
      ).sentence,
    ).toBe('Searched for "zz" and found 1 match');
  });

  it("get_resource: names the object when the index knows it, else says what kind", () => {
    const index = createNameIndex([{ id: "d1", kind: "dashboard", name: "Sales overview" }]);
    expect(
      describeToolStep(
        { name: "get_resource", input: { id: "d1", type: "dashboard" } },
        ok({}),
        index,
      ).sentence,
    ).toBe("Looked up the Sales overview dashboard");
    const unnamed = describeToolStep(
      { name: "get_resource", input: { id: "dt_a1b2c3", type: "dataType" } },
      ok({}),
      none,
    );
    expect(unnamed.sentence).toBe("Looked up an Output");
    expect(unnamed.sentence).not.toContain("a1b2c3");
  });

  it("test_connection: REST by connector name, REST without one, SQL without host, user or database", () => {
    const index = createNameIndex([{ id: "c1", kind: "connector", name: "Weather" }]);
    expect(
      describeToolStep(
        { name: "test_connection", input: { type: "rest_api", config: { connectorId: "c1" } } },
        ok({ ok: true }),
        index,
      ).sentence,
    ).toBe("Tested the connection to the Weather connector: it works");
    expect(
      describeToolStep(
        { name: "test_connection", input: { type: "rest_api", config: { connectorId: "zz" } } },
        ok({ ok: false, error: "boom" }),
        none,
      ).sentence,
    ).toBe("Tested a REST API connection: it failed");
    const sql = describeToolStep(
      {
        name: "test_connection",
        input: {
          type: "sql",
          config: {
            host: "db.internal.example",
            user: "admin",
            database: "prod",
            password: "hunter2",
          },
        },
      },
      ok({ ok: true, instruction: "ask the user" }),
      none,
    );
    expect(sql.sentence).toBe("Tested a SQL database connection: it works");
    for (const secret of ["db.internal.example", "admin", "prod", "hunter2"]) {
      expect(sql.sentence).not.toContain(secret);
    }
  });

  it("test_connection: an unparseable result gives no outcome clause", () => {
    expect(
      describeToolStep(
        { name: "test_connection", input: { type: "sql", config: {} } },
        { content: "<<not json>>", isError: false },
        none,
      ).sentence,
    ).toBe("Tested a SQL database connection");
  });

  it("propose_dashboard, propose_pipeline, propose_combined", () => {
    expect(
      describeToolStep(
        { name: "propose_dashboard", input: {} },
        ok({ dashboardName: "Orders overview", panels: [{}, {}, {}, {}] }),
        none,
      ).sentence,
    ).toBe("Drafted a proposal for the Orders overview dashboard with 4 panels");
    expect(
      describeToolStep(
        { name: "propose_pipeline", input: {} },
        ok({ steps: [{}, {}, {}], outputs: [{}, {}] }),
        none,
      ).sentence,
    ).toBe("Drafted a pipeline proposal with 3 steps and 2 Outputs");
    expect(
      describeToolStep(
        { name: "propose_combined", input: {} },
        ok({
          pipeline: { pipelineName: "P" },
          dashboard: { dashboardName: "X", panels: [{}, {}] },
        }),
        none,
      ).sentence,
    ).toBe("Drafted a proposal for a pipeline and the X dashboard with 2 panels");
  });

  it("propose_patch_set: names targets by lookup, else counts by kind", () => {
    const index = createNameIndex([
      { id: "d1", kind: "dashboard", name: "Sales overview" },
      { id: "pl1", kind: "pipeline", name: "Orders" },
    ]);
    const named = describeToolStep(
      {
        name: "propose_patch_set",
        input: {
          edits: [
            { target: { kind: "dashboard", id: "d1" } },
            { target: { kind: "dashboard", id: "d1" } },
            { target: { kind: "pipeline", id: "pl1" } },
          ],
        },
      },
      ok({ edits: [{}, {}, {}], proposalId: "pp1" }),
      index,
    );
    expect(named.sentence).toBe(
      "Drafted 3 edits to the Sales overview dashboard and the Orders pipeline",
    );
    const counted = describeToolStep(
      {
        name: "propose_patch_set",
        input: {
          edits: [
            { target: { kind: "panel", id: "p1" } },
            { target: { kind: "panel", id: "p2" } },
            { target: { kind: "output", id: "o1" } },
          ],
        },
      },
      ok({ edits: [{}, {}, {}], proposalId: "pp1" }),
      none,
    );
    expect(counted.sentence).toBe("Drafted 3 edits to 2 panels and an Output");
  });

  it("web_search: searched, and couldn't search when the result is an error object", () => {
    const done = describeToolStep(
      { name: "web_search", input: { query: "weather in Oslo" } },
      webSearchStepResult({
        blockType: "web_search_tool_result",
        toolUseId: "w",
        result: [{ url: "u" }],
      }),
      none,
    );
    expect(done).toEqual({ sentence: 'Searched the web for "weather in Oslo"', status: "done" });
    const failed = describeToolStep(
      { name: "web_search", input: { query: "weather in Oslo" } },
      webSearchStepResult({
        blockType: "web_search_tool_result",
        toolUseId: "w",
        result: { type: "web_search_tool_result_error", error_code: "unavailable" },
      }),
      none,
    );
    expect(failed).toEqual({
      sentence: 'Couldn\'t search the web for "weather in Oslo"',
      status: "failed",
    });
  });

  it("does not repeat the kind noun when a name already ends with it", () => {
    const index = createNameIndex([{ id: "pl1", kind: "pipeline", name: "Orders pipeline" }]);
    expect(
      describeToolStep(
        { name: "get_resource", input: { id: "pl1", type: "pipeline" } },
        ok({}),
        index,
      ).sentence,
    ).toBe("Looked up the Orders pipeline");
    expect(
      describeToolStep(
        { name: "propose_pipeline", input: {} },
        ok({ pipelineName: "Orders pipeline", steps: [{}], outputs: [{}] }),
        none,
      ).sentence,
    ).toBe("Drafted a proposal for the Orders pipeline with 1 step and 1 Output");
    expect(
      describeToolStep(
        { name: "propose_dashboard", input: {} },
        ok({ dashboardName: "Sales dashboard", panels: [{}] }),
        none,
      ).sentence,
    ).toBe("Drafted a proposal for the Sales dashboard with 1 panel");
  });

  it("drops a trailing 'tool' from an unknown tool name", () => {
    expect(describeToolStep({ name: "some_future_tool", input: {} }, ok({}), none).sentence).toBe(
      "Used the some future tool",
    );
    expect(describeToolStep({ name: "tool", input: {} }, ok({}), none).sentence).toBe(
      "Used a tool",
    );
  });

  it("an unknown tool is humanised", () => {
    expect(describeToolStep({ name: "send_fax_now", input: {} }, ok({}), none).sentence).toBe(
      "Used the send fax now tool",
    );
  });

  it("failed and cut-short steps", () => {
    const failed = describeToolStep(
      { name: "get_resource", input: { id: "dt_a1b2c3", type: "dataType" } },
      { content: "Resource not found", isError: true },
      none,
    );
    expect(failed.status).toBe("failed");
    expect(failed.sentence).toBe("Couldn't look up an Output");
    const cut = describeToolStep({ name: "find", input: { query: "revenue" } }, null, none);
    expect(cut.status).toBe("cutShort");
    expect(cut.sentence).toBe('Started to search for "revenue"');
  });

  it("scrubs an id embedded in a query, token by token, and truncates long queries", () => {
    const step = describeToolStep(
      { name: "find", input: { query: "orders dt_a1b2c3" } },
      ok([]),
      none,
    );
    expect(step.sentence).not.toContain("a1b2c3");
    expect(step.sentence).toContain("orders");
    const long = describeToolStep(
      { name: "find", input: { query: "word ".repeat(40) } },
      ok([]),
      none,
    );
    expect(long.sentence.length).toBeLessThan(130);
    expect(long.sentence).toContain("…");
  });

  it("never prints a fixture id for any tool", () => {
    const id = "3f2b8c1e-9d4a-4e7b-8a21-5c6d7e8f9a0b";
    const cases = [
      { name: "get_resource", input: { id, type: "dashboard" } },
      { name: "propose_patch_set", input: { edits: [{ target: { kind: "panel", id } }] } },
      { name: "find", input: { query: id } },
    ];
    for (const toolUse of cases) {
      expect(describeToolStep(toolUse, ok({ edits: [{}] }), none).sentence).not.toContain(
        "3f2b8c1e",
      );
    }
  });
});
