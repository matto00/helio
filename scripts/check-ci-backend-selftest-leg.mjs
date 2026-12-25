#!/usr/bin/env node
// HEL-1936 static guard: ci.yml's backend job runs the hang-diagnostics selftest on ONE leg, picked by
// `if: matrix.shard == N`. If the leg count changes and N is not updated, the selftest silently stops running (or runs
// on a middle leg). This asserts N equals the LAST (largest) value of the backend job's `shard: [..]` matrix list, and
// (HEL-2267) that the job's `max-parallel`, when present, equals the number of legs.
// Text parse, node built-ins only: runs in the CI `frontend` job next to the other ci-sbt guards (CI-only, no hook).
import { readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const STEP = /^\s*-\s*name:\s*Selftest sbt hang diagnostics/;

// Lines of the top-level `backend:` job (indent 2), up to the next job key.
function backendJob(lines) {
  const start = lines.findIndex((l) => /^ {2}backend:\s*$/.test(l));
  if (start < 0) return null;
  let end = lines.length;
  for (let i = start + 1; i < lines.length; i++) {
    if (/^ {2}[A-Za-z0-9_-]+:\s*$/.test(lines[i])) {
      end = i;
      break;
    }
  }
  return lines.slice(start, end);
}

// Returns a list of problem strings (empty = ok).
export function checkText(text) {
  const job = backendJob(text.split("\n"));
  if (!job) return ["no `backend:` job found in the workflow"];
  const matrix = job.map((l) => /^\s*shard:\s*\[([^\]]*)\]/.exec(l)).find(Boolean);
  if (!matrix) return ["the backend job has no `shard: [..]` matrix list"];
  const legs = matrix[1]
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean)
    .map(Number);
  if (legs.length === 0 || legs.some((n) => !Number.isInteger(n)))
    return [`the backend matrix shard list is not a list of integers: [${matrix[1]}]`];
  return [...selftestLegProblems(job, legs), ...maxParallelProblems(job, legs)];
}

// HEL-2267: `max-parallel` below the leg count would make legs wait for each other. Absent means unthrottled.
function maxParallelProblems(job, legs) {
  const found = job.map((l) => /^\s*max-parallel:\s*([^#]*?)\s*(?:#.*)?$/.exec(l)).find(Boolean);
  if (!found || Number(found[1]) === legs.length) return [];
  return [
    `the backend job \`max-parallel\` is ${found[1]} but the matrix has ${legs.length} legs (shard: [${legs.join(", ")}])`,
  ];
}

function selftestLegProblems(job, legs) {
  const last = Math.max(...legs);
  const stepAt = job.findIndex((l) => STEP.test(l));
  if (stepAt < 0) return ["the backend job has no `Selftest sbt hang diagnostics` step"];
  let cond = null;
  for (let i = stepAt + 1; i < job.length && !/^\s*-\s*name:/.test(job[i]); i++) {
    const m = /^\s*if:\s*matrix\.shard\s*==\s*(\d+)\s*$/.exec(job[i]);
    if (m) cond = Number(m[1]);
  }
  if (cond === null)
    return ["the `Selftest sbt hang diagnostics` step has no `if: matrix.shard == <n>` condition"];
  return cond === last
    ? []
    : [
        `the hang-diagnostics selftest runs on leg ${cond} but the last backend matrix leg is ${last} (shard: [${legs.join(", ")}])`,
      ];
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const root = join(dirname(fileURLToPath(import.meta.url)), "..");
  const file = join(root, ".github", "workflows", "ci.yml");
  const problems = checkText(readFileSync(file, "utf8"));
  if (problems.length) {
    for (const p of problems) process.stderr.write(`check-ci-backend-selftest-leg: ${p}\n`);
    process.exit(1);
  }
  process.stdout.write("check-ci-backend-selftest-leg: ok\n");
}
