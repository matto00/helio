// Whether a push to main may reuse a PR run's result (HEL-2294, design D2). Each rule returns null when it holds and a
// reason when it does not; a thrown error is doubt. Reuse needs every rule to hold.
import { createFacts, isSha, need } from "./facts.mjs";
import { jobListProblem } from "./workflow.mjs";

const RETARGETS = ["base_ref_changed", "automatic_base_change_succeeded"];
const CI_PATHS = /^(\.github\/|scripts\/|package\.json$)/;
const FILE_CAP = 300;

function r1({ input }) {
  const value = input.switchValue ?? "";
  return value === "" || value === "on" ? null : "reuse is switched off (HELIO_CI_REUSE)";
}

function r2({ input }) {
  if (input.eventName !== "push") return `the event is ${input.eventName}, not push`;
  if (input.ref !== "refs/heads/main") return `the ref is ${input.ref}, not main`;
  if (input.forced !== "false") return "the push was forced, or that is unknown";
  if (input.runAttempt !== "1") return `this is run attempt ${input.runAttempt}: run everything`;
  return null;
}

async function r3(facts) {
  const merged = await facts.mergedPulls();
  if (merged.length === 0) return "no merged pull request for the pushed commit";
  if (merged.length > 1) return `${merged.length} merged pull requests claim the pushed commit`;
  const { base, head } = merged[0];
  if (base?.ref !== "main") return `the pull request's base is ${base?.ref}`;
  const repo = facts.input.repository;
  if (base.repo?.full_name !== repo || head?.repo?.full_name !== repo)
    return "the pull request comes from another repository";
  return null;
}

async function r4(facts) {
  const { number } = await facts.pr();
  // GitHub runs an upper PR of a stack as if it targeted the stack's base, so the tree proof does not hold (design D10).
  const record = await facts.record();
  if (record?.number !== number) return "the pull request's own record is unreadable";
  if (record.stack !== undefined && record.stack !== null) return `#${number} is part of a stack`;
  const fromBranch = await facts.branchPulls();
  if (fromBranch.length !== 1 || fromBranch[0].number !== number)
    return `#${number} is not the only pull request ever opened from its branch`;
  const events = await facts.events();
  if (events.some((e) => typeof e.event !== "string")) return "an issue event has no name";
  const moved = events.find((e) => RETARGETS.includes(e.event));
  return moved ? `#${number}'s base was changed (${moved.event})` : null;
}

async function r5(facts) {
  const compare = await facts.headCompare();
  return compare?.behind_by === 0
    ? null
    : "main's previous tip is not contained in the PR head, so the tested tree is unknown";
}

async function r6(facts) {
  const run = await facts.run();
  const tested = run.head_commit?.tree_id;
  if (!isSha(tested)) return "the run record has no tree";
  return (await facts.tree()) === tested ? null : "the pushed tree differs from the tested tree";
}

async function r7(facts) {
  const files = (await facts.mergeCompare())?.files;
  if (!Array.isArray(files)) return "the comparison has no file list";
  if (files.length >= FILE_CAP) return `${files.length} changed files: the list may be truncated`;
  for (const file of files) {
    need(file.filename, "file name in the comparison");
    const hit = [file.filename, file.previous_filename].find((name) => name && CI_PATHS.test(name));
    if (hit) return `the merge changes ${hit}`;
  }
  return null;
}

async function r8(facts) {
  const run = await facts.run();
  if (run.status !== "completed")
    return `run ${run.id} is ${run.status} (it can still be finishing just after its ci-complete turned green)`;
  return run.conclusion === "success" ? null : `run ${run.id} concluded ${run.conclusion}`;
}

async function r9(facts) {
  return jobListProblem(facts.input.ciYaml, await facts.selection(), await facts.jobs());
}

// HEL-2334 D7: a suite the PR run left out did not change, so its last result on main still stands. That chain holds
// only while every tip was green; a tip that is not makes this push run everything, which starts a new chain.
async function r11(facts) {
  const { frontend, backend } = await facts.selection();
  if (frontend && backend) return null;
  const left = [!frontend && "frontend", !backend && "backend"].filter(Boolean).join(" and ");
  const previous = await facts.previousRun();
  const state = !previous
    ? "has no CI run"
    : previous.status !== "completed"
      ? `is still ${previous.status}`
      : previous.conclusion !== "success" && `concluded ${previous.conclusion}`;
  return state ? `the PR run left out ${left} and main's previous tip ${state}` : null;
}

// Read from the pushed tree, not from the changed files: an unarchived change from an earlier merge must keep main's own
// `check:openspec` running (it reads origin/main, which a PR checkout does not have).
async function r10(facts) {
  const entry = (await facts.openspecChanges()).find((e) => e.path !== "archive");
  return entry ? `main holds an unarchived OpenSpec change ${entry.path}` : null;
}

// Cheapest first; the decision is the first rule that does not hold.
export const RULES = [r1, r2, r3, r4, r5, r7, r10, r8, r6, r9, r11].map((check) => ({
  id: check.name.toUpperCase(),
  check,
}));

const oneLine = (text) => String(text).replace(/\s+/g, " ").slice(0, 300);

/**
 * `all` evaluates every rule even after one has failed (the probe, to exercise every record). `rules` is the selftest's
 * seam for removing one rule; the CLI never passes it.
 */
export async function decide(input, client, { rules = RULES, all = false, sleep } = {}) {
  const facts = createFacts(
    input,
    client,
    sleep ?? ((ms) => new Promise((resolve) => setTimeout(resolve, ms))),
  );
  const results = [];
  const attempt = async (id, check) => {
    let reason;
    try {
      reason = await check(facts);
    } catch (e) {
      reason = `doubt: ${e.message}`;
    }
    results.push({ id, reason: reason === null ? null : oneLine(reason) });
    return reason === null;
  };
  for (const { id, check } of rules) {
    if (!(await attempt(id, check)) && !all) break;
  }
  let failed = results.find((r) => r.reason !== null);
  let pr;
  let runId;
  if (!failed) {
    try {
      pr = (await facts.pr()).number;
      runId = (await facts.run()).id;
      if (!Number.isInteger(pr) || !Number.isInteger(runId)) throw new Error("ids are not numbers");
    } catch (e) {
      failed = { id: "result", reason: oneLine(`doubt: ${e.message}`) };
    }
  }
  if (failed) {
    return { reuse: false, rule: failed.id, reason: `${failed.id}: ${failed.reason}`, results };
  }
  const reason = `every rule holds: PR #${pr}, run ${runId}`;
  return { reuse: true, rule: null, reason, pr, runId, results };
}
