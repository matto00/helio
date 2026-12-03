/**
 * HEL-1561 -- `npx helio-mcp` launches `node_modules/.bin/helio-mcp`, a symlink to `dist/index.js`. Node reports
 * the real path in `import.meta.url` while `argv[1]` keeps the symlink, so a naive entry guard never starts the
 * server. This test builds the entry itself (CI's `npm test` does not build helio-mcp) into a temp tree, launches
 * it through a symlink, and drives `initialize` + `tools/list` over stdio. The child gets a non-production
 * `HELIO_API_BASE_URL` (this test's in-process fetch guard cannot see a child process).
 */
import { spawn, spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const packageRoot = path.resolve(__dirname, "..");
const PAT = "helio_pat_dummyvalue0123456789";

interface Rpc {
  id?: number;
  result?: { tools?: unknown[] };
}

function launch(entry: string): Promise<{ stderr: string; toolCount: number }> {
  return new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [entry], {
      env: {
        PATH: process.env.PATH ?? "",
        HELIO_API_BASE_URL: "http://127.0.0.1:1",
        HELIO_PAT: PAT,
      },
      stdio: ["pipe", "pipe", "pipe"],
    });
    let stdout = "";
    let stderr = "";
    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`no tools/list answer within 20s; stderr: ${stderr}`));
    }, 20_000);
    child.stderr.on("data", (d) => (stderr += String(d)));
    child.on("exit", () => {
      clearTimeout(timer);
      if (!stdout.includes('"id":2')) {
        reject(new Error(`exited without tools/list; stderr: ${stderr}`));
      }
    });
    child.stdout.on("data", (d) => {
      stdout += String(d);
      for (const line of stdout.split("\n")) {
        if (!line.trim()) continue;
        let msg: Rpc;
        try {
          msg = JSON.parse(line) as Rpc;
        } catch {
          continue;
        }
        if (msg.id === 2) {
          clearTimeout(timer);
          child.kill("SIGKILL");
          resolve({ stderr, toolCount: msg.result?.tools?.length ?? 0 });
        }
      }
    });
    const send = (m: object): void => void child.stdin.write(`${JSON.stringify(m)}\n`);
    send({
      jsonrpc: "2.0",
      id: 1,
      method: "initialize",
      params: {
        protocolVersion: "2025-06-18",
        capabilities: {},
        clientInfo: { name: "t", version: "0" },
      },
    });
    send({ jsonrpc: "2.0", method: "notifications/initialized" });
    send({ jsonrpc: "2.0", id: 2, method: "tools/list" });
  });
}

describe("launch through the npm bin symlink (HEL-1561)", () => {
  let tree: string;
  let link: string;

  beforeAll(() => {
    tree = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), "helio-bin-")));
    const pkg = path.join(tree, "node_modules", "helio-mcp");
    fs.mkdirSync(pkg, { recursive: true });
    fs.writeFileSync(path.join(pkg, "package.json"), '{"name":"helio-mcp","type":"module"}');
    // Dependencies resolve upward from dist/, so expose them as the package's own node_modules.
    fs.symlinkSync(path.join(packageRoot, "node_modules"), path.join(pkg, "node_modules"));
    const tsc = path.join(packageRoot, "node_modules", ".bin", "tsc");
    const build = spawnSync(
      tsc,
      ["-p", "tsconfig.build.json", "--outDir", path.join(pkg, "dist")],
      { cwd: packageRoot, encoding: "utf8" },
    );
    if (build.status !== 0) throw new Error(`tsc failed: ${build.stdout}${build.stderr}`);
    fs.mkdirSync(path.join(tree, "node_modules", ".bin"));
    link = path.join(tree, "node_modules", ".bin", "helio-mcp");
    fs.symlinkSync(path.join("..", "helio-mcp", "dist", "index.js"), link);
  }, 180_000);

  afterAll(() => fs.rmSync(tree, { recursive: true, force: true }));

  it("starts and answers tools/list when launched through the symlink", async () => {
    const { stderr, toolCount } = await launch(link);
    expect(stderr).toContain("helio-mcp: targeting http://127.0.0.1:1");
    expect(toolCount).toBeGreaterThan(0);
  }, 60_000);

  it("starts when launched by its real path", async () => {
    const real = path.join(tree, "node_modules", "helio-mcp", "dist", "index.js");
    expect((await launch(real)).toolCount).toBeGreaterThan(0);
  }, 60_000);
});
