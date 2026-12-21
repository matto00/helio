#!/usr/bin/env node
// Self-test for check-cloud-run-cpu.mjs. Mutates each real file independently
// and asserts on the REASON text, never on a non-zero result alone.
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  check,
  checkWorkflow,
  checkDeployScript,
  checkMcpDeployScript,
  checkMcpDeployFile,
  checkMemoryParity,
  checkHeap,
} from "./check-cloud-run-cpu.mjs";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const wf = readFileSync(join(root, ".github/workflows/cd-backend.yml"), "utf8");
const sh = readFileSync(join(root, "infra/deploy-backend.sh"), "utf8");
const mcp = readFileSync(join(root, "infra/deploy-mcp.sh"), "utf8");

let failed = 0;
function expect(name, problems, substr) {
  const ok = substr === null ? problems.length === 0 : problems.some((p) => p.includes(substr));
  console.log(`${ok ? "PASS" : "FAIL"} ${name}${ok ? "" : ` -- got ${JSON.stringify(problems)}`}`);
  if (!ok) failed++;
}

expect("control: real workflow passes", checkWorkflow(wf), null);
expect("control: real deploy script passes", checkDeployScript(sh), null);
expect("control: real MCP deploy script passes", checkMcpDeployScript(mcp), null);
expect("control: whole repo passes", check(root), null);

expect(
  "workflow: flag removed",
  checkWorkflow(wf.replaceAll(" --no-cpu-throttling", "")),
  "missing --no-cpu-throttling",
);
expect(
  "workflow: flag only in a comment does not satisfy",
  checkWorkflow(
    wf
      .replaceAll(" --no-cpu-throttling", "")
      .replace(/^(\s*)flags:/m, "$1# --no-cpu-throttling\n$1flags:"),
  ),
  "missing --no-cpu-throttling",
);
expect(
  "workflow: substring-only token rejected",
  checkWorkflow(wf.replaceAll(" --no-cpu-throttling", " --no-cpu-throttling-x")),
  "missing --no-cpu-throttling",
);
expect(
  "workflow: positive --cpu-throttling rejected",
  checkWorkflow(wf.replaceAll(" --no-cpu-throttling", " --no-cpu-throttling --cpu-throttling")),
  "must not pass --cpu-throttling",
);
expect("workflow: no flags line", checkWorkflow("name: x\n"), "no flags: value");

expect(
  "script: flag removed",
  checkDeployScript(sh.replace(/^\s*--no-cpu-throttling \\\n/m, "")),
  "missing --no-cpu-throttling",
);
expect(
  "script: flag only in a comment does not satisfy",
  checkDeployScript(
    sh.replace(/^(\s*)--no-cpu-throttling \\\n/m, "") + "\n# --no-cpu-throttling\n",
  ),
  "missing --no-cpu-throttling",
);
expect(
  "script: positive --cpu-throttling rejected",
  checkDeployScript(
    sh.replace(
      /^(\s*)--no-cpu-throttling \\\n/m,
      "$1--no-cpu-throttling \\\n$1--cpu-throttling \\\n",
    ),
  ),
  "must not pass --cpu-throttling",
);
expect("script: no deploy invocation", checkDeployScript("echo hi\n"), "no gcloud run deploy");

// HEL-1709: infra/deploy-mcp.sh must NOT carry --no-cpu-throttling (inverse of the backend rule).
expect(
  "mcp script: flag present is rejected",
  checkMcpDeployScript(
    mcp.replace(/^([ \t]*)gcloud run deploy helio-mcp \\\n/m, "$&$1  --no-cpu-throttling \\\n"),
  ),
  "must not pass --no-cpu-throttling",
);
expect("mcp script: flag absent passes", checkMcpDeployScript(mcp), null);
expect(
  "mcp script: flag only in a comment passes",
  checkMcpDeployScript(`${mcp}\n# --no-cpu-throttling\n`),
  null,
);
expect(
  "mcp script: no deploy invocation",
  checkMcpDeployScript("echo hi\n"),
  "no gcloud run deploy",
);
expect(
  "mcp script: deploy only in a comment is not a deploy",
  checkMcpDeployScript("# gcloud run deploy x --no-cpu-throttling\n"),
  "no gcloud run deploy",
);

// HEL-1961, HEL-578: both backend deploy paths carry exactly one --memory=3Gi (the 384 MB default-read pool is sized on a 1,536 MB heap), and equal.
expect("memory: real workflow carries --memory=3Gi", checkWorkflow(wf), null);
expect("memory: real deploy script carries --memory=3Gi", checkDeployScript(sh), null);
expect("memory: real paths agree", checkMemoryParity(wf, sh), null);
expect(
  "workflow: --memory removed",
  checkWorkflow(wf.replaceAll(" --memory=3Gi", "")),
  "missing --memory=3Gi",
);
expect(
  "workflow: --memory only in a comment does not satisfy",
  checkWorkflow(
    wf.replaceAll(" --memory=3Gi", "").replace(/^(\s*)flags:/m, "$1# --memory=3Gi\n$1flags:"),
  ),
  "missing --memory=3Gi",
);
expect(
  "workflow: a value other than 3Gi",
  checkWorkflow(wf.replaceAll("--memory=3Gi", "--memory=1Gi")),
  "--memory must be 3Gi",
);
expect(
  "workflow: two --memory tokens",
  checkWorkflow(wf.replaceAll(" --memory=3Gi", " --memory=3Gi --memory=3Gi")),
  "more than one --memory",
);
expect(
  "script: --memory removed",
  checkDeployScript(sh.replace(/^\s*--memory=\S+ \\\n/m, "")),
  "missing --memory=3Gi",
);
expect(
  "script: a value other than 3Gi",
  checkDeployScript(sh.replaceAll("--memory=3Gi", "--memory=1Gi")),
  "--memory must be 3Gi",
);
expect(
  "paths: mismatched memory between the workflow and the script",
  checkMemoryParity(wf, sh.replaceAll("--memory=3Gi", "--memory=1Gi")),
  "memory differs",
);

// HEL-578: memory x the Dockerfile's MaxRAMPercentage must be the 1,536 MiB heap the budgets assume; neither moves alone.
const df = readFileSync(join(root, "Dockerfile"), "utf8");
expect("heap: real memory x percentage is 1,536 MiB", checkHeap(wf, df), null);
expect(
  "heap: the percentage back at 75 with 3Gi",
  checkHeap(wf, df.replace("MaxRAMPercentage=50.0", "MaxRAMPercentage=75.0")),
  "heap is 2304 MiB",
);
expect(
  "heap: the memory back at 2Gi with 50%",
  checkHeap(wf.replaceAll("--memory=3Gi", "--memory=2Gi"), df),
  "heap is 1024 MiB",
);
expect(
  "heap: no percentage in the Dockerfile",
  checkHeap(wf, df.replace("MaxRAMPercentage=50.0", "MaxRAMPerc=50.0")),
  "no -XX:MaxRAMPercentage",
);

// File missing: a temp root with no infra/deploy-mcp.sh.
const tmp = mkdtempSync(join(tmpdir(), "check-cpu-"));
try {
  expect("mcp file: missing fails", checkMcpDeployFile(tmp), "file not found");
  mkdirSync(join(tmp, "infra"));
  writeFileSync(join(tmp, "infra/deploy-mcp.sh"), mcp);
  expect("mcp file: present passes", checkMcpDeployFile(tmp), null);
} finally {
  rmSync(tmp, { recursive: true, force: true });
}

// Backend rule unchanged: the flag removed from the backend script still fails, whatever the MCP script says.
expect(
  "backend rule unchanged: flag removed still fails alongside a passing MCP script",
  [
    ...checkDeployScript(sh.replace(/^\s*--no-cpu-throttling \\\n/m, "")),
    ...checkMcpDeployScript(mcp),
  ],
  "infra/deploy-backend.sh: missing --no-cpu-throttling",
);

if (failed) {
  console.error(`${failed} selftest case(s) failed`);
  process.exit(1);
}
console.log("check-cloud-run-cpu selftest OK");
