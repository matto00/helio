// HEL-2076: the `npm test` wrapper's argv forms, shard-variable validation and exit-status mapping.
const { parseShardEnv, buildJestCommands, runSuites } = require("./run-jest-suites.cjs");

// HEL-2086: the root command is `node <resolved jest>`; a fake resolver pins the path.
const JEST_BIN = "/fake/node_modules/jest/bin/jest.js";
const resolveJest = () => JEST_BIN;
const ROOT_CMD = process.execPath;

describe("parseShardEnv", () => {
  it("treats unset and empty as unsharded", () => {
    expect(parseShardEnv(undefined)).toBeNull();
    expect(parseShardEnv("")).toBeNull();
  });

  it("parses i/n", () => {
    expect(parseShardEnv("2/3")).toEqual({ index: 2, count: 3 });
    expect(parseShardEnv("1/1")).toEqual({ index: 1, count: 1 });
  });

  it.each([
    "4/3",
    "0/3",
    "x",
    "1/",
    "/3",
    "1/0",
    "1/3/5",
    " 1/3",
    "1.5/3",
    "-1/3",
    "1/3 ",
    "01/3",
    "1/03",
    "00/3",
  ])("rejects %j naming HELIO_JEST_SHARD", (value) => {
    expect(() => parseShardEnv(value)).toThrow(/HELIO_JEST_SHARD/);
  });
});

describe("buildJestCommands", () => {
  it("unsharded: jest with no args, then npm --prefix frontend test with the extras and no --", () => {
    expect(buildJestCommands({}, [], resolveJest)).toEqual([
      { cmd: ROOT_CMD, args: [JEST_BIN] },
      { cmd: "npm", args: ["--prefix", "frontend", "test"] },
    ]);
    expect(buildJestCommands({ HELIO_JEST_SHARD: "" }, ["--foo"], resolveJest)).toEqual([
      { cmd: ROOT_CMD, args: [JEST_BIN] },
      { cmd: "npm", args: ["--prefix", "frontend", "test", "--foo"] },
    ]);
  });

  it("sharded: --shard=i/n on both, after -- for the frontend npm test", () => {
    expect(buildJestCommands({ HELIO_JEST_SHARD: "2/3" }, [], resolveJest)).toEqual([
      { cmd: ROOT_CMD, args: [JEST_BIN, "--shard=2/3"] },
      { cmd: "npm", args: ["--prefix", "frontend", "test", "--", "--shard=2/3"] },
    ]);
  });

  it("sharded with extra args throws naming HELIO_JEST_SHARD", () => {
    expect(() => buildJestCommands({ HELIO_JEST_SHARD: "1/3" }, ["--x"])).toThrow(
      /HELIO_JEST_SHARD/,
    );
  });

  it("malformed value throws naming HELIO_JEST_SHARD", () => {
    expect(() => buildJestCommands({ HELIO_JEST_SHARD: "4/3" }, [])).toThrow(/HELIO_JEST_SHARD/);
  });
});

describe("runSuites", () => {
  const fake = (statuses) => {
    const calls = [];
    const spawn = (cmd, args, opts) => {
      calls.push({ cmd, args, opts });
      return statuses[calls.length - 1] ?? { status: 0 };
    };
    return { calls, spawn };
  };

  it("runs both suites with inherited stdio, no shell, and exits 0", () => {
    const { calls, spawn } = fake([{ status: 0 }, { status: 0 }]);
    expect(runSuites({ env: {}, extraArgs: [], spawn })).toBe(0);
    expect(calls).toHaveLength(2);
    expect(calls[0].opts).toMatchObject({ stdio: "inherit" });
    expect(calls[0].opts.shell).toBeFalsy();
  });

  it("stops after a failing root suite and returns its status", () => {
    const { calls, spawn } = fake([{ status: 3 }]);
    expect(runSuites({ env: {}, extraArgs: [], spawn })).toBe(3);
    expect(calls).toHaveLength(1);
  });

  it("returns the frontend suite's failing status", () => {
    const { spawn } = fake([{ status: 0 }, { status: 7 }]);
    expect(runSuites({ env: {}, extraArgs: [], spawn })).toBe(7);
  });

  it("maps a signal-killed child (status null) to 1, never 0", () => {
    const { spawn } = fake([{ status: null, signal: "SIGKILL" }]);
    expect(runSuites({ env: {}, extraArgs: [], spawn })).toBe(1);
  });

  it("maps a spawn error to 1", () => {
    const { spawn } = fake([{ status: null, error: new Error("ENOENT") }]);
    expect(runSuites({ env: {}, extraArgs: [], spawn })).toBe(1);
  });

  it("spawns nothing and returns 1 with one message naming jest when jest cannot be resolved", () => {
    const { calls, spawn } = fake([]);
    const messages = [];
    const code = runSuites({
      env: {},
      extraArgs: [],
      spawn,
      log: (m) => messages.push(m),
      resolveJest: () => {
        throw new Error("Cannot find module 'jest/bin/jest'");
      },
    });
    expect(code).toBe(1);
    expect(calls).toHaveLength(0);
    expect(messages).toHaveLength(1);
    expect(messages[0]).toMatch(/jest/);
  });

  it("spawns nothing and returns non-zero for a malformed shard or sharded extras", () => {
    const a = fake([]);
    expect(
      runSuites({ env: { HELIO_JEST_SHARD: "x" }, extraArgs: [], spawn: a.spawn, log: () => {} }),
    ).not.toBe(0);
    const b = fake([]);
    expect(
      runSuites({
        env: { HELIO_JEST_SHARD: "1/3" },
        extraArgs: ["--x"],
        spawn: b.spawn,
        log: () => {},
      }),
    ).not.toBe(0);
    expect(a.calls).toHaveLength(0);
    expect(b.calls).toHaveLength(0);
  });
});
