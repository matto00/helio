// The ticket step (tickets.mjs, linear.mjs) against a fake Linear.
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { KEY, ticket, withLinear } from "./fake-linear.mjs";
import { load } from "./subject.mjs";

const TITLE = "dialog scroll › the footer stays reachable";
const FILE = "a.spec.ts";
const marker = `helio-flaky-${createHash("sha256").update(`${FILE}${TITLE}`).digest("hex").slice(0, 12)}`;

export const RED = {
  runId: 5,
  runUrl: "https://github.com/matto00/helio/actions/runs/5",
  night: "2026-12-28",
  sha: "a".repeat(40),
  tests: [{ file: FILE, title: TITLE }],
  failed: 3,
  unnamed: ["sweep (3)"],
  lastGreen: { sha: "b".repeat(40), runUrl: "https://github.com/matto00/helio/actions/runs/2" },
  commits: [{ sha: "c".repeat(40), subject: "HEL-1 change" }],
  commitsMore: 7,
  compareUrl: "https://github.com/matto00/helio/compare/b...a",
};

const event = (runId, at = `2026-12-2${runId}T00:00:00Z`) => ({
  runId,
  runUrl: `https://github.com/matto00/helio/actions/runs/${runId}`,
  sha: "d".repeat(40),
  job: "e2e (1)",
  at,
});
const finding = (extra = {}) => ({
  file: FILE,
  title: TITLE,
  events: [event(1), event(2)],
  ...extra,
});

/** Runs the ticket step against a fake Linear and returns what happened. */
async function tickets(input, linearOptions = {}) {
  const { main } = await load("scripts/nightly/tickets.mjs");
  return withLinear(linearOptions, async (endpoint, world) => {
    const lines = [];
    const code = await main({
      env: {
        LINEAR_CI_API_KEY: KEY,
        NIGHTLY_RESULT: input.result ?? (input.red ? "failure" : "success"),
        GITHUB_REPOSITORY: "matto00/helio",
        GITHUB_RUN_ID: "5",
        ...input.env,
      },
      files: {
        red: "red" in input ? { red: input.red } : { red: null },
        flaky: { findings: input.findings ?? [] },
        ...input.files,
      },
      endpoint,
      sleep: async () => {},
      log: (line) => lines.push(line),
    });
    return { code, world, log: lines.join("\n") };
  });
}

const openRed = () => ticket(1, { description: "old night\n\nhelio-nightly-red" });

export function ticketTests() {
  test("tickets: the first red night creates one bug, Medium, no parent, never parked", async () => {
    const { code, world } = await tickets({ red: RED });
    assert.equal(code, 0);
    assert.equal(world.created.length, 1);
    const made = world.created[0];
    assert.equal(made.priority, 3);
    assert.equal(made.teamId, "team-hel");
    assert.equal(made.projectId, "project-1");
    assert.deepEqual(made.labelIds, ["label-Bug", "label-Follow-up"]);
    assert.equal(made.parentId, undefined);
    for (const text of [TITLE, RED.runUrl, "HEL-1 change", "and 2 more", "sweep (3)", "and 7 more"])
      assert.ok(made.description.includes(text), text);
    assert.ok(made.description.split("\n").includes("helio-night-2026-12-28"));
    assert.equal(made.description.trim().split("\n").at(-1), "helio-nightly-red");
  });
  test("tickets: red again adds one comment to the open ticket", async () => {
    const { world } = await tickets({ red: RED }, { tickets: [openRed()] });
    assert.equal(world.created.length, 0);
    assert.equal(world.comments.length, 1);
    assert.ok(world.comments[0].body.includes("helio-night-2026-12-28"));
  });
  test("tickets: a ticket that only mentions the marker is not the red-night ticket", async () => {
    const other = ticket(2, { description: "the helio-nightly-red ticket should say more" });
    const { world } = await tickets({ red: RED }, { tickets: [other] });
    assert.equal(world.comments.length, 0);
    assert.equal(world.created.length, 1);
  });
  const filed = `The nightly browser checks failed.\n\nRun: ${RED.runUrl}\n\nhelio-night-2026-12-28`;
  // What the same day's earlier run (another run number) left behind.
  const earlier = filed.replace(RED.runUrl, RED.runUrl.replace(/5$/, "4"));
  // A run whose number starts with this run's number.
  const longer = filed.replace(RED.runUrl, `${RED.runUrl}2`);
  const closed = (extra) => ticket(2, { state: { type: "completed" }, ...extra });
  const did = (world) => [world.created.length, world.comments.length];

  test("tickets: a run already recorded adds nothing, even closed, however Linear wrote the link", async () => {
    for (const held of [
      closed({ description: filed }),
      closed({ comments: [filed], state: { type: "canceled" } }),
      closed({ description: filed.replace(RED.runUrl, `[${RED.runUrl}](${RED.runUrl})`) }),
      closed({ description: filed.replace(RED.runUrl, `<${RED.runUrl}>`) }),
      closed({ description: filed.replace("2026-12-28", "2026-12-27") }),
    ]) {
      const { code, world } = await tickets({ red: RED }, { tickets: [held] });
      assert.equal(code, 0);
      assert.deepEqual(did(world), [0, 0], held.description);
    }
  });
  test("tickets: a closed ticket of the same date does not swallow another run", async () => {
    const { world } = await tickets({ red: RED }, { tickets: [closed({ description: earlier })] });
    assert.deepEqual(did(world), [1, 0]);
  });
  test("tickets: an open ticket created on the same date for another run gets a comment", async () => {
    const open = ticket(2, { description: `${earlier}\n\nhelio-nightly-red` });
    const { world } = await tickets({ red: RED }, { tickets: [open] });
    assert.deepEqual(did(world), [0, 1]);
  });
  test("tickets: an open ticket gets at most one comment per date", async () => {
    for (const description of [`${earlier}\n\nhelio-nightly-red`, "x\n\nhelio-nightly-red"]) {
      const open = ticket(2, { description, comments: [earlier] });
      const { world } = await tickets({ red: RED }, { tickets: [open] });
      assert.deepEqual(did(world), [0, 0], description);
    }
  });
  test("tickets: the link of a longer run number is another run", async () => {
    const { world } = await tickets({ red: RED }, { tickets: [closed({ description: longer })] });
    assert.deepEqual(did(world), [1, 0]);
  });
  test("tickets: a run link in a repair ticket or as the last green run records nothing", async () => {
    const description = `- ${RED.runUrl} at x\n\nLast green commit: y (${RED.runUrl})\n\nhelio-night-2026-12-28`;
    const { world } = await tickets({ red: RED }, { tickets: [closed({ description })] });
    assert.deepEqual(did(world), [1, 0]);
  });
  test("tickets: a deleted repair ticket (archived, state unchanged) does not count as open", async () => {
    const deleted = ticket(3, { description: marker, archivedAt: "2026-12-10T00:00:00.000Z" });
    const { world } = await tickets({ findings: [finding()] }, { tickets: [deleted] });
    assert.equal(world.created.length, 1);
  });
  test("tickets: no last green night says so", async () => {
    const { world } = await tickets({ red: { ...RED, lastGreen: null, commits: [] } });
    assert.match(world.created[0].description, /No green night on record/);
  });
  test("tickets: missing details still open a ticket", async () => {
    for (const files of [{ red: undefined }, { red: { nonsense: 1 } }]) {
      const { code, world } = await tickets({ result: "failure", files });
      assert.equal(code, 0);
      assert.match(world.created[0].description, /details could not be read/);
      assert.ok(world.created[0].description.includes("actions/runs/5"));
    }
  });
  test("tickets: a green night with nothing to do never calls Linear", async () => {
    const { code, world } = await tickets({ files: { red: undefined, flaky: undefined } });
    assert.equal(code, 0);
    assert.equal(world.calls.length, 0);
    const keyless = await tickets({ env: { LINEAR_CI_API_KEY: "" } });
    assert.equal(keyless.code, 0, keyless.log);
  });
  test("tickets: untrusted text is cleaned, cut and put in code spans", async () => {
    const nasty = "x` @matto00 [link](http://e) <@U1>\n# h\u0007\u202e" + "y".repeat(400);
    const { world } = await tickets({
      red: {
        ...RED,
        tests: [{ file: FILE, title: nasty }],
        commits: [{ sha: "c".repeat(40), subject: nasty }],
      },
    });
    const text = world.created[0].description;
    assert.ok(!text.includes("\u0007") && !text.includes("\u202e"));
    for (const line of text.split("\n").filter((l) => l.includes("@matto00"))) {
      const spans = line.match(/`[^`]*`/g) ?? [];
      assert.ok(
        spans.some((s) => s.includes("@matto00")),
        "outside a code span",
      );
      assert.ok(!/[[\]<>()]/.test(spans.find((s) => s.includes("@matto00"))));
      assert.ok(spans.every((s) => s.length <= 202));
    }
    assert.ok(!text.includes("y".repeat(201)));
  });

  test("tickets: two events open one repair ticket with the runs and the rule", async () => {
    const { code, world } = await tickets({ findings: [finding()] });
    assert.equal(code, 0);
    assert.equal(world.created.length, 1);
    const made = world.created[0];
    assert.ok(made.description.includes("actions/runs/1"));
    assert.ok(made.description.includes("actions/runs/2"));
    assert.ok(made.description.includes("The repair must name the cause."));
    assert.equal(made.description.trim().split("\n").at(-1), marker);
    assert.equal(made.priority, 3);
    assert.deepEqual(made.labelIds, ["label-Bug", "label-Follow-up"]);
  });
  test("tickets: an open ticket with the marker means nothing to do", async () => {
    const held = ticket(3, { description: `x\n\n${marker}` });
    const { world } = await tickets({ findings: [finding()] }, { tickets: [held] });
    assert.equal(world.created.length, 0);
  });
  test("tickets: a person's open ticket holding the test's title means nothing to do, and is named", async () => {
    const held = ticket(3, { description: "Flaky: `the footer stays reachable` again" });
    const out = await tickets({ findings: [finding()] }, { tickets: [held], pageSize: 1 });
    assert.equal(out.world.created.length, 0);
    assert.match(out.log, /HEL-3/);
  });
  test("tickets: a person's ticket on the second page is found", async () => {
    const held = ticket(3, { title: "the footer stays reachable sometimes not" });
    const { world } = await tickets(
      { findings: [finding()] },
      { tickets: [ticket(2), held], pageSize: 1 },
    );
    assert.equal(world.created.length, 0);
  });
  test("tickets: the red-night ticket and other repair tickets do not suppress by title", async () => {
    const red = ticket(1, { description: `${TITLE}\n\nhelio-nightly-red` });
    const other = ticket(2, { description: `${TITLE}\n\nhelio-flaky-000000000000` });
    const { world } = await tickets({ findings: [finding()] }, { tickets: [red, other] });
    assert.equal(world.created.length, 1);
  });
  test("tickets: a title under 15 characters is not searched for", async () => {
    const held = ticket(3, { description: "short one" });
    const { world } = await tickets(
      { findings: [finding({ title: "group › short one" })] },
      { tickets: [held] },
    );
    assert.equal(world.created.length, 1);
  });
  test("tickets: only events after the closed ticket's close count", async () => {
    const closed = ticket(3, {
      description: marker,
      state: { type: "completed" },
      completedAt: "2026-12-22T12:00:00.000Z",
      archivedAt: "2026-12-23T00:00:00.000Z",
    });
    const before = await tickets(
      { findings: [finding({ events: [event(1), event(3)] })] },
      { tickets: [closed] },
    );
    assert.equal(before.world.created.length, 0);
    const after = await tickets(
      { findings: [finding({ events: [event(1), event(3), event(4)] })] },
      { tickets: [{ ...closed }] },
    );
    assert.equal(after.world.created.length, 1);
    assert.ok(!after.world.created[0].description.includes("actions/runs/1\n"));
  });
  test("tickets: at most 3 repair tickets a night, the rest named", async () => {
    const findings = [1, 2, 3, 4, 5].map((i) =>
      finding({ title: `group › a long enough test title number ${i}` }),
    );
    const { world, log } = await tickets({ findings });
    assert.equal(world.created.length, 3);
    assert.match(log, /number 4/);
    assert.match(log, /number 5/);
  });
  test("tickets: a missing label or project does not stop the ticket, then the job fails", async () => {
    const out = await tickets({ red: RED }, { labels: ["Bug"], projects: [] });
    assert.equal(out.world.created.length, 1);
    assert.deepEqual(out.world.created[0].labelIds, ["label-Bug"]);
    assert.equal(out.world.created[0].projectId, undefined);
    assert.equal(out.code, 1);
    assert.match(out.log, /Follow-up/);
    assert.match(out.log, /Platform Readiness/);
  });
  test("tickets: the parked label is refused before anything is created", async () => {
    const { assertNotParked } = await load("scripts/nightly/tickets.mjs");
    assert.throws(() => assertNotParked(["Bug", "Parked"]), /parked/);
    assert.doesNotThrow(() => assertNotParked(["Bug", "Follow-up"]));
  });
}
