// HEL-2041 D1 -- the shared formatter core. Pure data in, strings out: every export is exercised without React or Redux.
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

import {
  createNameIndex,
  entriesFromPatchSet,
  entriesFromProposal,
  entriesFromToolResult,
  fieldLabel,
  formatScalar,
  isNoiseField,
  kindFromWire,
  kindNoun,
  looksLikeId,
  mergeNameIndexes,
  redactSecrets,
  resourceLabel,
  scrubIdTokens,
  typePhrase,
} from "./index";

const UUID = "3f2b8c1e-9d4a-4e7b-8a21-5c6d7e8f9a0b";

describe("kinds", () => {
  it("maps wire kinds, including dataType and the patch-set target kinds, to one kind set", () => {
    expect(kindFromWire("dashboard")).toBe("dashboard");
    expect(kindFromWire("pipeline")).toBe("pipeline");
    expect(kindFromWire("dataType")).toBe("output");
    expect(kindFromWire("output")).toBe("output");
    expect(kindFromWire("dataSource")).toBe("dataSource");
    expect(kindFromWire("panel")).toBe("panel");
    expect(kindFromWire("pipelineStep")).toBe("pipelineStep");
    expect(kindFromWire("connector")).toBe("connector");
    expect(kindFromWire("nonsense")).toBeUndefined();
  });

  it("names a kind and gives its type phrase", () => {
    expect(kindNoun("dashboard")).toBe("dashboard");
    expect(kindNoun("output")).toBe("Output");
    expect(kindNoun("dataSource")).toBe("data source");
    expect(typePhrase("dashboard")).toBe("a dashboard");
    expect(typePhrase("output")).toBe("an Output");
    expect(typePhrase("dataSource")).toBe("a data source");
  });
});

describe("NameIndex", () => {
  it("looks an id up by id alone and lists its ids", () => {
    const index = createNameIndex([
      { id: "d1", kind: "dashboard", name: "Sales overview" },
      { id: "s1", kind: "pipelineStep" },
    ]);
    expect(index.get("d1")).toEqual({ kind: "dashboard", name: "Sales overview" });
    expect(index.get("s1")).toEqual({ kind: "pipelineStep", name: undefined });
    expect(index.get("zzz")).toBeUndefined();
    expect([...index.ids()].sort()).toEqual(["d1", "s1"]);
  });

  it("keeps the first non-empty name and lets a later entry add a name to a kind-only entry", () => {
    const index = createNameIndex([
      { id: "a", kind: "output" },
      { id: "a", kind: "output", name: "Revenue" },
      { id: "a", kind: "output", name: "Other" },
      { id: "b", kind: "output", name: "" },
    ]);
    expect(index.get("a")?.name).toBe("Revenue");
    expect(index.get("b")?.name).toBeUndefined();
  });

  it("merges indexes with the primary winning and fallbacks filling in", () => {
    const primary = createNameIndex([{ id: "x", kind: "dashboard", name: "Primary" }]);
    const fallback = createNameIndex([
      { id: "x", kind: "dashboard", name: "Fallback" },
      { id: "y", kind: "pipeline", name: "Only in fallback" },
    ]);
    const merged = mergeNameIndexes(primary, fallback);
    expect(merged.get("x")?.name).toBe("Primary");
    expect(merged.get("y")?.name).toBe("Only in fallback");
    expect([...merged.ids()].sort()).toEqual(["x", "y"]);
  });
});

describe("resourceLabel", () => {
  const index = createNameIndex([{ id: "d1", kind: "dashboard", name: "Sales overview" }]);

  it("labels a named object as the name and kind", () => {
    expect(resourceLabel({ kind: "dashboard", id: "d1" }, index)).toBe(
      "the Sales overview dashboard",
    );
  });

  it("does not repeat the kind noun when the name already ends with it", () => {
    const named = createNameIndex([
      { id: "p1", kind: "pipeline", name: "Orders pipeline" },
      { id: "d2", kind: "dashboard", name: "Sales Dashboard" },
      { id: "o3", kind: "output", name: "Weekly Output" },
      { id: "p4", kind: "pipeline", name: "Pipelines of doom" },
    ]);
    expect(resourceLabel({ kind: "pipeline", id: "p1" }, named)).toBe("the Orders pipeline");
    expect(resourceLabel({ kind: "dashboard", id: "d2" }, named)).toBe("the Sales Dashboard");
    expect(resourceLabel({ kind: "output", id: "o3" }, named)).toBe("the Weekly Output");
    // Only a whole trailing word counts.
    expect(resourceLabel({ kind: "pipeline", id: "p4" }, named)).toBe(
      "the Pipelines of doom pipeline",
    );
  });

  it("falls back to the type phrase and never returns the id", () => {
    const label = resourceLabel({ kind: "output", id: "dt_a1b2c3" }, index);
    expect(label).toBe("an Output");
    expect(label).not.toContain("a1b2c3");
  });
});

describe("fields", () => {
  it("labels keys in plain words", () => {
    expect(fieldLabel("createdAt")).toBe("Created at");
    expect(fieldLabel("outputId")).toBe("Output");
    expect(fieldLabel("dashboardName")).toBe("Dashboard name");
  });

  it("flags noise fields", () => {
    for (const key of [
      "id",
      "outputId",
      "createdAt",
      "updatedAt",
      "lastUpdated",
      "ownerId",
      "meta",
    ]) {
      expect(isNoiseField(key)).toBe(true);
    }
    expect(isNoiseField("name")).toBe(false);
    expect(isNoiseField("title")).toBe(false);
  });

  it("formats scalars as short plain text, never JSON for objects", () => {
    expect(formatScalar("abc")).toBe("abc");
    expect(formatScalar(3)).toBe("3");
    expect(formatScalar(true)).toBe("yes");
    expect(formatScalar(false)).toBe("no");
    expect(formatScalar(null)).toBe("none");
    expect(formatScalar([1, 2, 3])).toBe("3 items");
    expect(formatScalar([1])).toBe("1 item");
    expect(formatScalar({ a: 1 })).toBe("an object");
  });
});

describe("looksLikeId", () => {
  it("recognises a UUID, a prefixed id and a long token with a digit", () => {
    expect(looksLikeId(UUID)).toBe(true);
    expect(looksLikeId("dt_a1b2c3")).toBe(true);
    expect(looksLikeId("abcdefghij0123456789xy")).toBe(true);
  });

  it("does not treat a long ordinary word or a short word as an id", () => {
    expect(looksLikeId("internationalization")).toBe(false);
    expect(looksLikeId("revenue")).toBe(false);
    expect(looksLikeId("Sales overview")).toBe(false);
  });
});

describe("scrubIdTokens", () => {
  it("scrubs an id embedded in a longer string token by token", () => {
    const out = scrubIdTokens("orders dt_a1b2c3 last week", createNameIndex([]));
    expect(out).toBe("orders last week");
    expect(out).not.toContain("a1b2c3");
  });

  it("names a known id instead of dropping it", () => {
    const index = createNameIndex([{ id: "dt_a1b2c3", kind: "output", name: "Revenue" }]);
    // A bare name, not the full label: the string around it already supplies any article or noun.
    expect(scrubIdTokens("see dt_a1b2c3.", index)).toBe("see Revenue.");
  });

  it("falls back to the type phrase for a known id without a name", () => {
    const index = createNameIndex([{ id: "dt_a1b2c3", kind: "output" }]);
    expect(scrubIdTokens("see dt_a1b2c3.", index)).toBe("see an Output.");
  });

  it("does not double a noun in a quoted query", () => {
    const index = createNameIndex([{ id: "d1x2y3z4", kind: "dashboard", name: "Sales overview" }]);
    expect(scrubIdTokens("revenue d1x2y3z4 report", index)).toBe("revenue Sales overview report");
  });
});

describe("redactSecrets", () => {
  it("redacts password and api_key at any depth, case and separator insensitively", () => {
    const out = redactSecrets({
      host: "db.internal",
      config: { password: "hunter2", nested: { api_key: "k-123", ApiKey: "k-456" } },
      list: [{ Client_Secret: "s" }],
    }) as Record<string, unknown>;
    const text = JSON.stringify(out);
    expect(text).not.toContain("hunter2");
    expect(text).not.toContain("k-123");
    expect(text).not.toContain("k-456");
    expect(text).not.toContain('"s"');
    expect(text).toContain("db.internal");
    expect(text).toContain('"***"');
  });

  it("redacts the value of a secret-looking header or query-param NAME such as X-API-Key", () => {
    const out = JSON.stringify(
      redactSecrets({
        headers: { "X-API-Key": "abc-secret", Accept: "application/json" },
        queryParams: { token: "t0k", page: "2" },
      }),
    );
    expect(out).not.toContain("abc-secret");
    expect(out).not.toContain("t0k");
    expect(out).toContain("application/json");
    expect(out).toContain('"2"');
  });

  it("redacts every value under auth", () => {
    const out = JSON.stringify(redactSecrets({ auth: { type: "bearer", value: "tok-999" } }));
    expect(out).not.toContain("tok-999");
    expect(out).not.toContain("bearer");
  });

  it("does not mutate its input", () => {
    const input = { password: "p" };
    redactSecrets(input);
    expect(input.password).toBe("p");
  });
});

describe("entriesFromToolResult", () => {
  it("reads find hits with their resource types", () => {
    const entries = entriesFromToolResult("find", { query: "x" }, [
      { id: "d1", resourceType: "dashboard", name: "Sales", description: "" },
      { id: "o1", resourceType: "dataType", name: "Revenue", description: "" },
    ]);
    const index = createNameIndex(entries);
    expect(index.get("d1")).toEqual({ kind: "dashboard", name: "Sales" });
    expect(index.get("o1")).toEqual({ kind: "output", name: "Revenue" });
  });

  it("reads a get_resource dashboard with its panels, a pipeline with outputs and unnamed nodes, and a wrapped Output", () => {
    const dash = createNameIndex(
      entriesFromToolResult(
        "get_resource",
        { id: "d1", type: "dashboard" },
        {
          resourceType: "dashboard",
          id: "d1",
          name: "Sales",
          panels: [{ id: "p1", title: "Revenue panel" }],
        },
      ),
    );
    expect(dash.get("d1")).toEqual({ kind: "dashboard", name: "Sales" });
    expect(dash.get("p1")).toEqual({ kind: "panel", name: "Revenue panel" });

    const pipe = createNameIndex(
      entriesFromToolResult(
        "get_resource",
        { id: "pl1", type: "pipeline" },
        {
          resourceType: "pipeline",
          name: "Orders",
          nodes: [{ id: "st1" }],
          outputs: [{ id: "o1", name: "Totals" }],
        },
      ),
    );
    expect(pipe.get("pl1")).toEqual({ kind: "pipeline", name: "Orders" });
    expect(pipe.get("st1")).toEqual({ kind: "pipelineStep", name: undefined });
    expect(pipe.get("o1")).toEqual({ kind: "output", name: "Totals" });

    const wrapped = createNameIndex(
      entriesFromToolResult(
        "get_resource",
        { id: "o9", type: "dataType" },
        { detail: { resourceType: "dataType", name: "Wrapped" }, panelCapabilities: [] },
      ),
    );
    expect(wrapped.get("o9")).toEqual({ kind: "output", name: "Wrapped" });
  });

  it("reads a proposal echo and a patch set, and ignores unknown tools and junk", () => {
    const proposal = createNameIndex(
      entriesFromToolResult(
        "propose_dashboard",
        {},
        {
          dashboardName: "Orders",
          panels: [{ type: "output", config: { outputId: "dt_x1y2z3" } }],
        },
      ),
    );
    expect(proposal.get("dt_x1y2z3")).toEqual({ kind: "output", name: undefined });

    const patch = createNameIndex(
      entriesFromToolResult(
        "propose_patch_set",
        {
          edits: [
            { target: { kind: "dashboard", id: "d1" } },
            { target: { kind: "panel", id: "p1" } },
          ],
        },
        {
          edits: [
            { index: 0, kind: "dashboard", op: "update", before: { name: "Sales" } },
            { index: 1, kind: "panel", op: "update", after: { title: "Rev" } },
          ],
        },
      ),
    );
    expect(patch.get("d1")).toEqual({ kind: "dashboard", name: "Sales" });
    expect(patch.get("p1")).toEqual({ kind: "panel", name: "Rev" });

    expect(entriesFromToolResult("mystery", {}, { id: "x" })).toEqual([]);
    expect(entriesFromToolResult("find", {}, "not an array")).toEqual([]);
  });

  it("entriesFromProposal and entriesFromPatchSet read bodies without tool names, and a target parentId is a pipeline", () => {
    const fromProposal = createNameIndex(
      entriesFromProposal("combined", {
        pipeline: { pipelineName: "P" },
        dashboard: { dashboardName: "D", panels: [{ config: { outputId: "dt_abc123" } }] },
      }),
    );
    expect(fromProposal.get("dt_abc123")?.kind).toBe("output");

    const fromPatch = createNameIndex(
      entriesFromPatchSet(
        { edits: [{ target: { kind: "output", parentId: "pl-parent-1" } }] },
        { edits: [{ index: 0, kind: "output", op: "create", after: { name: "New" } }] },
      ),
    );
    expect(fromPatch.get("pl-parent-1")).toEqual({ kind: "pipeline", name: undefined });

    // A panel create carries its dashboard in patch.dashboardId (the schema rejects a parentId there).
    const panelCreate = createNameIndex(
      entriesFromPatchSet(
        { edits: [{ target: { kind: "panel" }, op: "create", patch: { dashboardId: "dash-77" } }] },
        { edits: [{ index: 0, kind: "panel", op: "create", after: { title: "New" } }] },
      ),
    );
    expect(panelCreate.get("dash-77")).toEqual({ kind: "dashboard", name: undefined });
  });
});

describe("core purity", () => {
  const dir = __dirname;
  const core = readdirSync(dir).filter(
    (f) => /\.tsx?$/.test(f) && !/\.test\./.test(f) && f !== "storeNameIndex.ts",
  );

  it("has core files to check", () => {
    expect(core.length).toBeGreaterThan(3);
  });

  it("imports neither React nor Redux in any core file", () => {
    for (const file of core) {
      const imports = readFileSync(join(dir, file), "utf8")
        .split("\n")
        .filter((line) => /^\s*(import|export)\b.*\bfrom\b/.test(line));
      for (const line of imports) {
        expect(line).not.toMatch(
          /["'](react|react-dom|react-redux|@reduxjs\/toolkit|redux)(\/[^"']*)?["']/,
        );
        expect(line).not.toMatch(/\/store\/|\/state\/|hooks\/reduxHooks/);
      }
    }
  });
});
