// The few Linear calls of the ticket step (HEL-2306); every query is here. Errors hold the HTTP status and at most
// Linear's error code: never the key, a header or a reply body.
export const ENDPOINT = "https://api.linear.app/graphql";

const FIELDS =
  "id identifier url title description createdAt completedAt canceledAt archivedAt state { type }";

export const QUERIES = {
  context: `query Context($team: String!, $labels: [String!]!, $project: String!) {
    teams(filter: { key: { eq: $team } }) { nodes { id } }
    issueLabels(first: 50, filter: { name: { in: $labels } }) { nodes { id name team { key } } }
    projects(first: 10, filter: { name: { eq: $project } }) { nodes { id } }
  }`,
  holding: `query Holding($team: String!, $text: String!) {
    issues(first: 50, includeArchived: true, filter: {
      team: { key: { eq: $team } }
      or: [{ description: { contains: $text } }, { comments: { some: { body: { contains: $text } } } }]
    }) { nodes { ${FIELDS} comments(filter: { body: { contains: $text } }) { nodes { body } } } }
  }`,
  open: `query Open($team: String!, $after: String) {
    issues(first: 100, after: $after, filter: {
      team: { key: { eq: $team } }
      state: { type: { nin: ["completed", "canceled", "duplicate"] } }
    }) { nodes { ${FIELDS} } pageInfo { hasNextPage endCursor } }
  }`,
  create: `mutation Create($input: IssueCreateInput!) {
    issueCreate(input: $input) { success issue { id identifier url } }
  }`,
  comment: `mutation Comment($input: CommentCreateInput!) {
    commentCreate(input: $input) { success }
  }`,
};

export const TEAM = "HEL";
const ATTEMPTS = 3;
const OPEN_PAGES = 30;

const codeOf = (body) => {
  const code = body?.errors?.[0]?.extensions?.code;
  return typeof code === "string" && /^[A-Za-z_]{1,40}$/.test(code) ? code : null;
};

function failure(status, body) {
  const code = codeOf(body);
  const detail = [status && `HTTP ${status}`, code].filter(Boolean).join(", ");
  if (status === 429 || status >= 500 || code === "RATELIMITED")
    return { retry: true, message: `Linear could not be reached (${detail})` };
  const key = status === 401 || status === 403 || code === "AUTHENTICATION_ERROR";
  return { retry: false, message: `Linear refused the ${key ? "key" : "request"} (${detail})` };
}

export function createLinear({
  key,
  endpoint = ENDPOINT,
  fetchImpl = fetch,
  sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  timeoutMs = 10000,
}) {
  async function send(query, variables) {
    let res;
    let body = null;
    try {
      res = await fetchImpl(endpoint, {
        method: "POST",
        headers: { "content-type": "application/json", authorization: key },
        body: JSON.stringify({ query, variables }),
        signal: AbortSignal.timeout(timeoutMs),
        redirect: "error",
      });
      body = await res.json().catch(() => null);
    } catch {
      return { retry: true, message: "Linear could not be reached (network error)" };
    }
    // A 200 whose body never arrived whole says nothing about the request: the write may well have happened.
    if (res.ok && !body)
      return { retry: true, message: "Linear could not be reached (the reply was cut off)" };
    if (res.ok && body.data && !body.errors) return { data: body.data };
    return failure(res.status, body);
  }

  /**
   * `done` is for writes: an answer that got lost may still have been applied, so before sending again (and before
   * giving up) it looks the write up and returns what it found instead.
   */
  async function request(query, variables, done) {
    let last;
    for (let attempt = 1; attempt <= ATTEMPTS; attempt += 1) {
      last = await send(query, variables);
      if (last.data) return last.data;
      if (!last.retry) break;
      if (attempt < ATTEMPTS) await sleep(2000 * attempt);
      if (done && (await done())) return null;
    }
    throw new Error(last.message);
  }

  const holding = async (text) =>
    (await request(QUERIES.holding, { team: TEAM, text })).issues.nodes;

  return {
    holding,
    async context(labels, project) {
      const data = await request(QUERIES.context, { team: TEAM, labels, project });
      return {
        teamId: data.teams.nodes[0]?.id,
        // A label of another team can share a name.
        labels: data.issueLabels.nodes.filter((l) => !l.team || l.team.key === TEAM),
        projectId: data.projects.nodes[0]?.id,
      };
    },
    async openTickets() {
      const all = [];
      let after = null;
      for (let page = 1; page <= OPEN_PAGES; page += 1) {
        const { issues } = await request(QUERIES.open, { team: TEAM, after });
        all.push(...issues.nodes);
        if (!issues.pageInfo.hasNextPage) return all;
        after = issues.pageInfo.endCursor;
      }
      throw new Error(`more than ${OPEN_PAGES * 100} open tickets; not all were read`);
    },
    /** `text` finds the write again; `matches` rules out a ticket that only happens to contain it. */
    async createIssue(input, text, matches = () => true) {
      let found;
      const data = await request(QUERIES.create, { input }, async () => {
        found = (await holding(text)).find((t) => isFresh(t, input) && matches(t));
        return found;
      });
      if (!data) return found;
      if (!data.issueCreate.success) throw new Error("Linear did not create the ticket");
      return data.issueCreate.issue;
    },
    async addComment(issueId, body, text, matches = () => true) {
      const data = await request(QUERIES.comment, { input: { issueId, body } }, async () =>
        (await holding(text)).some((t) => t.id === issueId && matches(t)),
      );
      if (data && !data.commentCreate.success) throw new Error("Linear did not add the comment");
    },
  };
}

/** A closed ticket with the same mark is an older one, not the one just sent. */
const isFresh = (t, input) =>
  t.title === input.title && !["completed", "canceled", "duplicate"].includes(t.state.type);
