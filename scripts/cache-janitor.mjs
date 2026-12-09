#!/usr/bin/env node
// HEL-1299 D4: delete superseded `refs/heads/main` Actions cache entries of an explicit allowlist of families,
// keeping the newest KEEP of each. HEL-2036: also delete every `refs/pull/N/merge` entry whose PR N is no longer
// open (this replaced the PR-close `pull_request_target` workflow, which GitHub blocks on public repos by default).
// Anything else (other refs, unknown families, npm / setup-sbt entries) is never selected. Deletion is by cache id,
// every deletion is logged as `key ref size_in_bytes`.
//
// Usage: node scripts/cache-janitor.mjs [--dry-run] [--repo owner/name]
// Needs `gh` authenticated with `actions: write` (GH_TOKEN in the workflow). --dry-run makes only GET requests.
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

export const MAIN_REF = "refs/heads/main";

/** The allowlist. `keep` counts the newest entries retained per family. */
export const FAMILIES = [
  { name: "backend-compile", re: /^backend-compile-v3-Linux-/, keep: 2 },
  {
    name: "codeql-javascript",
    re: /^codeql-overlay-base-database-\d+-[0-9a-f]+-javascript-/,
    keep: 2,
  },
  { name: "codeql-python", re: /^codeql-overlay-base-database-\d+-[0-9a-f]+-python-/, keep: 2 },
  { name: "codeql-actions", re: /^codeql-overlay-base-database-\d+-[0-9a-f]+-actions-/, keep: 2 },
  // Content-keyed on build.sbt: superseded the moment build.sbt changes on main.
  { name: "sbt-deps", re: /^sbt-[0-9a-f]{64}$/, keep: 1 },
  // HEL-1699: content-keyed on both lockfiles + Node version; superseded when either changes on main.
  { name: "e2e-node-modules", re: /^e2e-node-modules-v\d+-/, keep: 1 },
  // HEL-1700: the e2e apt .deb archive dir, keyed on the set of archive file names; one generation is enough.
  { name: "e2e-apt-debs", re: /^e2e-apt-debs-v\d+-/, keep: 1 },
];

/** Pure: the cache entries to delete from a listing (array of {id,key,ref,size_in_bytes,created_at}). */
export function selectDeletions(caches) {
  const doomed = [];
  for (const fam of FAMILIES) {
    const members = caches
      .filter((c) => c.ref === MAIN_REF && fam.re.test(c.key))
      .sort((a, b) =>
        a.created_at < b.created_at ? 1 : a.created_at > b.created_at ? -1 : b.id - a.id,
      );
    doomed.push(...members.slice(fam.keep));
  }
  return doomed;
}

export const PR_REF_RE = /^refs\/pull\/(\d+)\/merge$/;

/** Pure: the `refs/pull/N/merge` entries whose PR N is not in `openPrs` (a Set of PR numbers). `openPrs` null means
 *  the open-PR lookup failed: select nothing (fail closed, never delete an open PR's cache on a bad lookup). */
export function selectClosedPrDeletions(caches, openPrs) {
  if (!(openPrs instanceof Set)) return [];
  return caches.filter((c) => {
    const m = PR_REF_RE.exec(c.ref);
    return m !== null && !openPrs.has(Number(m[1]));
  });
}

function gh(args) {
  const r = spawnSync("gh", args, { encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
  if (r.status !== 0) throw new Error(`gh ${args.join(" ")} failed: ${r.stderr}`);
  return r.stdout;
}

function listCaches(repo) {
  const pages = JSON.parse(
    gh(["api", "--paginate", "--slurp", `repos/${repo}/actions/caches?per_page=100`]),
  );
  return pages.flatMap((p) => p.actions_caches ?? []);
}

/** The open PR numbers, or null when the lookup fails. */
function listOpenPrs(repo) {
  try {
    const pages = JSON.parse(
      gh(["api", "--paginate", "--slurp", `repos/${repo}/pulls?state=open&per_page=100`]),
    );
    return new Set(pages.flat().map((p) => p.number));
  } catch (e) {
    console.log(`::error::open-PR lookup failed, no PR caches deleted: ${e.message}`);
    return null;
  }
}

function main() {
  const argv = process.argv.slice(2);
  const dryRun = argv.includes("--dry-run");
  const ri = argv.indexOf("--repo");
  const repo = ri >= 0 ? argv[ri + 1] : process.env.GITHUB_REPOSITORY;
  if (!repo || !/^[\w.-]+\/[\w.-]+$/.test(repo))
    throw new Error("need --repo owner/name or GITHUB_REPOSITORY");
  // Caches first, then open PRs: a PR opened between the two calls is then in the open set, never deleted.
  const caches = listCaches(repo);
  const openPrs = listOpenPrs(repo);
  const doomed = [...selectDeletions(caches), ...selectClosedPrDeletions(caches, openPrs)];
  let bytes = 0;
  for (const c of doomed) {
    bytes += c.size_in_bytes;
    console.log(
      `${dryRun ? "would-delete" : "delete"} id=${c.id} ${c.key} ${c.ref} ${c.size_in_bytes}`,
    );
    if (!dryRun) gh(["api", "-X", "DELETE", `repos/${repo}/actions/caches/${c.id}`]);
  }
  console.log(
    `${dryRun ? "dry-run: would delete" : "deleted"} ${doomed.length} of ${caches.length} entries, ${bytes} bytes`,
  );
  // Main pruning still ran; fail the run so a broken lookup is red, not a silent backlog of PR caches.
  if (openPrs === null) process.exitCode = 1;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) main();
