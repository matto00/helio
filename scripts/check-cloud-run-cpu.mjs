#!/usr/bin/env node
// HEL-1245: the backend's in-process timers (scheduler tick, auto-run debounce,
// rollups) need CPU between requests. Cloud Run's default request-based CPU
// allocation freezes the container, which surfaced as intermittent
// `Response entity was not subscribed after 1 second` on scheduled REST runs.
// Fails if either deploy path loses `--no-cpu-throttling` (matched as a whole
// token inside the real `flags:` value / `gcloud run deploy` invocation --
// comments never count) or carries the positive `--cpu-throttling`.
// HEL-1709: the inverse rule for the MCP service: infra/deploy-mcp.sh must NOT pass
// `--no-cpu-throttling` (helio-mcp does no work between requests, so the default
// request-based CPU allocation is correct and cheaper). A missing file or one with no
// non-comment `gcloud run deploy` invocation fails too, never a vacuous pass.
//
// HEL-1961: both backend deploy paths must carry exactly one `--memory=3Gi` (the default-read pool of 384 MB and body pool of 256 MB are sized
// against the 1,536 MB heap a 3 GiB container gives at MaxRAMPercentage=50), and the two values must be equal, so the pool never ships on a
// container that cannot hold it through the path that actually deploys.
// HEL-578: the container is 3 GiB, not 2, so the other half holds the Parquet child JVM. The memory and the Dockerfile's
// MaxRAMPercentage must move together: memory x percentage must stay the 1,536 MiB heap those budgets assume, so neither can
// change alone.
//
// Usage: node check-cloud-run-cpu.mjs [repoRoot]

import { existsSync, readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const NO_THROTTLE = "--no-cpu-throttling";
const THROTTLE = "--cpu-throttling";
const MEMORY = "--memory=3Gi";
/** The heap, in MiB, the read budgets in SourceReadLimits / RunLimits / DraftPreviewConfig assume. */
const HEAP_MIB = 1536;

/** The `--memory=` tokens of a flag list. */
function memoryTokens(tokens) {
  return tokens.filter((t) => t.startsWith("--memory="));
}

function verdict(label, tokens) {
  const problems = [];
  if (!tokens.includes(NO_THROTTLE)) problems.push(`${label}: missing ${NO_THROTTLE}`);
  if (tokens.includes(THROTTLE)) problems.push(`${label}: must not pass ${THROTTLE}`);
  const memory = memoryTokens(tokens);
  if (memory.length === 0) problems.push(`${label}: missing ${MEMORY}`);
  else if (memory.length > 1)
    problems.push(`${label}: more than one --memory flag (${memory.join(", ")})`);
  else if (memory[0] !== MEMORY)
    problems.push(`${label}: --memory must be 3Gi (found ${memory[0].slice("--memory=".length)})`);
  return problems;
}

/** Check the CD workflow text: the non-comment `flags:` value(s). */
function workflowFlagValues(text) {
  const values = [];
  for (const line of text.split("\n")) {
    if (/^\s*#/.test(line)) continue;
    const m = line.match(/^\s*flags:\s*(.*)$/);
    if (m) values.push(m[1].replace(/^["']|["']\s*$/g, ""));
  }
  return values;
}

export function checkWorkflow(text) {
  const label = ".github/workflows/cd-backend.yml";
  const values = workflowFlagValues(text);
  if (values.length === 0) return [`${label}: no flags: value found`];
  return values.flatMap((v) => verdict(label, v.split(/\s+/)));
}

/** The (backslash-continued) non-comment `gcloud run deploy` command as tokens, or null. */
function deployCommandTokens(text) {
  const lines = text.split("\n");
  const start = lines.findIndex((l) => !/^\s*#/.test(l) && /gcloud\s+run\s+deploy\b/.test(l));
  if (start === -1) return null;
  let cmd = "";
  for (let i = start; i < lines.length; i++) {
    const l = lines[i].replace(/\s+$/, "");
    if (l.endsWith("\\")) cmd += ` ${l.slice(0, -1)}`;
    else {
      cmd += ` ${l}`;
      break;
    }
  }
  return cmd.trim().split(/\s+/);
}

/** Check the deploy script text: the (backslash-continued) `gcloud run deploy` command. */
export function checkDeployScript(text) {
  const label = "infra/deploy-backend.sh";
  const tokens = deployCommandTokens(text);
  if (tokens === null) return [`${label}: no gcloud run deploy invocation found`];
  return verdict(label, tokens);
}

/** HEL-1709: the MCP service's deploy script must NOT carry `--no-cpu-throttling`. */
export function checkMcpDeployScript(text) {
  const label = "infra/deploy-mcp.sh";
  const tokens = deployCommandTokens(text);
  if (tokens === null) return [`${label}: no gcloud run deploy invocation found`];
  return tokens.includes(NO_THROTTLE)
    ? [`${label}: must not pass ${NO_THROTTLE} (the MCP service is request-driven)`]
    : [];
}

/** HEL-1709: read and check infra/deploy-mcp.sh under `root`; a missing file is a failure. */
export function checkMcpDeployFile(root) {
  const path = join(root, "infra/deploy-mcp.sh");
  if (!existsSync(path)) return ["infra/deploy-mcp.sh: file not found"];
  return checkMcpDeployScript(readFileSync(path, "utf8"));
}

/** HEL-1961: the memory the CD workflow and the deploy script pass must be the same value. */
export function checkMemoryParity(workflowText, scriptText) {
  const wfFlags = workflowFlagValues(workflowText).flatMap((v) => v.split(/\s+/));
  const scriptTokens = deployCommandTokens(scriptText) ?? [];
  const a = memoryTokens(wfFlags)[0];
  const b = memoryTokens(scriptTokens)[0];
  return a !== undefined && b !== undefined && a !== b
    ? [
        `memory differs between .github/workflows/cd-backend.yml (${a}) and infra/deploy-backend.sh (${b})`,
      ]
    : [];
}

/** A `--memory=` value (`3Gi`, `512Mi`) in MiB, or null. */
function memoryMib(value) {
  const m = value.match(/^(\d+(?:\.\d+)?)(Gi|Mi)$/);
  return m === null ? null : Number(m[1]) * (m[2] === "Gi" ? 1024 : 1);
}

/** HEL-578: the container memory the workflow passes times the Dockerfile's MaxRAMPercentage must be the 1,536 MiB heap. */
export function checkHeap(workflowText, dockerfileText) {
  const flags = workflowFlagValues(workflowText).flatMap((v) => v.split(/\s+/));
  const memory = memoryTokens(flags)[0];
  const pct = dockerfileText.match(/^\s*"-XX:MaxRAMPercentage=(\d+(?:\.\d+)?)"/m);
  if (memory === undefined)
    return [".github/workflows/cd-backend.yml: no --memory to check the heap against"];
  if (pct === null) return ["Dockerfile: no -XX:MaxRAMPercentage in the ENTRYPOINT"];
  const mib = memoryMib(memory.slice("--memory=".length));
  if (mib === null) return [`.github/workflows/cd-backend.yml: cannot read ${memory}`];
  const heap = (mib * Number(pct[1])) / 100;
  return heap === HEAP_MIB
    ? []
    : [
        `heap is ${heap} MiB (${memory} x MaxRAMPercentage=${pct[1]}), not ${HEAP_MIB} MiB: the memory and the percentage must change together`,
      ];
}

export function check(root) {
  const workflowText = readFileSync(join(root, ".github/workflows/cd-backend.yml"), "utf8");
  const scriptText = readFileSync(join(root, "infra/deploy-backend.sh"), "utf8");
  const dockerfileText = readFileSync(join(root, "Dockerfile"), "utf8");
  return [
    ...checkWorkflow(workflowText),
    ...checkDeployScript(scriptText),
    ...checkMemoryParity(workflowText, scriptText),
    ...checkHeap(workflowText, dockerfileText),
    ...checkMcpDeployFile(root),
  ];
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const root = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..");
  const problems = check(root);
  if (problems.length) {
    console.error(
      `check-cloud-run-cpu FAILED (HEL-1245):\n${problems.map((p) => `  - ${p}`).join("\n")}`,
    );
    process.exit(1);
  }
  console.log("check-cloud-run-cpu OK");
}
