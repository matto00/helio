// HEL-2076: proves check-jest-shards.mjs fails for every way the jest shard partition can break, and passes a clean one.
// Pure inputs only (no jest, no ci.yml read): the real run is `npm run check:jest-shards`.
import { parseCiPlan, assertExactOnce, assertShardArgs } from "./check-jest-shards.mjs";

const failures = [];
const expect = (name, cond) => {
  if (!cond) failures.push(name);
  console.log(`${cond ? "ok  " : "FAIL"} ${name}`);
};

const ci = ({
  shard = "[1, 2, 3]",
  template = "${{ matrix.shard }}/3",
  job = "frontend-jest",
} = {}) => `
jobs:
  ${job}:
    runs-on: ubuntu-latest
    strategy:
      matrix:
        shard: ${shard}
    steps:
      - run: npm ci
      - run: npm test
        env:
          HELIO_JEST_SHARD: ${template}
`;
const noMatrix = `
jobs:
  frontend-jest:
    runs-on: ubuntu-latest
    steps:
      - run: npm test
        env:
          HELIO_JEST_SHARD: \${{ matrix.shard }}/3
`;

// --- ci.yml plan -----------------------------------------------------------------------------------------------
{
  const p = parseCiPlan(ci());
  expect("clean ci plan: no errors, 3 shards", p.errors.length === 0 && p.count === 3);
  const j = parseCiPlan(ci({ template: "${{ matrix.shard }}/${{ strategy.job-total }}" }));
  expect("job-total denominator is accepted", j.errors.length === 0 && j.count === 3);
  expect(
    "denominator mismatch (/2 with 3 legs) is reported",
    parseCiPlan(ci({ template: "${{ matrix.shard }}/2" })).errors.length > 0,
  );
  expect(
    "non-contiguous matrix [1, 3] is reported",
    parseCiPlan(ci({ shard: "[1, 3]", template: "${{ matrix.shard }}/2" })).errors.length > 0,
  );
  expect(
    "matrix starting at 0 is reported",
    parseCiPlan(ci({ shard: "[0, 1, 2]" })).errors.length > 0,
  );
  expect(
    "single-leg matrix is reported",
    parseCiPlan(ci({ shard: "[1]", template: "${{ matrix.shard }}/1" })).errors.length > 0,
  );
  expect("missing matrix is reported", parseCiPlan(noMatrix).errors.length > 0);
  expect(
    "missing frontend-jest job is reported",
    parseCiPlan(ci({ job: "other" })).errors.length > 0,
  );
  expect(
    "wrong template shape is reported",
    parseCiPlan(ci({ template: "1/3" })).errors.length > 0,
  );
}

// --- exact-once partition ----------------------------------------------------------------------------------------
const full = ["a.test.ts", "b.test.ts", "c.test.ts", "d.test.ts", "e.test.ts", "f.test.ts"];
const clean = [
  ["a.test.ts", "d.test.ts"],
  ["b.test.ts", "e.test.ts"],
  ["c.test.ts", "f.test.ts"],
];
{
  expect("clean partition passes", assertExactOnce(full, clean, "frontend").length === 0);

  const dropped = [["a.test.ts"], clean[1], clean[2]];
  const e1 = assertExactOnce(full, dropped, "frontend");
  expect(
    "dropped file is reported by name",
    e1.some((e) => e.includes("d.test.ts")),
  );

  const dup = [clean[0], ["b.test.ts", "e.test.ts", "a.test.ts"], clean[2]];
  const e2 = assertExactOnce(full, dup, "frontend");
  expect(
    "duplicated file is reported naming both shards",
    e2.some((e) => e.includes("a.test.ts") && e.includes("1") && e.includes("2")),
  );

  const extra = [clean[0], clean[1], ["c.test.ts", "f.test.ts", "zzz.test.ts"]];
  expect(
    "extra file is reported by name",
    assertExactOnce(full, extra, "frontend").some((e) => e.includes("zzz.test.ts")),
  );

  const empty = [full, [], []];
  expect(
    "empty shard is reported",
    assertExactOnce(full, empty, "frontend").some((e) => /empty/i.test(e)),
  );

  expect("empty full list is reported", assertExactOnce([], [[], [], []], "frontend").length > 0);
}

// --- wrapper commands carry --shard on every suite -----------------------------------------------------------------
{
  const good = [
    { cmd: "jest", args: ["--shard=2/3"] },
    { cmd: "npm", args: ["--prefix", "frontend", "test", "--", "--shard=2/3"] },
  ];
  expect("both commands sharded passes", assertShardArgs(2, 3, good).length === 0);
  const oneMissing = [good[0], { cmd: "npm", args: ["--prefix", "frontend", "test"] }];
  expect("a suite missing --shard is reported", assertShardArgs(2, 3, oneMissing).length > 0);
  const wrong = [{ cmd: "jest", args: ["--shard=1/3"] }, good[1]];
  expect("a wrong shard value is reported", assertShardArgs(2, 3, wrong).length > 0);
  expect("a wrong command count is reported", assertShardArgs(2, 3, [good[0]]).length > 0);
}

if (failures.length) {
  console.error(`\n${failures.length} selftest case(s) failed:\n- ${failures.join("\n- ")}`);
  process.exit(1);
}
console.log("\ncheck-jest-shards selftest passed");
