// The records the rules read, each fetched once. Only run, job, pull request, issue event, commit, tree and compare
// records are used: GitHub writes them, a pull request cannot. Anything missing or possibly truncated throws.
export const WORKFLOW_PATH = ".github/workflows/ci.yml";
const PAGE = 100;
const LAG_STEP_MS = 10000;
const LAG_LIMIT_MS = 60000;

export const isSha = (v) => typeof v === "string" && /^[0-9a-f]{40}$/.test(v) && !/^0+$/.test(v);

export function need(value, what) {
  if (value === undefined || value === null || value === "") throw new Error(`no ${what}`);
  return value;
}

const sha = (value, what) => {
  if (!isSha(value)) throw new Error(`${what} is not a commit or tree sha`);
  return value;
};

function list(value, what) {
  if (!Array.isArray(value)) throw new Error(`${what} is not a list`);
  if (value.length >= PAGE) throw new Error(`truncated: a full page of ${what}`);
  return value;
}

function once(load) {
  let promise;
  return () => (promise ??= load());
}

export function createFacts(input, client, sleep) {
  const M = () => sha(input.sha, "the pushed sha");
  const P = () => sha(input.before, "the push's before");

  const pulls = once(async () => {
    const path = `commits/${M()}/pulls?per_page=${PAGE}`;
    // The list can lag the push: only an EMPTY list is asked again.
    for (let waited = 0; ; waited += LAG_STEP_MS) {
      const found = list(await client.get(path), "pull requests for the commit");
      if (found.length > 0 || waited >= LAG_LIMIT_MS) return found;
      await sleep(LAG_STEP_MS);
    }
  });
  const mergedPulls = once(async () =>
    (await pulls()).filter((p) => p.merge_commit_sha === M() && p.merged_at),
  );
  const pr = once(async () => {
    const found = (await mergedPulls())[0] ?? (await pulls())[0];
    if (!found) throw new Error("no merged pull request for the pushed commit");
    need(found.number, "pull request number");
    need(found.head?.ref, "head branch");
    sha(found.head?.sha, "the head sha");
    return found;
  });

  // The PR's own record: the `commits/<sha>/pulls` entry may omit `stack`.
  const record = once(async () => client.get(`pulls/${(await pr()).number}`));
  const branchPulls = once(async () => {
    const owner = input.repository.split("/")[0];
    const head = encodeURIComponent(`${owner}:${(await pr()).head.ref}`);
    return list(
      await client.get(`pulls?head=${head}&state=all&per_page=${PAGE}`),
      "pull requests from the branch",
    );
  });
  const events = once(async () => {
    const { number } = await pr();
    return list(await client.get(`issues/${number}/events?per_page=${PAGE}`), "issue events");
  });

  // `per_page=1` pages the commits only; the file list is complete up to GitHub's 300-file cap.
  const compare = async (base, head) => client.get(`compare/${base}...${head}?per_page=1`);
  const headCompare = once(async () => compare(P(), (await pr()).head.sha));
  const mergeCompare = once(async () => compare(P(), M()));

  const tree = once(async () =>
    sha((await client.get(`git/commits/${M()}`))?.tree?.sha, "the pushed commit's tree"),
  );

  async function entries(treeSha, what) {
    const answer = await client.get(`git/trees/${treeSha}`);
    if (answer?.truncated !== false || !Array.isArray(answer.tree))
      throw new Error(`truncated or unreadable tree: ${what}`);
    return answer.tree;
  }

  async function subtree(parent, name, what) {
    const entry = parent.find((e) => e.path === name);
    if (entry?.type !== "tree") throw new Error(`${what} is not a directory in the pushed tree`);
    return entries(sha(entry.sha, what), what);
  }

  const openspecChanges = once(async () => {
    const root = await entries(await tree(), "root");
    const openspec = await subtree(root, "openspec", "openspec");
    return subtree(openspec, "changes", "openspec/changes");
  });

  const run = once(async () => {
    const { head } = await pr();
    const answer = await client.get(
      `actions/workflows/ci.yml/runs?head_sha=${head.sha}&event=pull_request&per_page=${PAGE}`,
    );
    const runs = list(answer?.workflow_runs, "workflow runs");
    if (answer.total_count !== runs.length) throw new Error("truncated run list");
    const newest = runs
      .filter(
        (r) =>
          r.path === WORKFLOW_PATH &&
          r.event === "pull_request" &&
          r.head_sha === head.sha &&
          r.head_branch === head.ref &&
          r.head_repository?.full_name === input.repository,
      )
      .sort((a, b) => b.id - a.id)[0];
    if (!newest) throw new Error("no pull_request run of ci.yml for the PR head");
    need(newest.id, "run id");
    return newest;
  });

  const jobs = once(async () => {
    const { id } = await run();
    const answer = await client.get(`actions/runs/${id}/jobs?filter=latest&per_page=${PAGE}`);
    const found = list(answer?.jobs, "jobs (truncated job list)");
    if (answer.total_count !== found.length) throw new Error("truncated job list");
    return found;
  });

  return {
    input,
    mergedPulls,
    pr,
    record,
    branchPulls,
    events,
    headCompare,
    mergeCompare,
    tree,
    openspecChanges,
    run,
    jobs,
  };
}
