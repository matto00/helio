#!/usr/bin/env node
// Guards that no job in `ci.yml` or `e2e-slow.yml` can check out without git's low-speed limit (HEL-2319).
// git has no time limit by default, so `actions/checkout` never retries a fetch from a silent server and the
// job runs into its own limit. The workflow-level `env` sets the limit once for every job; this fails CLOSED
// when it is missing, out of range, or escapable.
//
// Usage: node check-ci-checkout-stall.mjs [repoRoot]

import { readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { load } from "js-yaml";

export const WORKFLOWS = ["ci.yml", "e2e-slow.yml"];
export const LIMIT_KEY = "GIT_HTTP_LOW_SPEED_LIMIT";
export const TIME_KEY = "GIT_HTTP_LOW_SPEED_TIME";
const OVERRIDE_MARK = "GIT_HTTP_LOW_SPEED";
// git's keep-alive is about 1 byte/s while a server prepares a pack; the limit must stay well above it, or a server
// stuck there never counts as stalled.
const LIMIT_MIN = 100;
// Below 10 s a slow but healthy server is cut off; above 60 s three tries no longer fit a 5 minute job.
const TIME_MIN = 10;
const TIME_MAX = 60;

const isPlainObject = (v) => v !== null && typeof v === "object" && !Array.isArray(v);

/** The value as a whole number, or null when it is anything else (an expression, a fraction, absent). */
function wholeNumber(value) {
  return /^\d+$/.test(String(value)) ? Number(value) : null;
}

function mentionsOverride(value) {
  if (typeof value === "string") return value.includes(OVERRIDE_MARK);
  if (Array.isArray(value)) return value.some(mentionsOverride);
  if (!isPlainObject(value)) return false;
  return Object.entries(value).some(([k, v]) => mentionsOverride(k) || mentionsOverride(v));
}

export function parseWorkflow(file, text) {
  try {
    return { doc: load(text), error: null };
  } catch (e) {
    const reason = String(e?.message ?? e).split("\n")[0];
    return { doc: null, error: `${file}: not parseable YAML: ${reason}` };
  }
}

/** Pure check of one parsed workflow. Returns a list of errors; empty is a pass. */
export function checkWorkflow(file, doc) {
  if (!isPlainObject(doc) || !isPlainObject(doc.jobs) || Object.keys(doc.jobs).length === 0) {
    return [`${file}: no \`jobs:\` mapping with at least one job`];
  }
  const errors = [];
  const env = isPlainObject(doc.env) ? doc.env : {};
  if (!(wholeNumber(env[LIMIT_KEY]) >= LIMIT_MIN)) {
    errors.push(
      `${file}: workflow \`env.${LIMIT_KEY}\` must be a whole number of at least ${LIMIT_MIN}`,
    );
  }
  const time = wholeNumber(env[TIME_KEY]);
  if (time === null || time < TIME_MIN || time > TIME_MAX) {
    errors.push(
      `${file}: workflow \`env.${TIME_KEY}\` must be a whole number from ${TIME_MIN} to ${TIME_MAX}`,
    );
  }

  let checkouts = 0;
  for (const [id, job] of Object.entries(doc.jobs)) {
    const where = `${file}: job "${id}"`;
    if (!isPlainObject(job)) {
      errors.push(`${where} is not a mapping`);
      continue;
    }
    if (mentionsOverride(job)) {
      errors.push(`${where} mentions ${OVERRIDE_MARK}*, which would override the workflow setting`);
    }
    if (job.uses !== undefined) {
      errors.push(`${where} calls a reusable workflow, which does not receive this workflow's env`);
    }
    if (job.steps !== undefined && !Array.isArray(job.steps)) {
      errors.push(`${where} has a \`steps:\` that is not a list`);
      continue;
    }
    for (const step of job.steps ?? []) {
      if (!/^actions\/checkout@/i.test(String(step?.uses ?? ""))) continue;
      checkouts++;
      const inputs = Object.keys(step.with ?? {}).map((k) => k.toLowerCase());
      if (inputs.includes("ssh-key")) {
        errors.push(`${where} checks out with \`ssh-key\`; the limit works over HTTP only`);
      }
    }
  }
  if (checkouts === 0) errors.push(`${file}: no \`actions/checkout@\` step found`);
  return errors;
}

export function workflowPath(repoRoot, file) {
  return join(repoRoot, ".github", "workflows", file);
}

export function checkFile(repoRoot, file) {
  const { doc, error } = parseWorkflow(file, readFileSync(workflowPath(repoRoot, file), "utf8"));
  return error ? [error] : checkWorkflow(file, doc);
}

function main() {
  const repoRoot = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..");
  const errors = WORKFLOWS.flatMap((file) => checkFile(repoRoot, file));
  if (errors.length > 0) {
    console.error("check-ci-checkout-stall: FAILED\n");
    for (const error of errors) console.error(`  - ${error}`);
    console.error(`\nSet ${LIMIT_KEY} and ${TIME_KEY} in the workflow-level \`env:\` only.`);
    process.exit(1);
  }
  console.log(`check-ci-checkout-stall: OK -- ${WORKFLOWS.join(", ")} limit a stalled checkout.`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  main();
}
