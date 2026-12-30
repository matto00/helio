#!/usr/bin/env node
// cut-release.sh's check (HEL-2334 D10): the commit to release must be the merge of one `rc/<version>/HEL-N` pull
// request whose newest CI run passed every test on exactly the commit's files. Reads GitHub through `gh`; anything that
// cannot be read refuses.
//   node scripts/release/require-rc.mjs <full commit sha> <vX.Y.Z>     exit 0: go on, exit 1: refuse
// SKIP_RC_CHECK="<reason>" goes on anyway and prints what was missing.
import { execFileSync } from "node:child_process";
import { pathToFileURL } from "node:url";

const RETARGETS = ["base_ref_changed", "automatic_base_change_succeeded"];
const PAGE = 100;

const run = (command, args) =>
  execFileSync(command, args, {
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
    timeout: 30000,
    maxBuffer: 1 << 26,
  });

const ghClient = {
  async get(path) {
    const route = `repos/{owner}/{repo}${path && `/${path}`}`;
    try {
      return JSON.parse(run("gh", ["api", route]));
    } catch (e) {
      const said = String(e.stderr || e.message)
        .trim()
        .split("\n")[0];
      throw new Error(`gh api ${path || "(repository)"}: ${said}`);
    }
  },
};

/** No PR ever opened from the branch may have been retargeted or stacked: its runs would have tested another base. */
async function movedProblem(client, facts) {
  for (const { number } of await facts.branchPulls()) {
    const record = await client.get(`pulls/${number}`);
    if (record?.number !== number) return `the record of #${number} is unreadable`;
    if (record.stack !== undefined && record.stack !== null) return `#${number} is part of a stack`;
    const events = await client.get(`issues/${number}/events?per_page=${PAGE}`);
    if (!Array.isArray(events) || events.length >= PAGE)
      return `the events of #${number} cannot be read completely`;
    const moved = events.find((e) => RETARGETS.includes(e.event) || typeof e.event !== "string");
    if (moved) return `#${number}'s base was changed (${moved.event})`;
  }
  return null;
}

/** {ok, text}: the green run, or why there is none. */
async function answer(sha, version, client) {
  // Loaded here, so that a checkout without `npm ci` ends in a written refusal.
  const { createFacts } = await import("../ci-main-reuse/facts.mjs");
  const { jobListProblem } = await import("../ci-main-reuse/workflow.mjs");
  const { classifyBranch } = await import("../ci-select/branch.mjs");
  const { suiteFlags } = await import("../ci-select/plan.mjs");

  const repository = (await client.get("")).full_name;
  const before = run("git", ["rev-parse", "--verify", `${sha}^1`]).trim();
  const facts = createFacts(
    { sha, before, repository },
    client,
    (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  );
  const no = (text) => ({ ok: false, text });

  const merged = await facts.mergedPulls();
  if (merged.length === 0) return no("it is not the merge commit of a pull request");
  if (merged.length > 1) return no(`${merged.length} merged pull requests claim it`);
  const { number, base, head } = merged[0];
  if (base?.ref !== "main") return no(`#${number}'s base is ${base?.ref}`);
  if (base.repo?.full_name !== repository || head?.repo?.full_name !== repository)
    return no(`#${number} comes from another repository`);
  const wanted = `rc/${version.slice(1)}/`;
  if (!head.ref.startsWith(wanted))
    return no(`#${number} is from "${head.ref}", not from an ${wanted} branch`);
  // Throws for a malformed name.
  classifyBranch(head.ref);

  const moved = await movedProblem(client, facts);
  if (moved) return no(moved);
  if ((await facts.headCompare())?.behind_by !== 0)
    return no(
      `#${number}'s head did not hold main's previous commit: main moved after its last run`,
    );
  const found = await facts.run();
  if (found.head_commit?.tree_id !== (await facts.tree()))
    return no("the commit's files differ from the tested tree");
  if (found.status !== "completed") return no(`run ${found.id} is ${found.status}`);
  if (found.conclusion !== "success") return no(`run ${found.id} concluded ${found.conclusion}`);
  // Every job the commit's own ci.yml asks of an rc run, the browser jobs included.
  const ciYaml = run("git", ["show", `${sha}:.github/workflows/ci.yml`]);
  const problem = jobListProblem(ciYaml, suiteFlags("rc", []), await facts.jobs(), {
    browserAsSelected: true,
  });
  if (problem) return no(`run ${found.id}: ${problem}`);
  return {
    ok: true,
    text: `rc checks: green, https://github.com/${repository}/actions/runs/${found.id} (#${number})`,
  };
}

export async function rcAnswer(sha, version, client = ghClient) {
  try {
    return await answer(sha, version, client);
  } catch (e) {
    return { ok: false, text: `the records could not be read: ${e.message.split("\n")[0]}` };
  }
}

const howTo = (sha, version) =>
  [
    `How to get there: from the newest main, open a pull request from rc/${version.slice(1)}/HEL-<n> (the release ticket)`,
    `that commits docs/releases/${version}.md. When every check is green, merge main into it once more, merge it, and`,
    "release before anything else is merged. If main has moved since, open a new rc/ pull request.",
    "Steps: docs/releases/README.md.",
    `For an urgent fix: SKIP_RC_CHECK="<reason>" scripts/release/cut-release.sh ...   (commit ${sha})`,
  ].join("\n");

export async function main({ sha, version, env = process.env } = {}) {
  if (!/^[0-9a-f]{40}$/.test(sha ?? "") || !/^v\d+\.\d+\.\d+$/.test(version ?? "")) {
    console.error("usage: require-rc.mjs <full commit sha> <vX.Y.Z>");
    return 1;
  }
  if (env.SKIP_NIGHTLY_CHECK !== undefined) {
    console.error(
      'REFUSED: SKIP_NIGHTLY_CHECK is gone: a release now needs a merged rc/ pull request. Unset it; for an urgent fix use SKIP_RC_CHECK="<reason>".',
    );
    return 1;
  }
  const reason = env.SKIP_RC_CHECK?.replace(/\s+/g, " ").trim();
  if (reason === "") {
    console.error("REFUSED: SKIP_RC_CHECK needs a reason; unset it or write one");
    return 1;
  }
  console.error(`==> reading the rc pull request of ${sha}`);
  const result = await rcAnswer(sha, version);
  if (reason) {
    console.log(`rc check: ${result.text}`);
    console.log(`SKIPPED: rc checks for ${sha}. Reason: ${reason}`);
    return 0;
  }
  if (result.ok) {
    console.log(result.text);
    return 0;
  }
  console.error(
    [`REFUSED: ${sha} has not passed every test: ${result.text}`, howTo(sha, version)].join("\n"),
  );
  return 1;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href)
  process.exit(await main({ sha: process.argv[2], version: process.argv[3] }));
