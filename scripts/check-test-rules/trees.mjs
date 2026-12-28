// Which change is judged (design D3): two trees, or a failure that names the fix. Never a silent pass.
import { existsSync } from "node:fs";
import { resolve } from "node:path";

import { git, lines, readBlobs, tryGit, Unreadable, zList } from "./git.mjs";

const fail = (message) => {
  throw new Unreadable("tree", message);
};

function commitOf(ctx, ref) {
  const result = tryGit(ctx, ["rev-parse", "--verify", "--quiet", `${ref}^{commit}`]);
  return result.status === 0 ? String(result.stdout).trim() : null;
}

function byHand(ctx, base, head) {
  if (!base || !head) fail("give both --base <ref> and --head <ref>, or neither");
  const baseSha = commitOf(ctx, base) ?? fail(`can't read --base ${base}`);
  const headSha = commitOf(ctx, head) ?? fail(`can't read --head ${head}`);
  return { mode: "two-commits", baseSha, headRev: headSha, headName: headSha };
}

function inCi(ctx) {
  const pullRequest = ctx.env.GITHUB_EVENT_NAME === "pull_request";
  const headSha = commitOf(ctx, "HEAD") ?? fail("can't read HEAD");
  const baseSha = commitOf(ctx, "HEAD^1");
  if (!baseSha || tryGit(ctx, ["cat-file", "-e", `${baseSha}^{tree}`]).status !== 0) {
    fail("can't read HEAD^1: the checkout in this job needs `fetch-depth: 2`");
  }
  if (pullRequest && !commitOf(ctx, "HEAD^2")) {
    fail(
      "on a pull request HEAD must be the merge commit (two parents); check out with `fetch-depth: 2` and no `ref:`",
    );
  }
  return {
    mode: pullRequest ? "ci-pull-request" : "ci-push",
    baseSha,
    headRev: headSha,
    headName: headSha,
  };
}

/** The later of two merge bases: the one the other is an ancestor of. */
function later(ctx, a, b) {
  if (tryGit(ctx, ["merge-base", "--is-ancestor", a, b]).status === 0) return b;
  if (tryGit(ctx, ["merge-base", "--is-ancestor", b, a]).status === 0) return a;
  const time = (sha) => Number(git(ctx, ["show", "-s", "--format=%ct", sha]));
  return time(b) > time(a) ? b : a;
}

function local(ctx) {
  const fix = "run `git fetch origin main`, then try again";
  if (!commitOf(ctx, "origin/main")) fail(`there is no origin/main to compare with: ${fix}`);
  const mergeBase = (ref) => {
    const result = tryGit(ctx, ["merge-base", "origin/main", ref]);
    return result.status === 0 ? String(result.stdout).trim() : null;
  };
  let baseSha = mergeBase("HEAD") ?? fail(`HEAD and origin/main share no commit: ${fix}`);
  const mergeHead = resolve(ctx.cwd, git(ctx, ["rev-parse", "--git-path", "MERGE_HEAD"]).trim());
  if (existsSync(mergeHead)) {
    for (const sha of lines(ctx, ["rev-parse", "MERGE_HEAD"])) {
      const other = mergeBase(sha);
      if (other) baseSha = later(ctx, baseSha, other);
    }
  }
  return { mode: "local", baseSha, headRev: "", headName: "the index" };
}

/** `-M`: git's own rename similarity pairs a moved file, also one in which no test is recognised. */
function changedFiles(ctx, tree) {
  const args = ["--name-status", "-r", "-z", "-M", "-l5000"];
  const fields =
    tree.mode === "local"
      ? zList(ctx, ["diff-index", "--cached", ...args, tree.baseSha])
      : zList(ctx, ["diff-tree", ...args, tree.baseSha, tree.headRev]);
  const changes = [];
  for (let i = 0; i < fields.length; ) {
    const status = fields[i++][0];
    if (status === "U") fail("the index has unmerged files: resolve them first");
    const first = fields[i++];
    const second = status === "R" || status === "C" ? fields[i++] : first;
    changes.push({
      status,
      basePath: status === "A" || status === "C" ? null : first,
      headPath: status === "D" ? null : second,
    });
  }
  return changes;
}

export function selectTrees(ctx, { base, head }) {
  let tree;
  if (base || head) tree = byHand(ctx, base, head);
  else if (ctx.env.GITHUB_ACTIONS === "true") tree = inCi(ctx);
  else tree = local(ctx);
  return {
    ...tree,
    changes: changedFiles(ctx, tree),
    readBase: (paths) => readBlobs(ctx, tree.baseSha, paths),
    readHead: (paths) => readBlobs(ctx, tree.headRev, paths),
    /** Test files the local mode did not read, because they aren't staged. */
    notStaged: () =>
      tree.mode !== "local"
        ? []
        : [
            ...zList(ctx, ["diff-files", "--name-only", "-z"]),
            ...zList(ctx, ["ls-files", "--others", "--exclude-standard", "-z"]),
          ],
    headExists: (path) => tryGit(ctx, ["cat-file", "-e", `${tree.headRev}:${path}`]).status === 0,
  };
}
