// A fake Linear on port 0: holds tickets, applies the few filters scripts/nightly/linear.mjs sends, records every call.
import { createServer } from "node:http";

export const KEY = "lin_api_fake_key_for_the_selftest";
const CLOSED = ["completed", "canceled", "duplicate"];

export function ticket(n, extra = {}) {
  return {
    id: `id-${n}`,
    identifier: `HEL-${n}`,
    url: `https://linear.app/x/issue/HEL-${n}`,
    title: `ticket ${n}`,
    description: "",
    createdAt: `2026-12-0${n % 9 || 9}T00:00:00.000Z`,
    completedAt: null,
    canceledAt: null,
    archivedAt: null,
    state: { type: "started" },
    comments: [],
    ...extra,
  };
}

const publicTicket = (held) => ({ ...held, comments: undefined });

function reply(world, op, vars) {
  const holds = (t, text) =>
    t.description.includes(text) || t.comments.some((c) => c.includes(text));
  if (op === "Context") {
    return {
      teams: { nodes: [{ id: "team-hel" }] },
      issueLabels: {
        nodes: world.labels
          .filter((l) => vars.labels.includes(l))
          .map((name) => ({ id: `label-${name}`, name, team: null })),
      },
      projects: { nodes: world.projects.includes(vars.project) ? [{ id: "project-1" }] : [] },
    };
  }
  if (op === "Holding")
    return {
      issues: {
        // As the query asks: the ticket, and of its comments only those holding the text.
        nodes: world.tickets
          .filter((t) => holds(t, vars.text))
          .map((t) => ({
            ...t,
            comments: {
              nodes: t.comments.filter((c) => c.includes(vars.text)).map((body) => ({ body })),
            },
          })),
      },
    };
  if (op === "Open") {
    const open = world.tickets.filter((t) => !CLOSED.includes(t.state.type) && !t.archivedAt);
    const from = Number(vars.after || 0);
    const size = world.pageSize ?? 100;
    return {
      issues: {
        nodes: open.slice(from, from + size).map(publicTicket),
        pageInfo: { hasNextPage: open.length > from + size, endCursor: String(from + size) },
      },
    };
  }
  if (op === "Create") {
    const made = ticket(900 + world.tickets.length, { ...vars.input });
    world.tickets.push(made);
    world.created.push(vars.input);
    return { issueCreate: { success: true, issue: publicTicket(made) } };
  }
  if (op === "Comment") {
    world.tickets.find((t) => t.id === vars.input.issueId).comments.push(vars.input.body);
    world.comments.push(vars.input);
    return { commentCreate: { success: true } };
  }
  throw new Error(`fake Linear: unknown operation ${op}`);
}

/**
 * `fail(op, n)` may return `{ status, body, drop, apply }` for the n-th call of an operation: `drop` cuts the
 * connection, `apply` does the write first (the lost-answer case).
 */
export async function withLinear(options, fn) {
  const world = {
    tickets: options.tickets ?? [],
    labels: options.labels ?? ["Bug", "Follow-up", "parked"],
    projects: options.projects ?? ["Helio — Platform Readiness"],
    pageSize: options.pageSize,
    created: [],
    comments: [],
    calls: [],
    auth: [],
  };
  const count = {};
  const server = createServer(async (req, res) => {
    let text = "";
    for await (const chunk of req) text += chunk;
    const { query, variables } = JSON.parse(text);
    const op = /(?:query|mutation)\s+(\w+)/.exec(query)?.[1];
    world.calls.push(op);
    world.auth.push(req.headers.authorization);
    count[op] = (count[op] ?? 0) + 1;
    const failure = options.fail?.(op, count[op]);
    if (failure?.apply) reply(world, op, variables);
    if (failure?.drop) return req.socket.destroy();
    if (failure) {
      res.writeHead(failure.status, { "content-type": "application/json" });
      // `raw` is sent as it is, so a reply can arrive cut off.
      return res.end(failure.raw ?? JSON.stringify(failure.body ?? {}));
    }
    res.writeHead(200, { "content-type": "application/json" });
    res.end(JSON.stringify({ data: reply(world, op, variables) }));
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  try {
    return await fn(`http://127.0.0.1:${server.address().port}/graphql`, world);
  } finally {
    server.closeAllConnections();
    server.close();
  }
}
