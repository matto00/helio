#!/usr/bin/env bash
# HEL-2312 selftest for scripts/ci-e2e-compile-cache.sh (`decide`, `check`) and for the workflow wiring around it.
# Everything runs against a throwaway git repo and a throwaway home; HOME points there for every call, so the real
# ~/.cache/sbt is never touched. Usage: ci-e2e-compile-cache.selftest.sh [script-under-test] [wiring-root]
# The optional arguments let broken variants be fed in to prove this test goes red against them.
set -u
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_COMMON_DIR GIT_PREFIX
unset GITHUB_ACTIONS GITHUB_OUTPUT HELIO_E2E_CACHE_ROOT HELIO_E2E_CACHE_HOME
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
SUT="${1:-$ROOT/scripts/ci-e2e-compile-cache.sh}"
WIRING="${2:-$ROOT}"
T="$(mktemp -d "${TMPDIR:-/tmp}/ci-e2e-compile-cache-selftest.XXXXXX")" || exit 1
trap 'rm -rf "$T"' EXIT
export HOME="$T/fakehome"
mkdir -p "$HOME"
fails=0
ok() { echo "ok   $1"; }
bad() { echo "FAIL $1"; fails=$((fails + 1)); }
check() { if [ "$2" = 0 ]; then ok "$1"; else bad "$1"; fi; }

# ---- decide ----
R="$T/repo"
git init -q "$R"
g() { git -C "$R" -c user.name=t -c user.email=t@example.invalid -c commit.gpgsign=false -c core.hooksPath=/dev/null "$@"; }
mkdir -p "$R/backend/src/main/scala" "$R/backend/src/test/scala" "$R/backend/project"
for i in $(seq 1 20); do echo "// $i" > "$R/backend/src/main/scala/F$i.scala"; done
echo base > "$R/backend/build.sbt"
g add -A && g commit -qm base

# Commit one change on top of the base commit and ask `decide`.
decide_after() { # $1 = shell snippet run in the repo
  g reset -q --hard "$(g rev-list --max-parents=0 HEAD)" && g clean -qfd
  mkdir -p "$R/backend/src/test/scala" "$R/backend/project"
  (cd "$R" && eval "$1")
  g add -A && g commit -qm change --allow-empty
  : > "$T/gh.out"
  GITHUB_OUTPUT="$T/gh.out" bash "$SUT" decide "$R" > "$T/decide.out" 2>&1
  rc=$?
}
expect() { # $1 = case name, $2 = true|false, $3 = text the reason line must hold
  { [ "$rc" = 0 ] && [ "$(cat "$T/gh.out")" = "restore=$2" ] && grep -qF -- "$3" "$T/decide.out"; }
  check "decide: $1 -> restore=$2" $?
}
edit_main() { printf 'for i in $(seq 1 %s); do echo x >> backend/src/main/scala/F$i.scala; done' "$1"; }

decide_after "$(edit_main 15)"; expect "15 main files changed" true "15 file(s)"
decide_after "$(edit_main 16)"; expect "16 main files changed" false "16 file(s)"
decide_after 'for i in $(seq 1 8); do mv backend/src/main/scala/F$i.scala backend/src/main/scala/G$i.scala; done'
expect "8 renames count as 16 files" false "16 file(s)"
decide_after 'for i in $(seq 1 20); do echo x > backend/src/test/scala/T$i.scala; done'
expect "test sources do not count" true "0 file(s)"
for f in build.sbt project/Extra.scala project/plugins.sbt project/build.properties; do
  decide_after "echo x >> backend/$f"; expect "build definition backend/$f" false "build definition"
done
decide_after 'echo x > backend/project/test-suite-weights.tsv'
expect "test weights beside the build definition" true "0 file(s)"

git clone -q --depth 1 "file://$R" "$T/shallow"
: > "$T/gh.out"
GITHUB_OUTPUT="$T/gh.out" bash "$SUT" decide "$T/shallow" > "$T/decide.out" 2>&1
rc=$?
expect "shallow checkout with no parent commit" false "could not be read"

# ---- check ----
C="$T/check"
fixture() { # a whole, linked restore
  rm -rf "$C"
  mkdir -p "$C/repo/backend/target/out/classes" "$C/home/.cache/sbt/v2/cas" "$C/home/.cache/sbt/boot"
  echo bytes > "$C/home/.cache/sbt/v2/cas/blob1"
  ln -s "$C/home/.cache/sbt/v2/cas/blob1" "$C/repo/backend/target/out/classes/A.class"
}
run_check() { # $1 = matched key, $2 = step outcome
  HELIO_E2E_CACHE_ROOT="$C/repo" HELIO_E2E_CACHE_HOME="$C/home" bash "$SUT" check "$1" "$2" > "$T/check.out" 2>&1
  rc=$?
}
gone() { [ ! -e "$C/repo/backend/target/out" ] && [ ! -e "$C/home/.cache/sbt/v2" ] && [ -d "$C/home/.cache/sbt/boot" ]; }
kept() { [ -L "$C/repo/backend/target/out/classes/A.class" ] && [ -s "$C/home/.cache/sbt/v2/cas/blob1" ]; }
discarded() { # $1 = case name
  { [ "$rc" = 0 ] && gone && grep -q '^::warning::.*incomplete' "$T/check.out"; }
  check "check: $1 -> thrown away with a warning" $?
}

fixture; run_check backend-compile-v3-Linux-abc success
{ [ "$rc" = 0 ] && kept && grep -q "backend-compile-v3-Linux-abc" "$T/check.out" && ! grep -q '::warning::' "$T/check.out"; }
check "check: a whole restore is kept and names the restored key" $?
fixture; rm -rf "$C/repo/backend/target/out"; run_check "" success
{ [ "$rc" = 0 ] && [ -s "$C/home/.cache/sbt/v2/cas/blob1" ] && grep -q "nothing arrived" "$T/check.out" && ! grep -q '::warning::' "$T/check.out"; }
check "check: no key and no target/out -> nothing arrived, nothing deleted" $?
fixture; run_check "" success; discarded "no matched key but target/out exists (no dangling link)"
fixture; run_check backend-compile-v3-Linux-abc failure; discarded "failed restore step"
fixture; rm -rf "$C/repo/backend/target/out"; run_check backend-compile-v3-Linux-abc success; discarded "key but no target/out"
fixture; rm -rf "$C/home/.cache/sbt/v2/cas" "$C/repo/backend/target/out/classes/A.class"; run_check backend-compile-v3-Linux-abc success
discarded "key but no store"
fixture; ln -s "$C/home/.cache/sbt/v2/cas/missing" "$C/repo/backend/target/out/classes/B.class"; run_check backend-compile-v3-Linux-abc success
discarded "a link that points nowhere"

# Outside CI the deleting mode needs both roots; on the runner it takes the checkout and $HOME.
fixture
(cd "$C/repo" && git init -q . && HOME="$C/home" bash "$SUT" check "" success) > "$T/check.out" 2>&1
rc=$?
{ [ "$rc" != 0 ] && kept && grep -q "refusing" "$T/check.out"; }
check "check: outside CI without explicit roots -> refused, nothing deleted" $?
(cd "$C/repo" && HELIO_E2E_CACHE_ROOT="$C/repo" HOME="$C/home" bash "$SUT" check "" success) > "$T/check.out" 2>&1
rc=$?
{ [ "$rc" != 0 ] && kept; }
check "check: outside CI with only one root -> refused, nothing deleted" $?
(cd "$C/repo" && GITHUB_ACTIONS=true HOME="$C/home" bash "$SUT" check "" success) > "$T/check.out" 2>&1
rc=$?
discarded "on the runner, roots default to the checkout and \$HOME"

# ---- wiring ----
if NODE_PATH_ROOT="$ROOT" node --input-type=module - "$WIRING" > "$T/wiring.out" 2>&1 <<'JS'
import { readFileSync, readdirSync } from "node:fs";
import { createRequire } from "node:module";
import { join } from "node:path";

const { load } = createRequire(join(process.env.NODE_PATH_ROOT, "package.json"))("js-yaml");
const root = process.argv[2];
const yaml = (p) => load(readFileSync(join(root, p), "utf8"));
let failed = 0;
const expect = (name, cond) => {
  console.log(`${cond ? "ok  " : "FAIL"} wiring: ${name}`);
  if (!cond) failed++;
};

const steps = yaml(".github/actions/e2e-setup/action.yml").runs.steps;
const find = (pred) => steps.findIndex(pred);
const decide = find((s) => /ci-e2e-compile-cache\.sh decide/.test(s.run ?? ""));
const restore = find(
  (s) => /^actions\/cache\/restore@/.test(s.uses ?? "") && String(s.with?.key).startsWith("backend-compile-"),
);
const check = find((s) => /ci-e2e-compile-cache\.sh check/.test(s.run ?? ""));
const start = find((s) => /e2e-backend\.sh start/.test(s.run ?? ""));
expect(
  "decide, restore, check all run before the backend starts",
  decide >= 0 && restore > decide && check > restore && start > check,
);

const source = yaml(".github/workflows/ci.yml").jobs["backend-compile"].steps.find(
  (s) => s.id === "compile-cache",
);
const got = steps[restore] ?? { with: {} };
for (const field of ["key", "restore-keys", "path"]) {
  expect(`restore ${field} equals backend-compile's`, got.with?.[field] === source.with[field]);
}
const decideStep = steps[decide] ?? {};
const checkStep = steps[check] ?? {};
const notCachesOnly = /inputs\.caches-only != 'true'/;
const gate = new RegExp(`steps\\.${decideStep.id}\\.outputs\\.restore == 'true'`);
expect("decide is skipped under caches-only", notCachesOnly.test(decideStep.if ?? ""));
for (const [name, step] of [["restore", got], ["check", checkStep]]) {
  expect(
    `${name} is skipped under caches-only and when decide says no`,
    notCachesOnly.test(step.if ?? "") && gate.test(step.if ?? ""),
  );
}
expect("a failed restore does not fail the job", got["continue-on-error"] === true);
expect("a stuck download is bounded", String(got.env?.SEGMENT_DOWNLOAD_TIMEOUT_MINS) === "1");
const passed = JSON.stringify(checkStep);
expect(
  "check gets the matched key and the restore step's outcome",
  passed.includes(`steps.${got.id}.outputs.cache-matched-key`) && passed.includes(`steps.${got.id}.outcome`),
);
expect(
  "the action saves no backend compile entry",
  !steps.some(
    (s) =>
      /^actions\/cache(\/save)?@/.test(s.uses ?? "") &&
      /backend-compile|target\/out|compile-cache/.test(JSON.stringify(s.with ?? {})),
  ),
);

let users = 0;
for (const file of readdirSync(join(root, ".github/workflows")).filter((f) => /\.ya?ml$/.test(f))) {
  for (const [id, job] of Object.entries(yaml(`.github/workflows/${file}`).jobs ?? {})) {
    const uses = (job.steps ?? []).filter((s) => s.uses === "./.github/actions/e2e-setup");
    if (!uses.some((s) => String(s.with?.["caches-only"]) !== "true")) continue;
    users++;
    const depth = job.steps.find((s) => /^actions\/checkout@/.test(s.uses ?? ""))?.with?.["fetch-depth"];
    expect(`${file} job ${id} checks out with fetch-depth 2`, depth === 2);
  }
}
expect("the jobs that run a backend were found", users >= 3);
process.exit(failed ? 1 : 0);
JS
then
  cat "$T/wiring.out"
else
  cat "$T/wiring.out"
  bad "wiring checks"
fi

if [ "$fails" -ne 0 ]; then echo "ci-e2e-compile-cache selftest: $fails FAILED"; exit 1; fi
echo "ci-e2e-compile-cache selftest: all passed"
