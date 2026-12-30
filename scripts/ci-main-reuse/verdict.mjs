// `ci-complete`'s verdict over `toJSON(needs)` (HEL-2334 D5): `select` must have answered completely and consistently,
// and then every job must be exactly `success` or `skipped` as its answer (and the reuse decision) says.
import { FIXED, FLAGS, JOB_FLAG, REUSABLE_JOBS } from "../ci-select/plan.mjs";

export const ALWAYS_JOBS = ["select", "security"];
export const PUSH_JOBS = ["reuse", "main-caches"];
export const KNOWN_JOBS = [...ALWAYS_JOBS, ...PUSH_JOBS, ...Object.keys(JOB_FLAG)];
/** The jobs every push to main runs, a reused result or not. */
export const KEPT_JOBS = [...ALWAYS_JOBS, ...PUSH_JOBS, "hygiene", "backend-compile"];

function nonEmptyList(json) {
  try {
    const list = JSON.parse(json);
    return Array.isArray(list) && list.length > 0;
  } catch {
    return false;
  }
}

/** What is wrong with `select`'s outputs for this event. */
function selectionProblems(outputs, push) {
  const { kind } = outputs;
  if (!Object.hasOwn(FIXED, kind ?? "")) return [`select gave the kind "${kind ?? ""}"`];
  const problems = [];
  if ((kind === "main") !== push)
    problems.push(`select gave the kind ${kind} on ${push ? "a push" : "a pull request"}`);
  for (const flag of FLAGS) {
    const value = outputs[flag];
    if (value !== "true" && value !== "false")
      problems.push(`select gave ${flag}="${value ?? ""}", not true or false`);
    else if (flag in FIXED[kind] && value !== String(FIXED[kind][flag]))
      problems.push(`select gave ${flag}=${value}, which the kind ${kind} does not allow`);
  }
  if (
    outputs.part === "true" &&
    !(nonEmptyList(outputs.part_files) && nonEmptyList(outputs.part_shards))
  )
    problems.push("select chose a part without its files or groups");
  // The `e2e` job reads the files too: any would shrink the whole suite without a red job.
  if (outputs.part !== "true" && (outputs.part_files || outputs.part_shards))
    problems.push("select gave files or groups without a part");
  return problems;
}

export function verdict({ needs, eventName, ref, repository }) {
  const push = eventName === "push";
  const outputs = needs?.select?.outputs ?? {};
  const reuse = needs?.reuse?.outputs ?? {};
  const reused = reuse.reuse === "true";
  const problems = selectionProblems(outputs, push);
  if (reused && (!push || ref !== "refs/heads/main"))
    problems.push("a reuse answer on a run that is not a push to main");
  if (reused && !(/^\d+$/.test(reuse.pr) && /^\d+$/.test(reuse.run_id)))
    problems.push("a reuse answer without a numeric PR number and run id");

  const expected = (id) => {
    if (ALWAYS_JOBS.includes(id)) return "success";
    if (PUSH_JOBS.includes(id)) return push ? "success" : "skipped";
    const runs = outputs[JOB_FLAG[id]] === "true" && !(reused && REUSABLE_JOBS.includes(id));
    return runs ? "success" : "skipped";
  };
  for (const id of Object.keys(needs ?? {}))
    if (!KNOWN_JOBS.includes(id)) problems.push(`unknown job ${id}`);
  for (const id of KNOWN_JOBS) {
    const result = needs?.[id]?.result;
    if (result === undefined) problems.push(`missing job ${id}`);
    else if (result !== expected(id)) problems.push(`${id} is ${result}, not ${expected(id)}`);
  }
  const ok = problems.length === 0;
  let summary = ok ? "Every selected CI job ran and succeeded." : "CI is red.";
  if (ok && reused) {
    const url = `https://github.com/${repository}/actions/runs/${reuse.run_id}`;
    summary = `Reused the result of PR #${reuse.pr}, which tested this exact tree: ${url}`;
  }
  return { ok, reused, problems, summary };
}
