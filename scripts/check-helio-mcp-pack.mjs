#!/usr/bin/env node
// HEL-1561: guards the published helio-mcp tarball. Builds helio-mcp, runs `npm pack --dry-run --json` there and
// fails unless every packed path is on the allow-list (package.json, README.md, LICENSE, compiled `dist/**/*.js`)
// and the required files are present. An allow-list fails closed: a new top-level directory, a source map, a test
// or an `.env*` file is rejected by default, never by remembering to name it.
//
// Usage: node check-helio-mcp-pack.mjs [repoRoot]

import { execFileSync } from "node:child_process";
import { readdirSync, realpathSync, rmSync } from "node:fs";
import { join, dirname, sep } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const REQUIRED = ["package.json", "README.md", "LICENSE", "dist/index.js"];
const TOP_LEVEL_ALLOWED = new Set(["package.json", "README.md", "LICENSE"]);
// A compiled runtime file: dist/<anything>.js that is not a test, fixture, golden or testing helper.
const DIST_JS_RE = /^dist\/(?:[^/]+\/)*[^/]+\.js$/;
const FORBIDDEN_SEGMENT_RE =
  /(?:^|\/)(?:__golden__|testing|__tests__|src|scripts|e2e)(?:\/|$)|\.test\.|\.spec\.|Fixture|(?:^|\/)\.env/;

/** Classify packed paths. Returns every path that is not allowed and every required path that is missing. */
export function classifyPackPaths(paths) {
  const rejected = [];
  for (const raw of paths) {
    const p = raw.replace(/^package\//, "");
    const allowed =
      TOP_LEVEL_ALLOWED.has(p) || (DIST_JS_RE.test(p) && !FORBIDDEN_SEGMENT_RE.test(p));
    if (!allowed) rejected.push(p);
  }
  const normalized = new Set(paths.map((p) => p.replace(/^package\//, "")));
  const missing = REQUIRED.filter((r) => !normalized.has(r));
  return { rejected, missing };
}

/**
 * HEL-1960: packed `dist/<p>.js` paths with no `src/<p>.ts` in `sourcePaths` (paths relative to helio-mcp/, e.g.
 * `src/tools/read.ts`). `tsc` never deletes an output whose source was removed or excluded, so such a file is a
 * leftover of an earlier build, not part of this one.
 */
export function orphanDistPaths(packed, sourcePaths) {
  const sources = new Set(sourcePaths);
  const orphans = [];
  for (const raw of packed) {
    const p = raw.replace(/^package\//, "");
    if (!DIST_JS_RE.test(p)) continue;
    if (!sources.has(`src/${p.slice("dist/".length, -".js".length)}.ts`)) orphans.push(p);
  }
  return orphans;
}

/** Every file under `dir`, as paths relative to `base` using `/`. */
function walkFiles(dir, base) {
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => {
    const abs = join(dir, e.name);
    return e.isDirectory()
      ? walkFiles(abs, base)
      : [
          abs
            .slice(base.length + 1)
            .split(sep)
            .join("/"),
        ];
  });
}

/** Parse `npm pack --json` output into the list of packed file paths. */
export function packedPaths(jsonText) {
  const parsed = JSON.parse(jsonText);
  if (!Array.isArray(parsed) || parsed.length !== 1 || !Array.isArray(parsed[0].files)) {
    throw new Error("unexpected `npm pack --json` output shape");
  }
  return parsed[0].files.map((f) => f.path);
}

function main() {
  const repoRoot = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..");
  const cwd = join(repoRoot, "helio-mcp");
  // Build from an empty dist/, then pack with scripts ignored, so the listing is of exactly this fresh build.
  // NOTE: this deletes <repoRoot>/helio-mcp/dist. A user-level helio MCP server may run from the MAIN checkout's
  // dist, so run this in a lane worktree (pass its path as repoRoot), not in the main checkout.
  rmSync(join(cwd, "dist"), { recursive: true, force: true });
  try {
    execFileSync("npm", ["run", "build"], { cwd, stdio: ["ignore", "ignore", "inherit"] });
  } catch (err) {
    console.error(
      "check-helio-mcp-pack: the build failed after helio-mcp/dist was removed; rebuild it with `npm --prefix helio-mcp run build`",
    );
    throw err;
  }
  const out = execFileSync("npm", ["pack", "--dry-run", "--json", "--ignore-scripts"], {
    cwd,
    encoding: "utf8",
    stdio: ["ignore", "pipe", "inherit"],
  });
  const packed = packedPaths(out);
  const { rejected, missing } = classifyPackPaths(packed);
  const orphans = orphanDistPaths(packed, walkFiles(join(cwd, "src"), cwd));
  if (rejected.length || missing.length || orphans.length) {
    for (const p of orphans)
      console.error(`check-helio-mcp-pack: packed file has no source under helio-mcp/src: ${p}`);
    for (const p of rejected)
      console.error(`check-helio-mcp-pack: path not allowed in the tarball: ${p}`);
    for (const p of missing) console.error(`check-helio-mcp-pack: required path missing: ${p}`);
    process.exit(1);
  }
  console.log(
    "check-helio-mcp-pack: OK (tarball holds only package.json, README.md, LICENSE and dist/**/*.js)",
  );
}

const argv1 = process.argv[1];
if (argv1 && import.meta.url === pathToFileURL(realpathSync(argv1)).href) main();
