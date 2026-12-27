// `ci-complete`'s verdict over `toJSON(needs)` (design D6): exactly the jobs the decision allows were skipped, and every
// other job succeeded.
export const GATED_JOBS = [
  "frontend",
  "frontend-jest",
  "backend",
  "e2e",
  "e2e-prod-build",
  "docker-image",
];
export const KEPT_JOBS = ["reuse", "security", "backend-compile", "main-caches"];

const allowed = (id, reused) => {
  if (GATED_JOBS.includes(id)) return reused ? ["skipped"] : ["success"];
  if (reused) return ["success"];
  if (id === "reuse") return ["success", "skipped"];
  return id === "main-caches" ? ["skipped"] : ["success"];
};

export function verdict({ needs, eventName, ref, repository }) {
  const problems = [];
  const outputs = needs?.reuse?.outputs ?? {};
  const reused = outputs.reuse === "true";
  if (reused && (eventName !== "push" || ref !== "refs/heads/main"))
    problems.push("a reuse answer on a run that is not a push to main");
  if (reused && !(/^\d+$/.test(outputs.pr) && /^\d+$/.test(outputs.run_id)))
    problems.push("a reuse answer without a numeric PR number and run id");
  const known = [...GATED_JOBS, ...KEPT_JOBS];
  for (const id of Object.keys(needs ?? {}))
    if (!known.includes(id)) problems.push(`unknown job ${id}`);
  for (const id of known) {
    const result = needs?.[id]?.result;
    if (result === undefined) problems.push(`missing job ${id}`);
    else if (!allowed(id, reused).includes(result))
      problems.push(`${id} is ${result}, not ${allowed(id, reused).join(" or ")}`);
  }
  const ok = problems.length === 0;
  let summary = ok ? "Every CI job ran and succeeded." : "CI is red.";
  if (ok && reused) {
    const url = `https://github.com/${repository}/actions/runs/${outputs.run_id}`;
    summary = `Reused the result of PR #${outputs.pr}, which tested this exact tree: ${url}`;
  }
  return { ok, reused, problems, summary };
}
