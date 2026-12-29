#!/usr/bin/env node
// cut-release.sh's check (HEL-2306): the commit to release needs a green nightly browser result of its own.
//   node scripts/release/require-nightly.mjs <full commit sha>     exit 0: go on, exit 1: refuse
// SKIP_NIGHTLY_CHECK="<reason>" goes on anyway and prints what was skipped. Reads GitHub through `gh`.
import { execFileSync } from "node:child_process";
import { pathToFileURL } from "node:url";
import { commitResult, nightlyRuns, RESULT_JOB, WORKFLOW_FILE } from "../nightly/results.mjs";

const PATH = `.github/workflows/${WORKFLOW_FILE}`;
// Measured on run 52526080763: the result came 21 minutes after the start, 10 of one leg's waiting for a runner.
const HOW_LONG = "about 20 minutes, longer when runners are busy";

const run = (command, args) =>
  execFileSync(command, args, {
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
    timeout: 30000,
    maxBuffer: 1 << 26,
  });

const ghClient = {
  get: async (path) => JSON.parse(run("gh", ["api", `repos/{owner}/{repo}/${path}`])),
};

/** A commit whose own workflow has no result job yet is older than this check. */
function isOlder(sha) {
  // --full-tree: the path is read from the root whatever folder the release is started in.
  if (run("git", ["ls-tree", "--full-tree", sha, "--", PATH]).trim() === "") return true;
  // Anything may follow the name (a comment, say): "older" lets a release through, so it must be hard to get.
  const job = new RegExp(`^  ${RESULT_JOB}:(\\s|$)`, "m");
  return !job.test(run("git", ["show", `${sha}:${PATH}`]));
}

export async function nightlyAnswer(sha) {
  try {
    if (isOlder(sha))
      return { ok: true, text: `${sha} is older than this check; no nightly result is needed` };
    console.error(`==> reading the nightly results of ${sha}`);
    const { state, run: found } = await commitResult(
      ghClient,
      await nightlyRuns(ghClient, { sha }),
    );
    const link = found && (found.html_url ?? `run ${found.id}, actions/runs/${found.id}`);
    if (state === "green") return { ok: true, text: `nightly browser checks: green, ${link}` };
    const why = {
      red: `the newest result is red: ${link}`,
      running: `a run is still going: ${link}`,
      none: "no nightly run tested it (a skipped night tests nothing)",
    }[state];
    return { ok: false, text: why };
  } catch (e) {
    return {
      ok: false,
      text: `the nightly results could not be read: ${e.message.split("\n")[0]}`,
    };
  }
}

export async function main({ sha, env = process.env } = {}) {
  if (!/^[0-9a-f]{40}$/.test(sha ?? "")) {
    console.error("usage: require-nightly.mjs <full commit sha>");
    return 1;
  }
  const reason = env.SKIP_NIGHTLY_CHECK?.replace(/\s+/g, " ").trim();
  if (reason === "") {
    console.error("REFUSED: SKIP_NIGHTLY_CHECK needs a reason; unset it or write one");
    return 1;
  }
  const answer = await nightlyAnswer(sha);
  if (reason) {
    console.log(`nightly check: ${answer.text}`);
    console.log(`SKIPPED: nightly browser checks for ${sha}. Reason: ${reason}`);
    return 0;
  }
  if (answer.ok) {
    console.log(answer.text);
    return 0;
  }
  console.error(
    [
      `REFUSED: ${sha} has no green nightly browser result: ${answer.text}`,
      `Start a run:   gh workflow run ${WORKFLOW_FILE} --ref main   (${HOW_LONG})`,
      "It tests the newest commit of main: a merge before you release needs a new run.",
      'For an urgent fix: SKIP_NIGHTLY_CHECK="<reason>" scripts/release/cut-release.sh ...',
    ].join("\n"),
  );
  return 1;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href)
  process.exit(await main({ sha: process.argv[2] }));
