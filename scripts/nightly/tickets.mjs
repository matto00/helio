#!/usr/bin/env node
// Opens or updates the Linear tickets of a nightly run (HEL-2306). The only code that holds the key. The runner has
// scripts/nightly on disk and nothing else, so nothing here may import from outside this folder.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { createLinear } from "./linear.mjs";
import {
  clean,
  cleanText,
  FLAKY_PREFIX,
  flakyText,
  flakyTitle,
  holdsRun,
  markerFor,
  nightMark,
  ownTitle,
  RED_MARKER,
  RED_TITLE,
  redText,
} from "./text.mjs";

const LABELS = ["Bug", "Follow-up"];
const PROJECT = "Helio — Platform Readiness";
const MEDIUM = 3;
const REPAIRS_A_NIGHT = 3;
const TITLE_SEARCHED_FROM = 15;

export function assertNotParked(labels) {
  if (labels.some((name) => name.toLowerCase() === "parked"))
    throw new Error("a ticket opened here is never parked");
}

const hasLine = (ticket, line) =>
  String(ticket.description ?? "")
    .split("\n")
    .some((l) => l.trim() === line);
// A deleted ticket keeps its state for a while and gets an archive date.
const isOpen = (t) =>
  !t.archivedAt && !["completed", "canceled", "duplicate"].includes(t.state.type);
const newest = (list) => [...list].sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0];

function ticketMaker(linear, log, missing) {
  let context;
  return async (title, description, mark, matches) => {
    assertNotParked(LABELS);
    context ??= await linear.context(LABELS, PROJECT);
    if (!context.teamId) throw new Error("Linear has no team HEL");
    const labelIds = [];
    for (const name of LABELS) {
      const label = context.labels.find((l) => l.name === name);
      if (label) labelIds.push(label.id);
      else missing.add(`label ${name}`);
    }
    if (!context.projectId) missing.add(`project ${PROJECT}`);
    const made = await linear.createIssue(
      {
        teamId: context.teamId,
        title,
        description,
        priority: MEDIUM,
        labelIds,
        ...(context.projectId ? { projectId: context.projectId } : {}),
      },
      mark,
      matches,
    );
    log(`created ${made.identifier}: ${title}`);
  };
}

/**
 * A red run counts as already filed only by its own run link. With no open ticket, one is created, also on the same
 * date. An open ticket gets at most one comment per UTC date.
 */
async function reportRed(linear, red, create, log) {
  const recorded = (t) =>
    [t.description, ...(t.comments?.nodes ?? []).map((c) => c.body)].some((text) =>
      holdsRun(text, red.runUrl),
    );
  const same = (await linear.holding(red.runUrl)).find(recorded);
  if (same) return log(`this run is already recorded in ${same.identifier}`);
  const open = (await linear.openTickets()).filter((t) => hasLine(t, RED_MARKER));
  const body = redText(red);
  if (!open.length) return create(RED_TITLE, `${body}\n\n${RED_MARKER}`, red.runUrl, recorded);
  const ticket = newest(open);
  const mark = nightMark(red.night);
  // Only comments count: a ticket created today may still get today's one comment.
  const commented = (await linear.holding(mark)).some(
    (t) => t.id === ticket.id && t.comments.nodes.length > 0,
  );
  if (commented) return log(`${ticket.identifier} already has a comment for ${mark}`);
  await linear.addComment(ticket.id, body, red.runUrl, recorded);
  log(`added a comment to ${ticket.identifier}`);
}

/** The events that still want a repair ticket, or `null` with the reason logged. */
async function unowned(linear, finding, open, log) {
  const marker = markerFor(finding.file, finding.title);
  const name = `${clean(finding.file)} ${clean(finding.title)}`;
  const held = await linear.holding(marker);
  const current = held.find(isOpen);
  if (current) return log(`${name}: ${current.identifier} is open`) ?? null;
  const own = cleanText(ownTitle(finding.title)).slice(0, 200).toLowerCase();
  // Only tickets people wrote: a ticket made here names many tests, or another test with the same own title.
  const named =
    own.length >= TITLE_SEARCHED_FROM &&
    open.find(
      (t) =>
        !hasLine(t, RED_MARKER) &&
        !String(t.description ?? "").includes(FLAKY_PREFIX) &&
        cleanText(`${t.title} ${t.description ?? ""}`)
          .toLowerCase()
          .includes(own),
    );
  if (named) return log(`${name}: left out, ${named.identifier} names this test`) ?? null;
  const closed = held
    .map((t) => t.completedAt ?? t.canceledAt ?? t.archivedAt)
    .filter(Boolean)
    .sort()
    .at(-1);
  const events = closed ? finding.events.filter((e) => e.at > closed) : finding.events;
  return events.length >= 2 ? events : null;
}

async function reportFlaky(linear, findings, create, log) {
  const open = await linear.openTickets();
  let made = 0;
  for (const finding of findings) {
    const events = await unowned(linear, finding, open, log);
    if (!events) continue;
    if (made >= REPAIRS_A_NIGHT) {
      log(`left for the next night: ${clean(finding.file)} ${clean(finding.title)}`);
      continue;
    }
    made += 1;
    await create(
      flakyTitle(finding),
      flakyText({ ...finding, events }),
      markerFor(finding.file, finding.title),
    );
  }
}

/** The red night to report. A failed run is reported even when nothing could be read about it. */
function redNight(file, env, now) {
  const red = file?.red;
  const readable =
    red && red.runUrl && red.night && (red.detailsMissing || Array.isArray(red.tests));
  if (readable) return red;
  if (env.NIGHTLY_RESULT !== "failure") return null;
  const repository = env.GITHUB_REPOSITORY || "matto00/helio";
  return {
    runUrl: `https://github.com/${repository}/actions/runs/${env.GITHUB_RUN_ID}`,
    night: now.toISOString().slice(0, 10),
    detailsMissing: true,
  };
}

function readJson(path) {
  try {
    return JSON.parse(readFileSync(path, "utf8"));
  } catch {
    return undefined;
  }
}

/** `endpoint` is for the selftest only: no environment variable can send the key elsewhere. */
export async function main({
  env = process.env,
  files,
  endpoint,
  sleep,
  log = console.log,
  now = new Date(),
}) {
  const dir = env.NIGHTLY_OUT || "nightly-out";
  files ??= { red: readJson(join(dir, "red.json")), flaky: readJson(join(dir, "flaky.json")) };
  const red = redNight(files.red, env, now);
  const findings = files.flaky?.findings ?? [];
  if (!Array.isArray(files.flaky?.findings))
    log("flaky.json is missing: no repair tickets tonight");
  if (!red && findings.length === 0) {
    log("nothing to report");
    return 0;
  }
  if (!env.LINEAR_CI_API_KEY) {
    log("LINEAR_CI_API_KEY is not set");
    return 1;
  }
  const linear = createLinear({ key: env.LINEAR_CI_API_KEY, endpoint, sleep });
  const missing = new Set();
  const create = ticketMaker(linear, log, missing);
  try {
    if (red) await reportRed(linear, red, create, log);
    if (findings.length) await reportFlaky(linear, findings, create, log);
  } catch (e) {
    log(e.message);
    return 1;
  }
  if (missing.size) {
    log(`tickets were made without what Linear does not have: ${[...missing].join(", ")}`);
    return 1;
  }
  return 0;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href)
  process.exit(await main({}));
