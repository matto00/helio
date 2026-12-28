// The one place that runs git. The caller always passes the environment: the command line passes its own (the hook's
// GIT_DIR and GIT_INDEX_FILE must reach git), the self-test passes a hermetic one.
import { spawnSync } from "node:child_process";

/** A failure that stops the run: the change, a file or a setting couldn't be read. */
export class Unreadable extends Error {
  constructor(rule, message) {
    super(message);
    this.rule = rule;
  }
}

export function tryGit(ctx, args, input) {
  const result = spawnSync("git", args, {
    cwd: ctx.cwd,
    env: ctx.env,
    input,
    maxBuffer: 512 * 1024 * 1024,
  });
  if (result.error) throw new Unreadable("tree", `git could not run: ${result.error.message}`);
  return result;
}

export function git(ctx, args, input) {
  const result = tryGit(ctx, args, input);
  if (result.status !== 0) {
    throw new Unreadable("tree", `git ${args.join(" ")} failed: ${String(result.stderr).trim()}`);
  }
  return String(result.stdout);
}

export const lines = (ctx, args) => git(ctx, args).split("\n").filter(Boolean);

export const zList = (ctx, args) => git(ctx, args).split("\0").filter(Boolean);

/** Reads many blobs with one `git cat-file --batch`. `rev` is a commit, or "" for the index. */
export function readBlobs(ctx, rev, paths) {
  const out = new Map();
  if (paths.length === 0) return out;
  if (paths.some((p) => p.includes("\n"))) throw new Unreadable("tree", "a path holds a newline");
  const input = paths.map((p) => `${rev}:${p}\n`).join("");
  const result = tryGit(ctx, ["cat-file", "--batch"], input);
  if (result.status !== 0) throw new Unreadable("tree", `git cat-file failed: ${result.stderr}`);
  const buffer = result.stdout;
  let at = 0;
  for (const path of paths) {
    const end = buffer.indexOf("\n", at);
    const header = buffer.toString("utf8", at, end);
    const match = /^[0-9a-f]+ blob (\d+)$/.exec(header);
    if (end < 0 || !match) {
      throw new Unreadable("tree", `can't read ${path} at ${rev || "the index"}: ${header}`);
    }
    const start = end + 1;
    out.set(path, buffer.toString("utf8", start, start + Number(match[1])));
    at = start + Number(match[1]) + 1;
  }
  return out;
}
