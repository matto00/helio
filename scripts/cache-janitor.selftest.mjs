#!/usr/bin/env node
// HEL-1299 selftest for scripts/cache-janitor.mjs: feeds a fixture cache listing to selectDeletions and asserts the
// exact deletion set. JANITOR_MODULE overrides the module under test (used to show the test red on a mutated copy).
import { pathToFileURL, fileURLToPath } from "node:url";
import { join, dirname } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const mod = await import(
  process.env.JANITOR_MODULE
    ? pathToFileURL(process.env.JANITOR_MODULE).href
    : pathToFileURL(join(here, "cache-janitor.mjs")).href
);
let failed = 0;
const check = (name, ok, detail = "") => {
  if (!ok) failed++;
  process.stdout.write(`${ok ? "ok  " : "FAIL"} ${name}${ok ? "" : ` -- ${detail}`}\n`);
};

let id = 0;
const MAIN = "refs/heads/main";
const mk = (key, day, ref = MAIN, size = 100) => ({
  id: ++id,
  key,
  ref,
  size_in_bytes: size,
  created_at: `2026-10-0${day}T00:00:00Z`,
});
const hex64 = (c) => c.repeat(64);
// Real key values: the last hashFiles-era key on main and the script's output for this repo's build.sbt (HEL-1758).
const SBT_OLD_KEY = "dd4a12d2a8bde1ec585e2fa5eb89bfdfc80633404b7e7b906234ce66e0970818";
const SBT_NEW_KEY = "3fa29588712f00c4fd7fe7200b98bbc60bdf36c720a2ca275f69079bf9513781";
const cq = (lang, n) =>
  `codeql-overlay-base-database-1-c801913f1ee29663-${lang}-2.27.1-sha${n}-run${n}-1`;

const listing = [
  // backend compile: 4 on main (keep newest 2 -> delete days 1,2), PR + tag copies survive
  mk("backend-compile-v3-Linux-a", 1),
  mk("backend-compile-v3-Linux-b", 2),
  mk("backend-compile-v3-Linux-c", 3),
  mk("backend-compile-v3-Linux-d", 4),
  mk("backend-compile-v3-Linux-pr", 1, "refs/pull/7/merge"),
  mk("backend-compile-v3-Linux-tag", 1, "refs/tags/v1"),
  // codeql per language: independent families
  mk(cq("javascript", 1), 1),
  mk(cq("javascript", 2), 2),
  mk(cq("javascript", 3), 3),
  mk(cq("python", 1), 1),
  mk(cq("python", 2), 2),
  mk(cq("actions", 1), 1),
  // sbt deps: keep 1
  mk(`sbt-${hex64("a")}`, 1),
  mk(`sbt-${hex64("b")}`, 2),
  mk(`sbt-${hex64("c")}`, 3, "refs/pull/9/merge"),
  // never touched: other families on main (including near-misses of the allowlist)
  mk("node-cache-Linux-x64-npm-1", 1),
  mk("node-cache-Linux-x64-npm-2", 2),
  mk("node-cache-Linux-x64-npm-3", 3),
  mk("Linux-X64-sbt-runner-2.0.9-1.5.3", 1),
  mk("Linux-X64-sbt-runner-2.0.9-1.5.3-old", 0),
  mk("sbt-compile-v2-old", 1),
  mk("sbt-short", 1),
  mk("sbt-short2", 2),
  mk(`sbt-${hex64("a")}-extra`, 1),
  mk("codeql-overlay-base-database-1-c801913f1ee29663-ruby-2.27.1-x", 1),
  mk("codeql-overlay-base-database-1-c801913f1ee29663-ruby-2.27.1-y", 2),
  // HEL-1699 e2e node_modules: keep 1 on main; PR copy and near-miss keys survive
  mk(`e2e-node-modules-v1-Linux-X64-node22-${hex64("a")}`, 1),
  mk(`e2e-node-modules-v1-Linux-X64-node22-${hex64("b")}`, 2),
  mk(`e2e-node-modules-v1-Linux-X64-node22-${hex64("c")}`, 3, "refs/pull/9/merge"),
  mk(`e2e-node-modules-Linux-${hex64("a")}`, 1),
  // HEL-1700 e2e apt archives: keep 1 on main; PR copy and near-miss keys survive
  mk(`e2e-apt-debs-v1-ubuntu24.04-X64-${hex64("a")}`, 1),
  mk(`e2e-apt-debs-v1-ubuntu24.04-X64-${hex64("b")}`, 2),
  mk(`e2e-apt-debs-v1-ubuntu24.04-X64-${hex64("c")}`, 3, "refs/pull/9/merge"),
  mk(`e2e-apt-debs-ubuntu24.04-X64-${hex64("a")}`, 1),
];
const keys = (xs) => xs.map((c) => c.key).sort();
const got = keys(mod.selectDeletions(listing));
const want = keys([
  listing[0],
  listing[1], // backend-compile a, b
  listing[6], // javascript day 1
  listing[12], // sbt-a (superseded by sbt-b)
  listing[26], // e2e-node-modules a (superseded by b)
  listing[30], // e2e-apt-debs a (superseded by b)
]);
check(
  "exact deletion set",
  JSON.stringify(got) === JSON.stringify(want),
  `got ${JSON.stringify(got)}\nwant ${JSON.stringify(want)}`,
);
check(
  "only refs/heads/main entries selected",
  mod.selectDeletions(listing).every((c) => c.ref === "refs/heads/main"),
);
check(
  "newest of every family survives",
  !got.includes("backend-compile-v3-Linux-d") &&
    !got.includes(cq("javascript", 3)) &&
    !got.includes(`sbt-${hex64("b")}`),
);
check(
  "superseded node_modules entry deleted, newest and PR/near-miss entries kept",
  got.includes(listing[26].key) &&
    !got.includes(listing[27].key) &&
    !got.includes(listing[28].key) &&
    !got.includes(listing[29].key),
);
check(
  "superseded apt archive entry deleted, newest and PR/near-miss entries kept",
  got.includes(listing[30].key) &&
    !got.includes(listing[31].key) &&
    !got.includes(listing[32].key) &&
    !got.includes(listing[33].key),
);
check("sole codeql actions entry survives", !got.includes(cq("actions", 1)));
check(
  "npm / setup-sbt / unknown-language entries untouched",
  !got.some((k) => /^node-cache|^Linux-X64|ruby/.test(k)),
);
check(
  "near-miss sbt keys untouched",
  !got.some((k) => k === "sbt-compile-v2-old" || k.startsWith("sbt-short") || k.endsWith("-extra")),
);
check("empty listing deletes nothing", mod.selectDeletions([]).length === 0);
const shuffled = [...listing].reverse();
check(
  "order of the listing does not matter",
  JSON.stringify(keys(mod.selectDeletions(shuffled))) === JSON.stringify(want),
);

// HEL-1758 D1: the transition. The dependency key moved from hashFiles('**/build.sbt') to scripts/ci-backend-cache-key.sh;
// both are a 64-hex SHA-256, so the old entry is the same `sbt-deps` family and is pruned as superseded (keep 1).
{
  const OLD_KEY = `sbt-${SBT_OLD_KEY}`;
  const NEW_KEY = `sbt-${SBT_NEW_KEY}`;
  const trans = [mk(OLD_KEY, 1), mk(NEW_KEY, 2)];
  const del = keys(mod.selectDeletions(trans));
  check(
    "hashFiles-era sbt-<64hex> entry is pruned once a script-era sbt-<64hex> entry is newer",
    JSON.stringify(del) === JSON.stringify([OLD_KEY]),
    `got ${JSON.stringify(del)}`,
  );
}

// HEL-2036: closed PRs' merge-ref caches. PR 7 is closed, PR 9 open; other refs and look-alikes are never selected.
{
  const prListing = [
    mk("node-cache-Linux-x64-npm-pr7", 1, "refs/pull/7/merge"),
    mk("backend-compile-v3-Linux-pr7", 2, "refs/pull/7/merge"),
    mk("node-cache-Linux-x64-npm-pr9", 1, "refs/pull/9/merge"),
    mk("node-cache-Linux-x64-npm-main", 1, MAIN),
    mk("node-cache-Linux-x64-npm-head", 1, "refs/pull/7/head"),
    mk("node-cache-Linux-x64-npm-branch", 1, "refs/heads/feature/pull/7/merge"),
    mk("node-cache-Linux-x64-npm-tag", 1, "refs/tags/v1"),
  ];
  const sel = (open) => keys(mod.selectClosedPrDeletions(prListing, open));
  check(
    "closed PR's merge-ref caches selected, open PR's kept",
    JSON.stringify(sel(new Set([9]))) ===
      JSON.stringify(["backend-compile-v3-Linux-pr7", "node-cache-Linux-x64-npm-pr7"]),
    `got ${JSON.stringify(sel(new Set([9])))}`,
  );
  check(
    "no non-merge-ref entry is ever selected, even with no open PRs",
    JSON.stringify(sel(new Set())) ===
      JSON.stringify([
        "backend-compile-v3-Linux-pr7",
        "node-cache-Linux-x64-npm-pr7",
        "node-cache-Linux-x64-npm-pr9",
      ]),
    `got ${JSON.stringify(sel(new Set()))}`,
  );
  check("failed open-PR lookup (null) selects nothing", sel(null).length === 0);
  check(
    "main-family pruning never selects a PR-ref entry",
    mod.selectDeletions(prListing).every((c) => c.ref === MAIN),
  );
}

if (failed) {
  process.stdout.write(`${failed} check(s) failed\n`);
  process.exit(1);
}
process.stdout.write("all cache-janitor checks passed\n");
