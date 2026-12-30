// The ci-complete verdict (HEL-2334 D4/D5): every row of the table is green when each job is exactly as expected, and
// red when any one job has any other result. The expectations here are written out, not taken from the code under test.
import assert from "node:assert/strict";
import { verdict } from "../ci-main-reuse/verdict.mjs";
import { test } from "./harness.mjs";

const FLAGS = ["hygiene", "docs", "frontend", "backend", "browser", "prod_build", "part", "sweep"];
const RESULTS = ["success", "failure", "cancelled", "skipped"];
const main = { eventName: "push", ref: "refs/heads/main", repository: "matto00/helio" };
const pull = { eventName: "pull_request", ref: "refs/pull/1/merge", repository: "matto00/helio" };

const flags = (words) => Object.fromEntries(FLAGS.map((f) => [f, words.includes(f)]));

/** Every selection the table allows: [kind, flags]. */
function rows() {
  const out = [["docs", flags(["docs"])]];
  const optional = (base, names) =>
    names.reduce((sets, name) => sets.flatMap((s) => [s, [...s, name]]), [base]);
  for (const [kind, base, extra] of [
    ["frontend", ["hygiene", "frontend"], ["backend", "part", "prod_build"]],
    ["backend", ["hygiene", "backend"], ["frontend", "part", "prod_build"]],
    ["both", ["hygiene", "frontend", "backend"], ["part", "prod_build"]],
    ["full-test", ["hygiene", "frontend", "backend", "browser", "prod_build"], []],
    ["rc", ["hygiene", "frontend", "backend", "browser", "prod_build", "sweep"], []],
    ["main", ["hygiene", "frontend", "backend"], []],
  ]) {
    for (const set of optional(base, extra)) out.push([kind, flags(set)]);
  }
  return out;
}

/** The `needs` context of a run in which every job did exactly what the row says. */
function needs(kind, f, reused = false) {
  const push = kind === "main";
  const outputs = {
    kind,
    ...Object.fromEntries(FLAGS.map((name) => [name, String(f[name])])),
    part_shards: f.part ? "[1,2]" : "",
    part_files: f.part ? '["a.spec.ts"]' : "",
  };
  const job = (runs) => ({ result: runs ? "success" : "skipped", outputs: {} });
  return {
    select: { result: "success", outputs },
    reuse: {
      result: push ? "success" : "skipped",
      outputs: reused ? { reuse: "true", pr: "1595", run_id: "52128448128" } : {},
    },
    "main-caches": job(push),
    security: job(true),
    hygiene: job(f.hygiene),
    "docs-checks": job(f.docs),
    frontend: job(f.frontend && !reused),
    "frontend-jest": job(f.frontend && !reused),
    "backend-compile": job(f.backend),
    backend: job(f.backend && !reused),
    "docker-image": job(f.backend && !reused),
    e2e: job(f.browser),
    "e2e-prod-build": job(f.prod_build),
    "e2e-part": job(f.part),
    "e2e-sweep": job(f.sweep),
  };
}

const where = (kind) => (kind === "main" ? main : pull);
const title = (kind, f, reused) =>
  `${kind}${reused ? " reused" : ""} [${FLAGS.filter((n) => f[n]).join(" ")}]`;

export function verdictTests() {
  const all = rows().map(([kind, f]) => [kind, f, false]);
  all.push(["main", flags(["hygiene", "frontend", "backend"]), true]);

  for (const [kind, f, reused] of all) {
    test(`verdict: ${title(kind, f, reused)} is green, and red for any one other result`, () => {
      const green = verdict({ ...where(kind), needs: needs(kind, f, reused) });
      assert.equal(green.ok, true, green.problems.join("; "));
      for (const id of Object.keys(needs(kind, f, reused))) {
        const real = needs(kind, f, reused)[id].result;
        for (const result of RESULTS.filter((r) => r !== real)) {
          const n = needs(kind, f, reused);
          n[id].result = result;
          const v = verdict({ ...where(kind), needs: n });
          assert.equal(v.ok, false, `${id} turned ${result} stayed green`);
          assert.ok(
            v.problems.some((p) => p.startsWith(`${id} `)),
            `${id} is not named: ${v.problems.join("; ")}`,
          );
        }
      }
    });
  }

  test("verdict: a reused main run links the PR run", () => {
    const f = flags(["hygiene", "frontend", "backend"]);
    const v = verdict({ ...main, needs: needs("main", f, true) });
    assert.equal(v.reused, true);
    assert.match(v.summary, /PR #1595.*actions\/runs\/52128448128/);
  });

  const BOTH = flags(["hygiene", "frontend", "backend"]);
  const broken = [
    ["select gave no outputs", "both", (n) => (n.select.outputs = {})],
    ["no kind", "both", (n) => delete n.select.outputs.kind],
    ["an unknown kind", "both", (n) => (n.select.outputs.kind = "all")],
    ...FLAGS.flatMap((name) => [
      [`output ${name} is missing`, "both", (n) => delete n.select.outputs[name]],
      [`output ${name} is empty`, "both", (n) => (n.select.outputs[name] = "")],
      [`output ${name} is not true or false`, "both", (n) => (n.select.outputs[name] = "True")],
    ]),
    ["kind main on a pull request", "both", (n) => (n.select.outputs.kind = "main")],
    ["a missing job", "both", (n) => delete n.hygiene],
    ["an unknown job", "both", (n) => (n.lint = { result: "success" })],
  ];
  for (const [what, kind, mutate] of broken) {
    test(`verdict: ${what} -> red`, () => {
      const n = needs(kind, BOTH);
      mutate(n);
      assert.equal(verdict({ ...pull, needs: n }).ok, false);
    });
  }

  // [kind of the event's run, the flag to flip, its new value]: the job results follow the flag, so only the rule that
  // a kind allows certain outputs can turn these red.
  const DISALLOWED = [
    ["docs", "docs", false],
    ...["hygiene", "frontend", "backend", "browser", "prod_build", "part", "sweep"].map((n) => [
      "docs",
      n,
      true,
    ]),
    ["frontend", "frontend", false],
    ["frontend", "hygiene", false],
    ["frontend", "docs", true],
    ["frontend", "browser", true],
    ["frontend", "sweep", true],
    ["backend", "backend", false],
    ["backend", "browser", true],
    ["both", "frontend", false],
    ["both", "backend", false],
    ["both", "sweep", true],
    ["full-test", "browser", false],
    ["full-test", "prod_build", false],
    ["full-test", "frontend", false],
    ["full-test", "backend", false],
    ["full-test", "part", true],
    ["full-test", "sweep", true],
    ["rc", "sweep", false],
    ["rc", "browser", false],
    ["rc", "part", true],
    ["main", "frontend", false],
    ["main", "backend", false],
    ["main", "browser", true],
    ["main", "prod_build", true],
    ["main", "part", true],
    ["main", "sweep", true],
  ];
  for (const [kind, name, value] of DISALLOWED) {
    test(`verdict: ${kind} with ${name}=${value} -> red`, () => {
      const [, base] = rows().find(([k]) => k === kind);
      const v = verdict({ ...where(kind), needs: needs(kind, { ...base, [name]: value }) });
      assert.equal(v.ok, false);
    });
  }

  test("verdict: kind and event that disagree -> red", () => {
    assert.equal(verdict({ ...main, needs: needs("both", BOTH) }).ok, false);
    assert.equal(verdict({ ...pull, needs: needs("main", BOTH) }).ok, false);
  });

  test("verdict: a part without files or groups -> red", () => {
    const f = flags(["hygiene", "frontend", "part"]);
    for (const [name, value] of [
      ["part_files", ""],
      ["part_shards", ""],
      ["part_shards", "[]"],
    ]) {
      const n = needs("frontend", f);
      n.select.outputs[name] = value;
      assert.equal(verdict({ ...pull, needs: n }).ok, false, `${name}=${value}`);
    }
  });

  // A shard step given files runs only those, so `e2e` would shrink without a red job.
  test("verdict: files or groups without a part -> red", () => {
    const [, full] = rows().find(([kind]) => kind === "full-test");
    for (const [name, value] of [
      ["part_files", '["a.spec.ts"]'],
      ["part_shards", "[1]"],
    ]) {
      const n = needs("full-test", full);
      n.select.outputs[name] = value;
      assert.equal(verdict({ ...pull, needs: n }).ok, false, `${name}=${value}`);
    }
  });

  test("verdict: reuse claimed off a main push, or without its ids -> red", () => {
    const n = needs("main", BOTH, true);
    assert.match(verdict({ ...main, ref: "refs/heads/x", needs: n }).problems.join(), /not a push/);
    delete n.reuse.outputs.run_id;
    assert.match(verdict({ ...main, needs: n }).problems.join(), /numeric/);
  });
}
